package io.github.chlebqowy.serverutils;

import static net.minecraft.commands.Commands.argument;
import static net.minecraft.commands.Commands.literal;

import com.google.common.collect.ImmutableMultimap;
import com.mojang.authlib.GameProfile;
import com.mojang.authlib.properties.Property;
import com.mojang.authlib.properties.PropertyMap;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandBuildContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.item.ItemArgument;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.util.StringUtil;
import net.minecraft.util.Unit;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.decoration.Mannequin;
import net.minecraft.world.entity.projectile.FireworkRocketEntity;
import net.minecraft.world.entity.projectile.FishingHook;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.entity.projectile.hurtingprojectile.windcharge.AbstractWindCharge;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemAttributeModifiers;
import net.minecraft.world.item.component.ResolvableProfile;
import net.minecraft.world.item.equipment.Equippable;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * {@code /dummy}: a player-shaped target dummy (a vanilla mannequin) with a player's 20 health, that only its owner
 * sees. Its owner gets the exact damage of every hit, and its time to die. Other players' clients never learn it exists:
 * no rendering, no hitbox, and the server doesn't let it block their building or take their melee hits. Projectiles fly
 * through it and still hit it, so it can't be used as a shield. Server thread only.
 */
public final class Dummies {
	static final String TAG = "serverutils.dummy";
	private static final String OWNER_TAG = "serverutils.dummy_owner:";
	private static final String NUMBER_TAG = "serverutils.dummy_number";
	private static final int NUMBER_TICKS = 20;
	private static final List<String> MATERIALS = List.of("leather", "chainmail", "copper", "iron", "golden", "diamond", "netherite");
	private static final Map<String, EquipmentSlot> SLOTS = Map.of(
		"head", EquipmentSlot.HEAD, "chest", EquipmentSlot.CHEST, "legs", EquipmentSlot.LEGS, "feet", EquipmentSlot.FEET);
	private static final Map<EquipmentSlot, String> PIECES = Map.of(
		EquipmentSlot.HEAD, "helmet", EquipmentSlot.CHEST, "chestplate", EquipmentSlot.LEGS, "leggings", EquipmentSlot.FEET, "boots");

	/** What a dummy's armor keeps of an item's components: what protects the wearer, and its look. */
	private static final Set<DataComponentType<?>> KEPT_COMPONENTS = Set.of(
		DataComponents.ENCHANTMENTS, DataComponents.ATTRIBUTE_MODIFIERS, DataComponents.EQUIPPABLE,
		DataComponents.TRIM, DataComponents.DYED_COLOR, DataComponents.ITEM_MODEL, DataComponents.CUSTOM_MODEL_DATA,
		DataComponents.ENCHANTMENT_GLINT_OVERRIDE, DataComponents.PROFILE, DataComponents.BANNER_PATTERNS, DataComponents.BASE_COLOR);
	/** The attributes that change the damage taken. Others, like scale or the locator bar range, reach other players. */
	private static final Set<Holder<Attribute>> KEPT_ATTRIBUTES = Set.of(
		Attributes.ARMOR, Attributes.ARMOR_TOUGHNESS, Attributes.MAX_HEALTH, Attributes.BURNING_TIME);

	/** Dummies in loaded chunks, by entity UUID. */
	private static final Map<UUID, Dummy> LOADED = new HashMap<>();
	/** Floating damage numbers, by entity UUID. */
	private static final Map<UUID, DamageNumber> NUMBERS = new HashMap<>();
	private static final List<PendingHit> PENDING_HITS = new ArrayList<>();

	private static final class Dummy {
		final Mannequin entity;
		final UUID owner;
		long firstHit = -1;
		long lastHit;
		int hits;
		float total;
		/** Set at the start of a hit: the damage before armor. Negative when no hit is going on. */
		float pendingBase = -1;
		float pendingDamage;
		/** Projectiles that already hit it while flying through. */
		final Set<UUID> projectiles = new HashSet<>();
		/** To notice when armor changed it. */
		float maxHealth;

		Dummy(Mannequin entity, UUID owner) {
			this.entity = entity;
			this.owner = owner;
			this.maxHealth = entity.getMaxHealth();
		}
	}

