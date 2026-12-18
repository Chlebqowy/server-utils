package io.github.chlebqowy.serverutils;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.Holder;
import net.minecraft.core.UUIDUtil;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import org.jspecify.annotations.Nullable;

/**
 * Effects given with {@code /perm-effect}: one list for everyone and one per player. A player's own effect replaces
 * everyone's of the same kind, and a player can be left out of single effects of everyone's list. Saved in
 * {@code data/serverutils/perm_effects.dat}. They are given as infinite effects and given back after death, milk, totems
 * and {@code /effect clear}. What was given is remembered, so a removed effect is also taken from a player who was
 * offline at the time, when they join. Server thread only.
 */
public final class PermEffects extends SavedData {
	/** @param amplifier strength minus one, as Minecraft counts it */
	public record Effect(Holder<MobEffect> effect, int amplifier) {
		static final Codec<Effect> CODEC = RecordCodecBuilder.create(i -> i.group(
			MobEffect.CODEC.fieldOf("effect").forGetter(Effect::effect),
			Codec.intRange(0, 255).fieldOf("amplifier").forGetter(Effect::amplifier)
		).apply(i, Effect::new));

		public int strength() {
			return amplifier + 1;
		}
	}

	/**
	 * @param excluded effects of everyone's list this player doesn't get
	 * @param given what this last gave the player, to take away what is no longer on a list
	 */
	public record Entry(UUID id, String name, List<Effect> effects, List<Holder<MobEffect>> excluded, List<Effect> given) {
		static final Codec<Entry> CODEC = RecordCodecBuilder.create(i -> i.group(
			UUIDUtil.CODEC.fieldOf("id").forGetter(Entry::id),
			Codec.STRING.fieldOf("name").forGetter(Entry::name),
			Effect.CODEC.listOf().fieldOf("effects").forGetter(Entry::effects),
			MobEffect.CODEC.listOf().optionalFieldOf("excluded", List.of()).forGetter(Entry::excluded),
			Effect.CODEC.listOf().optionalFieldOf("given", List.of()).forGetter(Entry::given)
		).apply(i, Entry::new));

		public Entry {
			effects = List.copyOf(effects);
			excluded = List.copyOf(excluded);
			given = List.copyOf(given);
		}

		boolean isEmpty() {
			return effects.isEmpty() && excluded.isEmpty() && given.isEmpty();
		}
	}

	private static final Codec<PermEffects> CODEC = RecordCodecBuilder.create(i -> i.group(
		Entry.CODEC.listOf().fieldOf("players").forGetter(storage -> List.copyOf(storage.byId.values())),
		Effect.CODEC.listOf().optionalFieldOf("everyone", List.of()).forGetter(storage -> List.copyOf(storage.everyone))
	).apply(i, PermEffects::new));
	public static final SavedDataType<PermEffects> TYPE = new SavedDataType<>(
		Identifier.fromNamespaceAndPath(ServerUtils.ID, "perm_effects"), () -> new PermEffects(List.of(), List.of()), CODEC, null
	);

	private static int ticks;

	private final Map<UUID, Entry> byId = new LinkedHashMap<>();
	private final List<Effect> everyone;

	private PermEffects(List<Entry> entries, List<Effect> everyone) {
		entries.forEach(entry -> byId.put(entry.id(), entry));
		this.everyone = new ArrayList<>(everyone);
	}

	public static PermEffects get(MinecraftServer server) {
		return server.getDataStorage().computeIfAbsent(TYPE);
	}

	/** Players with their own effects or left out of some of everyone's. */
	public List<Entry> listed() {
		return byId.values().stream().filter(entry -> !entry.effects().isEmpty() || !entry.excluded().isEmpty()).toList();
	}

	public List<Effect> everyone() {
		return List.copyOf(everyone);
	}

	public List<Effect> of(UUID player) {
		return entry(player, "").effects();
	}

	public List<Holder<MobEffect>> excluded(UUID player) {
		return entry(player, "").excluded();
	}

	public @Nullable Effect find(UUID player, Holder<MobEffect> effect) {
		return find(of(player), effect);
	}

	public @Nullable Effect findEveryone(Holder<MobEffect> effect) {
		return find(everyone, effect);
	}

	/** What the player should have: everyone's list without what they are left out of, with their own on top. */
	public List<Effect> effective(UUID player) {
		Map<Holder<MobEffect>, Effect> effects = new LinkedHashMap<>();
		List<Holder<MobEffect>> excluded = excluded(player);
		everyone.stream().filter(effect -> !excluded.contains(effect.effect())).forEach(effect -> effects.put(effect.effect(), effect));
		of(player).forEach(effect -> effects.put(effect.effect(), effect));
		return List.copyOf(effects.values());
	}