	private static final class DamageNumber {
		final Display.TextDisplay display;
		final UUID owner;
		int age;

		DamageNumber(Display.TextDisplay display, UUID owner) {
			this.display = display;
			this.owner = owner;
		}
	}

	private Dummies() {
	}

	static void register(CommandDispatcher<CommandSourceStack> dispatcher, CommandBuildContext context) {
		LiteralArgumentBuilder<CommandSourceStack> armor = literal("armor");
		armor.then(literal("none").executes(c -> setArmor(c.getSource(), "none")));
		armor.then(literal("mine").executes(c -> setArmor(c.getSource(), "mine")));
		for (String material : MATERIALS) {
			armor.then(literal(material).executes(c -> setArmor(c.getSource(), material)));
		}
		SLOTS.forEach((name, slot) -> armor.then(literal(name)
			.then(literal("none").executes(c -> setPiece(c.getSource(), slot, ItemStack.EMPTY)))
			.then(argument("item", ItemArgument.item(context))
				.executes(c -> setPiece(c.getSource(), slot, ItemArgument.getItem(c, "item").createItemStack(1))))));
		dispatcher.register(literal("dummy").requires(source -> ModCommands.allows(source, Config.DUMMY_COMMAND))
			.executes(c -> spawn(c.getSource()))
			.then(literal("remove").executes(c -> remove(c.getSource())))
			.then(literal("reset").executes(c -> reset(c.getSource())))
			.then(literal("help").executes(c -> help(c.getSource())))
			.then(literal("skin")
				.then(literal("dummy").executes(c -> setSkin(c.getSource(), "dummy")))
				.then(literal("mine").executes(c -> setSkin(c.getSource(), "mine")))
				.then(argument("player", StringArgumentType.word())
					.suggests((c, builder) -> SharedSuggestionProvider.suggest(c.getSource().getOnlinePlayerNames(), builder))
					.executes(c -> setSkin(c.getSource(), StringArgumentType.getString(c, "player")))))
			.then(armor));
	}

	private static int help(CommandSourceStack source) {
		MutableComponent message = ModCommands.title("Target dummy, only you can see it");
		ModCommands.helpLine(message, "dummy", "make one in front of you, replacing your old one");
		ModCommands.helpLine(message, "dummy armor <material|mine|none>", "a full set, or a copy of what you wear");
		ModCommands.helpLine(message, "dummy armor <head|chest|legs|feet> <item|none>", "one piece, enchantments allowed");
		ModCommands.helpLine(message, "dummy skin <dummy|mine|player>", "its look: the dummy skin, yours or a player's");
		ModCommands.helpLine(message, "dummy reset", "back to full health");
		ModCommands.helpLine(message, "dummy remove", "take it away");
		source.sendSuccess(() -> message, false);
		return 1;
	}

	// Commands

	private static int spawn(CommandSourceStack source) throws CommandSyntaxException {
		ServerPlayer player = source.getPlayerOrException();
		Optional<Dummy> old = current(player.getUUID());
		// One that died and isn't back yet comes back now, dressed the same.
		DummyRespawns.Respawn waiting = DummyRespawns.get(source.getServer()).of(player.getUUID());
		Map<EquipmentSlot, ItemStack> armor = old.map(Dummies::armorOf).orElseGet(() -> waiting != null ? waiting.armor() : Map.of());
		ResolvableProfile skin = old.map(dummy -> dummy.entity.getProfile()).orElseGet(() -> waiting != null ? waiting.skin() : dummySkin());
		removeAll(source.getServer(), player.getUUID());
		Vec3 ahead = Vec3.directionFromRotation(0, player.getYRot()).scale(2.5);
		Mannequin dummy = create(player.level(), player.position().add(ahead), player.position(), player.getYRot() + 180,
			player.getUUID(), Component.literal(player.getGameProfile().name() + "'s Dummy"), armor, skin);
		if (dummy == null) {
			throw ModCommands.error("The dummy couldn't be made here.");
		}
		source.sendSuccess(() -> Component.literal("Made your target dummy. Only you can see it. ").withStyle(ChatFormatting.GRAY)
			.append(ModCommands.button("help", "dummy help", true)), false);
		return 1;
	}

	private static int remove(CommandSourceStack source) throws CommandSyntaxException {
		ServerPlayer player = source.getPlayerOrException();
		if (removeAll(source.getServer(), player.getUUID()) == 0) {
			throw ModCommands.error("You have no dummy here.");
		}
		source.sendSuccess(() -> Component.literal("Removed your dummy.").withStyle(ChatFormatting.GRAY), false);
		return 1;
	}

	private static int reset(CommandSourceStack source) throws CommandSyntaxException {
		Dummy dummy = mine(source);
		heal(dummy);
		source.sendSuccess(() -> Component.literal("Your dummy is back to full health.").withStyle(ChatFormatting.GRAY), false);
		return 1;
	}

	private static int setArmor(CommandSourceStack source, String material) throws CommandSyntaxException {
		Dummy dummy = mine(source);
		for (EquipmentSlot slot : PIECES.keySet()) {
			ItemStack stack = switch (material) {
				case "none" -> ItemStack.EMPTY;
				case "mine" -> source.getPlayerOrException().getItemBySlot(slot);
				default -> BuiltInRegistries.ITEM.getOptional(Identifier.withDefaultNamespace(material + "_" + PIECES.get(slot)))
					.map(Item::getDefaultInstance).orElse(ItemStack.EMPTY);
			};
			dummy.entity.setItemSlot(slot, wearable(stack));
		}
		source.sendSuccess(() -> Component.literal(switch (material) {
			case "none" -> "Took your dummy's armor off.";
			case "mine" -> "Your dummy wears a copy of your armor.";
			default -> "Your dummy wears " + material + " armor.";
		}).withStyle(ChatFormatting.GRAY), false);
		return 1;
	}

	private static int setPiece(CommandSourceStack source, EquipmentSlot slot, ItemStack stack) throws CommandSyntaxException {
		Dummy dummy = mine(source);
		// Vanilla would wear boots on the head, but without their armor. Things that can't be worn anywhere are just a hat.
		Equippable equippable = stack.get(DataComponents.EQUIPPABLE);
		if (equippable != null && equippable.slot() != slot) {
			String right = SLOTS.entrySet().stream().filter(entry -> entry.getValue() == equippable.slot()).map(Map.Entry::getKey).findFirst().orElse(null);
			// Without the item's name: turning a player-made one into text can take forever.
			throw ModCommands.error("That item isn't worn on the " + slot.getName() + (right != null ? ". Use /dummy armor " + right + "." : "."));
		}
		dummy.entity.setItemSlot(slot, wearable(stack));
		if (stack.isEmpty()) {
			source.sendSuccess(() -> Component.literal("Took off your dummy's " + PIECES.get(slot) + ".").withStyle(ChatFormatting.GRAY), false);
			return 1;
		}
		source.sendSuccess(() -> Component.literal("Your dummy wears ").withStyle(ChatFormatting.GRAY)
			.append(stack.getDisplayName()).append(Component.literal(".").withStyle(ChatFormatting.GRAY)), false);
		return 1;
	}

	/**
	 * A copy for a dummy to wear. Any player can give any components with {@code /dummy armor head item[...]}, so only
	 * {@link #KEPT_COMPONENTS} and {@link #KEPT_ATTRIBUTES} stay. It never wears out: a player would put on new armor.
	 */
	static ItemStack wearable(ItemStack stack) {
		if (stack.isEmpty()) {
			return ItemStack.EMPTY;
		}
		ItemStack worn = new ItemStack(stack.typeHolder(), 1, stack.getComponentsPatch().forget(type -> !KEPT_COMPONENTS.contains(type)));
		ItemAttributeModifiers modifiers = worn.get(DataComponents.ATTRIBUTE_MODIFIERS);
		if (modifiers != null) {
			worn.set(DataComponents.ATTRIBUTE_MODIFIERS, new ItemAttributeModifiers(
				modifiers.modifiers().stream().filter(entry -> KEPT_ATTRIBUTES.contains(entry.attribute())).toList()));
		}
		worn.set(DataComponents.UNBREAKABLE, Unit.INSTANCE);
		return worn;
	}