	/** Adds the effect to the player's own list, or changes its strength, and includes them in everyone's again. */
	public @Nullable Effect put(UUID player, String name, Effect effect) {
		Entry entry = entry(player, name);
		Effect previous = find(entry.effects(), effect.effect());
		List<Effect> effects = new ArrayList<>(entry.effects());
		effects.removeIf(e -> e.effect().equals(effect.effect()));
		effects.add(effect);
		List<Holder<MobEffect>> excluded = new ArrayList<>(entry.excluded());
		excluded.remove(effect.effect());
		update(new Entry(player, name, effects, excluded, entry.given()));
		return previous;
	}

	public @Nullable Effect remove(UUID player, Holder<MobEffect> effect) {
		Entry entry = entry(player, "");
		Effect previous = find(entry.effects(), effect);
		if (previous != null) {
			List<Effect> effects = new ArrayList<>(entry.effects());
			effects.remove(previous);
			update(new Entry(player, entry.name(), effects, entry.excluded(), entry.given()));
		}
		return previous;
	}

	/** Leaves the player out of this effect of everyone's list. False if they already were. */
	public boolean exclude(UUID player, String name, Holder<MobEffect> effect) {
		Entry entry = entry(player, name);
		if (entry.excluded().contains(effect)) {
			return false;
		}
		List<Holder<MobEffect>> excluded = new ArrayList<>(entry.excluded());
		excluded.add(effect);
		update(new Entry(player, name, entry.effects(), excluded, entry.given()));
		return true;
	}

	public @Nullable Effect putEveryone(Effect effect) {
		Effect previous = findEveryone(effect.effect());
		everyone.removeIf(e -> e.effect().equals(effect.effect()));
		everyone.add(effect);
		setDirty();
		return previous;
	}

	public @Nullable Effect removeEveryone(Holder<MobEffect> effect) {
		Effect previous = findEveryone(effect);
		if (previous != null) {
			everyone.remove(previous);
			// Nobody needs to be left out of an effect that is gone.
			for (Entry entry : List.copyOf(byId.values())) {
				if (entry.excluded().contains(effect)) {
					List<Holder<MobEffect>> excluded = new ArrayList<>(entry.excluded());
					excluded.remove(effect);
					update(new Entry(entry.id(), entry.name(), entry.effects(), excluded, entry.given()));
				}
			}
			setDirty();
		}
		return previous;
	}

	static void tick(MinecraftServer server) {
		if (++ticks >= Config.PERM_CHECK_TICKS.get()) {
			ticks = 0;
			applyAll(server);
		}
	}

	static void applyAll(MinecraftServer server) {
		server.getPlayerList().getPlayers().forEach(PermEffects::apply);
	}

	/**
	 * Takes away what this gave and is no longer on a list, then gives effects that are missing, weaker or styled
	 * differently.
	 */
	public static void apply(ServerPlayer player) {
		PermEffects storage = get(player.level().getServer());
		List<Effect> wanted = Config.PERM_EFFECTS.get() ? storage.effective(player.getUUID()) : List.of();
		Entry entry = storage.entry(player.getUUID(), player.getGameProfile().name());
		for (Effect given : entry.given()) {
			if (!wanted.contains(given)) {
				takeAway(player, given);
			}
		}
		boolean particles = Config.PERM_PARTICLES.get();
		boolean icon = Config.PERM_ICON.get();
		for (Effect effect : wanted) {
			MobEffectInstance current = player.getEffect(effect.effect());
			// A stronger effect from a potion or beacon is left alone. Ours comes back when it runs out.
			if (current == null || current.getAmplifier() < effect.amplifier() || current.getAmplifier() == effect.amplifier()
				&& (!current.isInfiniteDuration() || current.isVisible() != particles || current.showIcon() != icon)) {
				player.addEffect(new MobEffectInstance(effect.effect(), MobEffectInstance.INFINITE_DURATION, effect.amplifier(), false, particles, icon));
			}
		}
		if (!entry.given().equals(wanted)) {
			storage.update(new Entry(entry.id(), player.getGameProfile().name(), entry.effects(), entry.excluded(), wanted));
		}
	}

	/** Removes the effect from the player if it is the infinite one this gave, and leaves potions and beacons alone. */
	static void takeAway(ServerPlayer player, Effect effect) {
		MobEffectInstance current = player.getEffect(effect.effect());
		if (current != null && current.isInfiniteDuration() && current.getAmplifier() == effect.amplifier()) {
			player.removeEffect(effect.effect());
		}
	}

	private Entry entry(UUID player, String name) {
		Entry entry = byId.get(player);
		return entry != null ? entry : new Entry(player, name, List.of(), List.of(), List.of());
	}

	private void update(Entry entry) {
		if (entry.isEmpty()) {
			byId.remove(entry.id());
		} else {
			byId.put(entry.id(), entry);
		}
		setDirty();
	}

	private static @Nullable Effect find(Collection<Effect> effects, Holder<MobEffect> effect) {
		return effects.stream().filter(e -> e.effect().equals(effect)).findFirst().orElse(null);
	}
}