	private static int setSkin(CommandSourceStack source, String which) throws CommandSyntaxException {
		Dummy dummy = mine(source);
		ServerPlayer player = source.getPlayerOrException();
		ResolvableProfile skin;
		String described;
		if (which.equals("dummy")) {
			skin = dummySkin();
			described = "the dummy skin";
		} else if (which.equals("mine")) {
			// The profile players see, a SkinsRestorer skin included.
			skin = ResolvableProfile.createResolved(player.getGameProfile());
			described = "your skin";
		} else {
			ServerPlayer online = source.getServer().getPlayerList().getPlayerByName(which);
			// Longer names can't be sent: they would disconnect the owner, and again whenever the dummy comes into view.
			if (online == null && !StringUtil.isValidPlayerName(which)) {
				throw ModCommands.error("That isn't a player name.");
			}
			// Offline players: the client looks the name up, as for player heads.
			skin = online != null ? ResolvableProfile.createResolved(online.getGameProfile()) : ResolvableProfile.createUnresolved(which);
			described = (online != null ? online.getGameProfile().name() : which) + "'s skin";
		}
		dummy.entity.setProfile(skin);
		source.sendSuccess(() -> Component.literal("Your dummy now has " + described + ".").withStyle(ChatFormatting.GRAY), false);
		return 1;
	}

	private static ResolvableProfile dummySkin;

	/**
	 * The dummy's own skin: made with Z-Image and uploaded once through MineSkin, since game clients only load skins from
	 * Mojang's texture server. The signed texture is in {@code serverutils/dummy-skin.json}; without it, the default skin.
	 */
	static ResolvableProfile dummySkin() {
		if (dummySkin == null) {
			dummySkin = loadDummySkin();
		}
		return dummySkin;
	}

	private static ResolvableProfile loadDummySkin() {
		try (var in = Dummies.class.getResourceAsStream("/serverutils/dummy-skin.json")) {
			if (in != null) {
				var json = com.google.gson.JsonParser.parseString(new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8)).getAsJsonObject();
				if (json.has("value")) {
					String signature = json.has("signature") ? json.get("signature").getAsString() : null;
					var properties = new PropertyMap(ImmutableMultimap.of("textures", new Property("textures", json.get("value").getAsString(), signature)));
					return ResolvableProfile.createResolved(new GameProfile(UUID.nameUUIDFromBytes("serverutils:dummy".getBytes()), "Dummy", properties));
				}
			}
		} catch (java.io.IOException | RuntimeException e) {
			ServerUtils.LOGGER.warn("Could not read the dummy skin: {}", e.getMessage());
		}
		return Mannequin.DEFAULT_PROFILE;
	}

	private static Dummy mine(CommandSourceStack source) throws CommandSyntaxException {
		UUID owner = source.getPlayerOrException().getUUID();
		return current(owner).orElseThrow(() -> ModCommands.error(DummyRespawns.get(source.getServer()).of(owner) != null
			? "Your dummy died and isn't back yet. /dummy brings it to you now, with its armor." : "You have no dummy here. /dummy makes one."));
	}

	private static Optional<Dummy> current(UUID owner) {
		return LOADED.values().stream().filter(dummy -> dummy.owner.equals(owner) && dummy.entity.isAlive()).findFirst();
	}

	private static Map<EquipmentSlot, ItemStack> armorOf(Dummy dummy) {
		Map<EquipmentSlot, ItemStack> armor = new EnumMap<>(EquipmentSlot.class);
		for (EquipmentSlot slot : PIECES.keySet()) {
			armor.put(slot, dummy.entity.getItemBySlot(slot).copy());
		}
		return armor;
	}

	/** Removes the owner's loaded dummies and any waiting to come back. Unloaded ones go when their chunk loads. */
	private static int removeAll(MinecraftServer server, UUID owner) {
		int removed = DummyRespawns.get(server).remove(owner) ? 1 : 0;
		for (Dummy dummy : List.copyOf(LOADED.values())) {
			if (dummy.owner.equals(owner)) {
				dummy.entity.discard();
				LOADED.remove(dummy.entity.getUUID());
				removed++;
			}
		}
		return removed;
	}

	public static @Nullable Mannequin create(ServerLevel level, Vec3 pos, Vec3 fallback, float yRot, UUID owner,
											 Component name, Map<EquipmentSlot, ItemStack> armor, ResolvableProfile skin) {
		Mannequin dummy = EntityTypes.MANNEQUIN.create(level, EntitySpawnReason.COMMAND);
		if (dummy == null) {
			return null;
		}
		dummy.snapTo(pos.x, pos.y, pos.z, yRot, 0);
		if (!level.noCollision(dummy)) {
			dummy.snapTo(fallback.x, fallback.y, fallback.z, yRot, 0);
		}
		dummy.setYHeadRot(yRot);
		dummy.setYBodyRot(yRot);
		dummy.setCustomName(name);
		dummy.setCustomNameVisible(true);
		dummy.setImmovable(true);
		// Its sounds would reach other players; its owner gets them alone.
		dummy.setSilent(true);
		dummy.getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
		dummy.addTag(TAG);
		dummy.addTag(OWNER_TAG + owner);
		armor.forEach(dummy::setItemSlot);
		dummy.setProfile(skin);
		Dummy state = new Dummy(dummy, owner);
		LOADED.put(dummy.getUUID(), state);
		setUp(state);
		level.addFreshEntity(dummy);
		return dummy;
	}

	/** What every dummy needs again after loading: fields that aren't saved. */
	private static void setUp(Dummy dummy) {
		dummy.entity.blocksBuilding = false;
		for (EquipmentSlot slot : PIECES.keySet()) {
			// Also cleans armor from before 2.0.1.
			dummy.entity.setItemSlot(slot, wearable(dummy.entity.getItemBySlot(slot)));
		}
		describe(dummy);
	}

	// Who sees it

	/** The owner of a dummy or damage number, so only they are sent it. Null for every other entity. */
	public static @Nullable UUID ownerOf(Entity entity) {
		if (entity instanceof Mannequin) {
			Dummy dummy = LOADED.get(entity.getUUID());
			return dummy != null ? dummy.owner : ownerFromTags(entity);
		}
		if (entity instanceof Display.TextDisplay) {
			DamageNumber number = NUMBERS.get(entity.getUUID());
			if (number != null) {
				return number.owner;
			}
			// A leftover number nobody should see; it is removed when it loads.
			return entity.entityTags().contains(NUMBER_TAG) ? net.minecraft.util.Util.NIL_UUID : null;
		}
		return null;
	}

	private static @Nullable UUID ownerFromTags(Entity entity) {
		if (!entity.entityTags().contains(TAG)) {
			return null;
		}
		for (String tag : entity.entityTags()) {
			if (tag.startsWith(OWNER_TAG)) {
				try {
					return UUID.fromString(tag.substring(OWNER_TAG.length()));
				} catch (IllegalArgumentException e) {
					return net.minecraft.util.Util.NIL_UUID;
				}
			}
		}
		return net.minecraft.util.Util.NIL_UUID;
	}

	public static boolean isDummy(Entity entity) {
		return entity instanceof Mannequin && (LOADED.containsKey(entity.getUUID()) || entity.entityTags().contains(TAG));
	}

	// Hits

	/** Other players' melee, sweeps included, can't reach a dummy they can't see. */
	static boolean allowDamage(LivingEntity entity, DamageSource source) {
		if (source.is(DamageTypes.THORNS) && isDummy(source.getEntity())) {
			return false; // Their Thorns armor doesn't hurt whoever hits them
		}
		Dummy dummy = LOADED.get(entity.getUUID());
		return dummy == null || !(source.getDirectEntity() instanceof ServerPlayer player) || player.getUUID().equals(dummy.owner);
	}

	/** Start of {@code LivingEntity.actuallyHurt}: the damage before armor. */
	public static void hurtStart(LivingEntity entity, DamageSource source, float damage) {
		if (entity instanceof Mannequin) {
			Dummy dummy = LOADED.get(entity.getUUID());
			if (dummy != null) {
				// Vanilla has already taken off the quarter that any helmet saves from anvils and the like.
				dummy.pendingBase = source.is(DamageTypeTags.DAMAGES_HELMET) && entity.hasItemInSlot(EquipmentSlot.HEAD) ? damage / 0.75F : damage;
				dummy.pendingDamage = 0;
			}
		}
	}

	/** The damage after armor, enchantments and effects, as the combat tracker records it. */
	public static void hurtRecorded(LivingEntity entity, float damage) {
		if (entity instanceof Mannequin) {
			Dummy dummy = LOADED.get(entity.getUUID());
			if (dummy != null && dummy.pendingBase >= 0) {
				dummy.pendingDamage = damage;
			}
		}
	}

	/** End of {@code actuallyHurt}: tells the owner. Also runs for the killing hit, before the death. */
	public static void hurtEnd(LivingEntity entity) {
		if (!(entity instanceof Mannequin)) {
			return;
		}
		Dummy dummy = LOADED.get(entity.getUUID());
		if (dummy == null || dummy.pendingBase < 0) {
			return;
		}
		float base = dummy.pendingBase;
		float damage = dummy.pendingDamage;
		dummy.pendingBase = -1;
		long now = entity.level().getGameTime();
		if (dummy.firstHit < 0) {
			dummy.firstHit = now;
		}
		dummy.lastHit = now;
		dummy.hits++;
		dummy.total += damage;
		describe(dummy);
		ServerPlayer owner = entity.level().getServer().getPlayerList().getPlayer(dummy.owner);
		if (owner == null) {
			return;
		}
		MutableComponent bar = Component.literal("-" + number(damage)).withStyle(damage > 0 ? ChatFormatting.RED : ChatFormatting.GRAY);
		if (base - damage > 0.005F) {
			bar.append(Component.literal(" (" + number(base) + " before armor)").withStyle(ChatFormatting.GRAY));
		}
		bar.append(Component.literal("  " + number(Math.max(0, entity.getHealth())) + " / " + number(entity.getMaxHealth()) + " HP")
			.withStyle(ChatFormatting.GRAY));
		owner.sendOverlayMessage(bar);
		if (entity.getHealth() > 0) {
			sound(owner, entity, SoundEvents.PLAYER_HURT);
		}
		if (Config.DUMMY_DAMAGE_NUMBERS.get() && entity.level() instanceof ServerLevel level) {
			showNumber(level, dummy, damage);
		}
	}

	/**
	 * A projectile is about to check whether it hits this dummy. It never does, so it flies on; but if its path
	 * crosses the dummy this tick, a copy of it hits the dummy at the end of the tick, so damage, owner and death message
	 * are right.
	 */
	public static void projectilePassing(Projectile projectile, Entity entity) {
		Dummy dummy = LOADED.get(entity.getUUID());
		if (dummy == null || !dummy.entity.isAlive() || !(projectile.level() instanceof ServerLevel level)
			|| projectile instanceof AbstractWindCharge || projectile instanceof FireworkRocketEntity || projectile instanceof FishingHook
			|| dummy.projectiles.contains(projectile.getUUID())) {
			return;
		}
		Vec3 from = projectile.position();
		Vec3 to = from.add(projectile.getDeltaMovement());
		AABB box = dummy.entity.getBoundingBox().inflate(0.3);
		Optional<Vec3> hit = box.contains(from) ? Optional.of(from) : box.clip(from, to);
		if (hit.isEmpty() || level.clip(new ClipContext(from, hit.get(), ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, projectile))
			.getType() != HitResult.Type.MISS) {
			return;
		}
		dummy.projectiles.add(projectile.getUUID());
		Entity copy = projectile.getType().create(level, EntitySpawnReason.TRIGGERED);
		if (copy instanceof Projectile copied) {
			copied.restoreFrom(projectile);
			copied.setPos(hit.get());
			copied.setSilent(true);
			// This runs while the game loops over nearby entities, so the hit (which adds a damage number) waits for
			// the end of the tick.
			PENDING_HITS.add(new PendingHit(copied, dummy.entity, hit.get()));
		}
	}

	private record PendingHit(Projectile copy, Mannequin target, Vec3 at) {
	}

	private static void applyPendingHits() {
		for (PendingHit hit : List.copyOf(PENDING_HITS)) {
			if (hit.target().isAlive()) {
				((ProjectileHit) hit.copy()).serverutils$onHitEntity(new EntityHitResult(hit.target(), hit.at()));
			}
			hit.copy().discard();
		}
		PENDING_HITS.clear();
	}

	/** Implemented by a mixin on {@code Projectile}: its protected {@code onHitEntity}. */
	public interface ProjectileHit {
		void serverutils$onHitEntity(EntityHitResult hit);
	}

	static void afterDeath(LivingEntity entity, DamageSource source) {
		Dummy dummy = LOADED.get(entity.getUUID());
		if (dummy == null || !(entity.level() instanceof ServerLevel level)) {
			return;
		}
		MinecraftServer server = level.getServer();
		if (Config.DUMMY_DEATH_MESSAGE.get() && level.getGameRules().get(GameRules.SHOW_DEATH_MESSAGES)) {
			server.getPlayerList().broadcastSystemMessage(entity.getCombatTracker().getDeathMessage(), false);
		}
		ServerPlayer owner = server.getPlayerList().getPlayer(dummy.owner);
		if (owner != null) {
			long ticks = dummy.firstHit < 0 ? 0 : dummy.lastHit - dummy.firstHit;
			MutableComponent message = Component.literal("Your dummy died ").withStyle(ChatFormatting.GRAY)
				.append(Component.literal(number(ticks / 20F) + " s").withStyle(ChatFormatting.GOLD))
				.append(Component.literal(" (" + ticks + (ticks == 1 ? " tick" : " ticks") + ") after the first hit: "
					+ dummy.hits + (dummy.hits == 1 ? " hit, " : " hits, ") + number(dummy.total) + " damage"
					+ (ticks > 0 ? ", " + number(dummy.total / (ticks / 20F)) + " damage/s" : "") + ".").withStyle(ChatFormatting.GRAY));
			owner.sendSystemMessage(message);
			sound(owner, entity, SoundEvents.PLAYER_DEATH);
		}
		int seconds = Config.DUMMY_RESPAWN_SECONDS.get();
		if (seconds > 0) {
			DummyRespawns.get(server).put(new DummyRespawns.Respawn(level.dimension(), entity.position(), entity.getYRot(), dummy.owner,
				entity.getCustomName() == null ? Component.literal("Dummy") : entity.getCustomName(), armorOf(dummy),
				dummy.entity.getProfile(), level.getGameTime() + seconds * 20L));
		}
	}

	// Ticking

	static void tick(MinecraftServer server) {
		applyPendingHits();
		int resetTicks = Config.DUMMY_RESET_SECONDS.get() * 20;
		for (Dummy dummy : LOADED.values()) {
			// Armor's attributes apply on the entity's own tick after it is put on.
			if (dummy.maxHealth != dummy.entity.getMaxHealth() && dummy.entity.isAlive()) {
				dummy.maxHealth = dummy.entity.getMaxHealth();
				if (dummy.hits == 0) {
					heal(dummy);
				} else {
					describe(dummy);
				}
			}
			if (resetTicks > 0 && dummy.hits > 0 && dummy.entity.isAlive()
				&& dummy.entity.level().getGameTime() - dummy.lastHit >= resetTicks) {
				heal(dummy);
			}
		}
		// Discarding fires the unload event, which also edits NUMBERS: loop over a copy.
		for (DamageNumber number : List.copyOf(NUMBERS.values())) {
			Display.TextDisplay display = number.display;
			if (++number.age >= NUMBER_TICKS || display.isRemoved()) {
				NUMBERS.remove(display.getUUID());
				display.discard();
			} else {
				display.setPos(display.getX(), display.getY() + 0.04, display.getZ());
			}
		}
		DummyRespawns respawns = DummyRespawns.get(server);
		for (DummyRespawns.Respawn respawn : respawns.all()) {
			ServerLevel level = server.getLevel(respawn.level());
			if (level == null) {
				respawns.remove(respawn.owner());
			} else if (level.getGameTime() >= respawn.at() && level.isLoaded(net.minecraft.core.BlockPos.containing(respawn.pos()))) {
				// Until its chunk is loaded it keeps waiting.
				respawns.remove(respawn.owner());
				create(level, respawn.pos(), respawn.pos(), respawn.yRot(), respawn.owner(), respawn.name(), respawn.armor(), respawn.skin());
			}
		}
	}

	private static void heal(Dummy dummy) {
		dummy.entity.setHealth(dummy.entity.getMaxHealth());
		dummy.entity.setArrowCount(0);
		dummy.entity.setStingerCount(0);
		dummy.firstHit = -1;
		dummy.hits = 0;
		dummy.total = 0;
		dummy.projectiles.clear();
		describe(dummy);
	}

	private static void describe(Dummy dummy) {
		dummy.entity.setDescription(Component.literal(number(Math.max(0, dummy.entity.getHealth())) + " / "
			+ number(dummy.entity.getMaxHealth()) + " HP").withStyle(ChatFormatting.GRAY));
		dummy.entity.setHideDescription(false);
	}

	private static void showNumber(ServerLevel level, Dummy dummy, float damage) {
		Display.TextDisplay display = EntityTypes.TEXT_DISPLAY.create(level, EntitySpawnReason.TRIGGERED);
		if (display == null) {
			return;
		}
		Mannequin entity = dummy.entity;
		double spread = 0.5;
		display.setPos(entity.getX() + (level.getRandom().nextDouble() - 0.5) * spread, entity.getY() + 1.4,
			entity.getZ() + (level.getRandom().nextDouble() - 0.5) * spread);
		display.setText(Component.literal(number(damage)).withStyle(damage > 0 ? ChatFormatting.RED : ChatFormatting.GRAY, ChatFormatting.BOLD));
		display.setBillboardConstraints(Display.BillboardConstraints.CENTER);
		display.setBackgroundColor(0);
		display.setFlags((byte) (Display.TextDisplay.FLAG_SHADOW | Display.TextDisplay.FLAG_SEE_THROUGH));
		display.setPosRotInterpolationDuration(2);
		display.addTag(NUMBER_TAG);
		NUMBERS.put(display.getUUID(), new DamageNumber(display, dummy.owner));
		level.addFreshEntity(display);
	}

	private static void sound(ServerPlayer owner, Entity at, SoundEvent sound) {
		owner.connection.send(new ClientboundSoundPacket(BuiltInRegistries.SOUND_EVENT.wrapAsHolder(sound), SoundSource.PLAYERS,
			at.getX(), at.getY(), at.getZ(), 1, 1, at.level().getRandom().nextLong()));
	}

	/** Up to two decimals, without trailing zeros: 6, 6.5, 6.25. */
	public static String number(float value) {
		String text = String.format(Locale.ROOT, "%.2f", value);
		return text.contains(".") ? text.replaceAll("0+$", "").replaceAll("\\.$", "") : text;
	}

	// Loading

	static void onLoad(Entity entity, ServerLevel level) {
		if (entity instanceof Display.TextDisplay && entity.entityTags().contains(NUMBER_TAG) && !NUMBERS.containsKey(entity.getUUID())) {
			entity.discard();
			return;
		}
		if (!(entity instanceof Mannequin mannequin) || !entity.entityTags().contains(TAG) || LOADED.containsKey(entity.getUUID())) {
			if (entity instanceof Mannequin && LOADED.containsKey(entity.getUUID())) {
				setUp(LOADED.get(entity.getUUID()));
			}
			return;
		}
		UUID owner = ownerFromTags(entity);
		// /dummy made a new one while this one was unloaded; that one may be dead and waiting to come back.
		if (current(owner).isPresent() || DummyRespawns.get(level.getServer()).of(owner) != null) {
			entity.discard();
			return;
		}
		Dummy dummy = new Dummy(mannequin, owner);
		LOADED.put(entity.getUUID(), dummy);
		setUp(dummy);
	}

	static void onUnload(Entity entity) {
		Dummy dummy = LOADED.get(entity.getUUID());
		if (dummy != null && dummy.entity == entity) {
			LOADED.remove(entity.getUUID());
		}
		DamageNumber number = NUMBERS.get(entity.getUUID());
		if (number != null && number.display == entity) {
			NUMBERS.remove(entity.getUUID());
		}
	}

	static void clear() {
		LOADED.clear();
		NUMBERS.clear();
		PENDING_HITS.clear();
	}
}
