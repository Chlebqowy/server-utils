package io.github.chlebqowy.serverutils.test;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import io.github.chlebqowy.serverutils.Afk;
import io.github.chlebqowy.serverutils.Config;
import io.github.chlebqowy.serverutils.Playtime;
import com.mojang.authlib.GameProfile;
import io.netty.channel.embedded.EmbeddedChannel;
import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.UUID;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.server.network.CommonListenerCookie;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestSequence;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.LevelBasedPermissionSet;
import net.minecraft.server.permissions.PermissionLevel;
import net.minecraft.server.players.NameAndId;
import net.minecraft.util.Util;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.Vec3;

/** AFK detection and the inventory and ender chest views. */
public class AfkInvSeeTests {
	private static CommandSourceStack as(ServerPlayer player, PermissionLevel permission) {
		return player.createCommandSourceStack().withPermission(LevelBasedPermissionSet.forLevel(permission));
	}

	static void run(ServerPlayer player, PermissionLevel permission, String command) {
		try {
			player.level().getServer().getCommands().getDispatcher().execute(command, as(player, permission));
		} catch (CommandSyntaxException e) {
			throw new AssertionError("/" + command + " failed: " + e.getMessage(), e);
		}
	}

	static boolean fails(ServerPlayer player, PermissionLevel permission, String command) {
		try {
			player.level().getServer().getCommands().getDispatcher().execute(command, as(player, permission));
			return false;
		} catch (CommandSyntaxException e) {
			return true;
		}
	}

	/**
	 * A mock player with its own name: the game's mock players are all called test-mock-player, so names would mix up
	 * between tests. Their items from earlier runs are cleared.
	 */
	static ServerPlayer mockPlayer(GameTestHelper h, String name) {
		var cookie = CommonListenerCookie.createInitial(new GameProfile(UUID.nameUUIDFromBytes(name.getBytes()), name), false);
		ServerPlayer player = new ServerPlayer(h.getLevel().getServer(), h.getLevel(), cookie.gameProfile(), cookie.clientInformation());
		Connection connection = new Connection(PacketFlow.SERVERBOUND);
		new EmbeddedChannel(connection);
		h.getLevel().getServer().getPlayerList().placeNewPlayer(connection, player, cookie);
		player.getInventory().clearContent();
		player.getEnderChestInventory().clearContent();
		for (EquipmentSlot slot : EquipmentSlot.values()) {
			player.setItemSlot(slot, ItemStack.EMPTY);
		}
		return player;
	}

	/** Ops on the test server get level 0, so the level is given. */
	private static void op(MinecraftServer server, NameAndId player) {
		server.getPlayerList().op(player, Optional.of(LevelBasedPermissionSet.forLevel(PermissionLevel.ADMINS)), Optional.empty());
	}

	/** Moves the player's last activity into the past, as if they had been idle that long. */
	private static void idleFor(ServerPlayer player, long millis) {
		try {
			Field field = ServerPlayer.class.getDeclaredField("lastActionTime");
			field.setAccessible(true);
			field.setLong(player, Util.getMillis() - millis);
		} catch (ReflectiveOperationException e) {
			throw new AssertionError(e);
		}
	}

	private static boolean hurts(ServerPlayer player, DamageSource source) {
		player.setHealth(player.getMaxHealth());
		player.damageCooldownTime = 0;
		return player.hurtServer(player.level(), source, 2);
	}

	/** True if an explosion next to the player took health. */
	private static boolean explosionHurts(ServerPlayer player) {
		player.setHealth(player.getMaxHealth());
		player.damageCooldownTime = 0;
		player.level().explode(null, player.getX() + 1, player.getY() + 0.5, player.getZ(), 1.5F, Level.ExplosionInteraction.NONE);
		return player.getHealth() < player.getMaxHealth();
	}

	/** Runs after the tag and kick checks, which turn AFK off for everyone for a moment. */
	private static void protection(GameTestHelper h, GameTestSequence sequence) {
		ServerPlayer player = mockPlayer(h, "afkSafe");
		Zombie[] zombie = new Zombie[1];
		sequence
			.thenExecute(() -> {
				player.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
				player.setGameMode(GameType.SURVIVAL);
				Vec3 pos = h.absoluteVec(new Vec3(3.5, 4, 3.5));
				player.snapTo(pos.x, pos.y, pos.z);
				zombie[0] = EntityTypes.ZOMBIE.spawn(h.getLevel(), h.absolutePos(new BlockPos(1, 2, 1)), EntitySpawnReason.COMMAND);
				Config.AFK_PROTECTION_SECONDS.set(3600);
				run(player, PermissionLevel.ALL, "afk");
			})
			.thenIdle(5)
			.thenExecute(() -> {
				h.assertTrue(Afk.isAfk(player), "AFK at once");
				h.assertTrue(hurts(player, player.damageSources().cactus()) && player.canBeSeenAsEnemy() && player.getGravity() > 0,
					"/afk has to wait");
				player.resetLastActionTime();
			})
			.thenIdle(2)
			.thenExecute(() -> {
				Config.AFK_IDLE_SKIPS_WAIT.set(false);
				idleFor(player, Config.AFK_MINUTES.get() * 60_000L + 1000);
			})
			.thenIdle(2)
			.thenExecute(() -> {
				h.assertTrue(Afk.isAfk(player) && player.canBeSeenAsEnemy(), "idling has to wait too without idle-skips-wait");
				Config.AFK_IDLE_SKIPS_WAIT.set(true);
			})
			.thenIdle(2)
			.thenExecute(() -> {
				var sources = player.damageSources();
				h.assertTrue(!hurts(player, sources.cactus()) && !hurts(player, sources.fellOutOfWorld())
					&& !hurts(player, sources.mobAttack(zombie[0])) && !explosionHurts(player), "immune");
				h.assertTrue(!player.addEffect(new MobEffectInstance(MobEffects.POISON, 100))
					&& player.addEffect(new MobEffectInstance(MobEffects.REGENERATION, 100))
					&& player.addEffect(new MobEffectInstance(MobEffects.SLOWNESS, MobEffectInstance.INFINITE_DURATION)),
					"only harmful effects that aren't permanent are refused");
				h.assertTrue(!player.canBeSeenAsEnemy() && !zombie[0].canAttack(player), "mobs can't target them");
				h.assertTrue(player.getGravity() == 0, "no gravity: " + player.getGravity());

				Config.AFK_EXPLOSIONS_HURT.set(true);
				h.assertTrue(explosionHurts(player) && !hurts(player, sources.cactus()), "only explosions hurt with explosions-hurt");
				Config.AFK_EXPLOSIONS_HURT.set(false);
				Config.AFK_IMMUNE.set(false);
				Config.AFK_HIDDEN_FROM_MOBS.set(false);
				Config.AFK_NO_GRAVITY.set(false);
				h.assertTrue(hurts(player, sources.cactus()) && player.canBeSeenAsEnemy(), "options turn it off at once");
			})
			.thenIdle(2)
			.thenExecute(() -> {
				h.assertTrue(player.getGravity() > 0, "gravity back with no-gravity off");
				Config.AFK_IMMUNE.set(true);
				Config.AFK_HIDDEN_FROM_MOBS.set(true);
				Config.AFK_NO_GRAVITY.set(true);
			})
			.thenIdle(2)
			.thenExecute(() -> {
				h.assertTrue(player.getGravity() == 0 && !player.canBeSeenAsEnemy(), "protected again");
				player.resetLastActionTime();
				h.assertTrue(hurts(player, player.damageSources().cactus()) && player.canBeSeenAsEnemy(), "an action ends it in the same tick");
			})
			.thenIdle(2)
			.thenExecute(() -> {
				h.assertTrue(!Afk.isAfk(player) && player.getGravity() > 0, "gravity back after an action");
				Config.AFK_PROTECTION_SECONDS.set(0);
				run(player, PermissionLevel.ALL, "afk");
			})
			.thenIdle(2)
			.thenExecute(() -> {
				h.assertTrue(!player.canBeSeenAsEnemy(), "/afk protects once the wait is over");
				Config.AFK_PROTECTION_SECONDS.set(Config.AFK_PROTECTION_SECONDS.defaultValue);
				player.kill(player.level());
				h.assertTrue(player.isDeadOrDying(), "/kill still works");
				zombie[0].discard();
				player.level().getServer().getPlayerList().remove(player);
			});
	}

	@GameTest(maxTicks = 400)
	public void afkTagKickAndProtection(GameTestHelper h) {
		ServerPlayer player = mockPlayer(h, "afkPlayer");
		ServerPlayer admin = mockPlayer(h, "afkAdmin");
		MinecraftServer server = h.getLevel().getServer();
		NameAndId adminId = admin.nameAndId();
		long[] afkTicks = new long[1];
		GameTestSequence sequence = h.startSequence();
		sequence
			.thenExecute(() -> {
				h.assertTrue(player.getTabListDisplayName() == null, "no tag while active");
				afkTicks[0] = Playtime.get(server).afkTicks(player.getUUID());
				run(player, PermissionLevel.ALL, "afk");
				h.assertTrue(Afk.isAfk(player), "/afk marks you");
				Component tab = player.getTabListDisplayName();
				h.assertTrue(tab != null && tab.getString().equals(player.getGameProfile().name() + " [AFK]"), "tab name: " + tab);
				Component tag = tab.getSiblings().getLast();
				h.assertTrue(tag.getStyle().getColor() != null
					&& tag.getStyle().getColor().equals(net.minecraft.network.chat.TextColor.fromLegacyFormat(ChatFormatting.DARK_GRAY)),
					"the tag is dark gray: " + tag.getStyle());
			})
			.thenIdle(25)
			.thenExecute(() -> {
				h.assertTrue(Afk.isAfk(player), "still AFK without activity");
				long counted = Playtime.get(server).afkTicks(player.getUUID()) - afkTicks[0];
				h.assertTrue(counted >= 20 && counted <= 30, "AFK ticks are counted: " + counted);
				player.resetLastActionTime();
			})
			.thenIdle(25)
			.thenExecute(() -> {
				h.assertTrue(!Afk.isAfk(player) && player.getTabListDisplayName() == null, "any action brings you back");
				long counted = Playtime.get(server).afkTicks(player.getUUID()) - afkTicks[0];
				h.assertTrue(counted <= 30, "active ticks aren't AFK ticks: " + counted);
				idleFor(player, (Config.AFK_MINUTES.get() - 1) * 60_000L);
			})
			.thenIdle(25)
			.thenExecute(() -> {
				h.assertTrue(!Afk.isAfk(player), "not AFK before the set minutes");
				idleFor(player, Config.AFK_MINUTES.get() * 60_000L + 1000);
			})
			.thenIdle(25)
			.thenExecute(() -> {
				h.assertTrue(Afk.isAfk(player), "AFK after the set minutes");
				Config.AFK.set(false);
				h.assertTrue(fails(player, PermissionLevel.ALL, "afk"), "/afk fails when turned off");
			})
			.thenIdle(25)
			.thenExecute(() -> {
				h.assertTrue(!Afk.isAfk(player), "turning AFK off clears the tag");
				Config.AFK.set(true);
				// Kicks, but not admins unless kick-admins is on.
				op(server, adminId);
				Config.AFK_KICK_MINUTES.set(10);
				idleFor(player, 11 * 60_000L);
				idleFor(admin, 11 * 60_000L);
			})
			.thenIdle(25)
			.thenExecute(() -> {
				h.assertTrue(server.getPlayerList().getPlayer(player.getUUID()) == null, "idle player kicked");
				h.assertTrue(server.getPlayerList().getPlayer(admin.getUUID()) != null, "admin stays");
				Config.AFK_KICK_ADMINS.set(true);
			})
			.thenIdle(25)
			.thenExecute(() -> {
				h.assertTrue(server.getPlayerList().getPlayer(admin.getUUID()) == null, "admin kicked with kick-admins");
				Config.AFK_KICK_ADMINS.set(Config.AFK_KICK_ADMINS.defaultValue);
				Config.AFK_KICK_MINUTES.set(Config.AFK_KICK_MINUTES.defaultValue);
				server.getPlayerList().deop(adminId);
			});
		protection(h, sequence);
		sequence.thenSucceed();
	}

	@GameTest(maxTicks = 200)
	public void invseeOnlineAndOffline(GameTestHelper h) {
		MinecraftServer server = h.getLevel().getServer();
		ServerPlayer viewer = mockPlayer(h, "invViewer");
		ServerPlayer target = mockPlayer(h, "invTarget");
		NameAndId viewerId = viewer.nameAndId();
		NameAndId targetId = target.nameAndId();
		String name = targetId.name();
		op(server, viewerId);
		server.services().nameToIdCache().add(targetId);
		h.startSequence()
			.thenExecute(() -> {
				target.getInventory().setItem(0, new ItemStack(Items.DIAMOND, 5));
				target.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.IRON_HELMET));
				target.getEnderChestInventory().setItem(3, new ItemStack(Items.EMERALD, 2));

				h.assertTrue(fails(target, PermissionLevel.ALL, "invsee " + viewerId.name()), "admin only by default");
				h.assertTrue(fails(viewer, PermissionLevel.ADMINS, "invsee " + viewerId.name()), "not yourself");
				run(viewer, PermissionLevel.ADMINS, "invsee " + name);
				var menu = viewer.containerMenu;
				h.assertTrue(menu.getSlot(27).getItem().is(Items.DIAMOND) && menu.getSlot(36).getItem().is(Items.IRON_HELMET),
					"hotbar in the 4th row, armor in the 5th");
				h.assertTrue(menu.getSlot(41).getItem().is(Items.STAINED_GLASS_PANE.gray()) && !menu.getSlot(41).mayPickup(viewer),
					"filler is locked");

				// Hotbar slot 0 to main slot 9, live.
				menu.clicked(27, 0, ContainerInput.PICKUP, viewer);
				menu.clicked(0, 0, ContainerInput.PICKUP, viewer);
				h.assertTrue(target.getInventory().getItem(0).isEmpty() && target.getInventory().getItem(9).getCount() == 5, "moved in their inventory");
				// The helmet into the viewer's own inventory, and filler can't be taken.
				menu.clicked(36, 0, ContainerInput.QUICK_MOVE, viewer);
				menu.clicked(41, 0, ContainerInput.QUICK_MOVE, viewer);
				h.assertTrue(target.getItemBySlot(EquipmentSlot.HEAD).isEmpty() && viewer.getInventory().contains(new ItemStack(Items.IRON_HELMET))
					&& !viewer.getInventory().contains(stack -> stack.is(Items.STAINED_GLASS_PANE.gray())), "helmet taken, filler not");
				viewer.closeContainer();

				run(viewer, PermissionLevel.ADMINS, "endersee " + name);
				h.assertTrue(viewer.containerMenu.getSlot(3).getItem().is(Items.EMERALD), "ender chest");
				viewer.closeContainer();
				server.getPlayerList().remove(target);
			})
			.thenIdle(2)
			.thenExecute(() -> {
				run(viewer, PermissionLevel.ADMINS, "invsee " + name);
				var menu = viewer.containerMenu;
				h.assertTrue(menu.getSlot(0).getItem().getCount() == 5, "offline inventory from their file: " + menu.getSlot(0).getItem());
				// Main slot 9 into the offhand (view slot 40).
				menu.clicked(0, 0, ContainerInput.PICKUP, viewer);
				menu.clicked(40, 0, ContainerInput.PICKUP, viewer);
				viewer.closeContainer();
				run(viewer, PermissionLevel.ADMINS, "endersee " + name);
				viewer.containerMenu.clicked(3, 0, ContainerInput.QUICK_MOVE, viewer);
				viewer.closeContainer();

				CompoundTag saved = server.playerDataStorage.load(targetId).orElseThrow();
				String text = saved.toString();
				h.assertTrue(saved.getListOrEmpty("EnderItems").isEmpty(), "emeralds taken from the file: " + saved.get("EnderItems"));
				h.assertTrue(saved.getListOrEmpty("Inventory").isEmpty() && saved.get("equipment") != null
					&& saved.get("equipment").toString().contains("diamond") && text.contains("offhand"), "diamonds in the offhand: " + saved.get("equipment"));
				h.assertTrue(viewer.getInventory().contains(new ItemStack(Items.EMERALD)), "viewer got the emeralds");
				server.getPlayerList().deop(viewerId);
				server.getPlayerList().remove(viewer);
			})
			.thenSucceed();
	}

	/** Every item of the players and on the viewer's cursor, by type. Filler only counts if somebody got hold of it. */
	private static Map<Item, Integer> count(ServerPlayer viewer, List<ItemStack> others) {
		Map<Item, Integer> counts = new HashMap<>();
		List<ItemStack> all = new ArrayList<>(others);
		all.addAll(stacks(viewer));
		all.add(viewer.containerMenu.getCarried());
		all.stream().filter(stack -> !stack.isEmpty()).forEach(stack -> counts.merge(stack.getItem(), stack.getCount(), Integer::sum));
		return counts;
	}

	private static List<ItemStack> stacks(ServerPlayer player) {
		List<ItemStack> all = new ArrayList<>();
		for (int slot = 0; slot < player.getInventory().getContainerSize(); slot++) {
			all.add(player.getInventory().getItem(slot));
		}
		return all;
	}

	/** The items in the open view, without filler. */
	private static List<ItemStack> viewed(ServerPlayer viewer) {
		List<ItemStack> all = new ArrayList<>();
		for (int slot = 0; slot < 41; slot++) {
			all.add(viewer.containerMenu.getSlot(slot).getItem());
		}
		return all;
	}

	private static void fill(ServerPlayer player, int firstSlot) {
		player.getInventory().setItem(firstSlot, new ItemStack(Items.DIAMOND, 64));
		player.getInventory().setItem(firstSlot + 1, new ItemStack(Items.DIAMOND, 23));
		player.getInventory().setItem(firstSlot + 2, new ItemStack(Items.ENDER_PEARL, 16));
		player.getInventory().setItem(firstSlot + 3, new ItemStack(Items.ENDER_PEARL, 7));
		player.getInventory().setItem(firstSlot + 4, new ItemStack(Items.IRON_SWORD));
		player.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.IRON_HELMET));
		player.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.TORCH, 40));
	}

	/** Everything a client can do that keeps the items in the menu, at random, filler slots included. */
	private static void randomClick(ServerPlayer viewer, Random random) {
		var menu = viewer.containerMenu;
		int slot = random.nextInt(menu.slots.size());
		switch (random.nextInt(6)) {
			case 0, 1 -> menu.clicked(slot, random.nextInt(2), ContainerInput.PICKUP, viewer);
			case 2 -> menu.clicked(slot, random.nextInt(2), ContainerInput.QUICK_MOVE, viewer);
			case 3 -> menu.clicked(slot, random.nextInt(10) == 9 ? 40 : random.nextInt(9), ContainerInput.SWAP, viewer);
			case 4 -> menu.clicked(slot, random.nextInt(2), ContainerInput.PICKUP_ALL, viewer);
			default -> {
				int type = random.nextInt(2);
				menu.clicked(-999, AbstractContainerMenu.getQuickcraftMask(0, type), ContainerInput.QUICK_CRAFT, viewer);
				for (int i = 0; i < 4; i++) {
					menu.clicked(random.nextInt(menu.slots.size()), AbstractContainerMenu.getQuickcraftMask(1, type), ContainerInput.QUICK_CRAFT, viewer);
				}
				menu.clicked(-999, AbstractContainerMenu.getQuickcraftMask(2, type), ContainerInput.QUICK_CRAFT, viewer);
			}
		}
	}

	/** Random clicks never change how many items there are, for an online player and in an offline player's file. */
	@GameTest(maxTicks = 400)
	public void invseeKeepsItemCounts(GameTestHelper h) {
		MinecraftServer server = h.getLevel().getServer();
		ServerPlayer viewer = mockPlayer(h, "countViewer");
		ServerPlayer target = mockPlayer(h, "countTarget");
		NameAndId targetId = target.nameAndId();
		op(server, viewer.nameAndId());
		server.services().nameToIdCache().add(targetId);
		Random random = new Random(42);
		h.startSequence()
			.thenExecute(() -> {
				fill(viewer, 3);
				fill(target, 12);
				run(viewer, PermissionLevel.ADMINS, "invsee countTarget");
				Map<Item, Integer> before = count(viewer, stacks(target));
				for (int i = 0; i < 5000; i++) {
					randomClick(viewer, random);
					Map<Item, Integer> now = count(viewer, stacks(target));
					h.assertTrue(now.equals(before), "online, click " + i + ": " + before + " became " + now);
				}
				viewer.closeContainer();
				h.assertTrue(count(viewer, stacks(target)).equals(before), "online, after closing");
				server.getPlayerList().remove(target);
			})
			.thenIdle(2)
			.thenExecute(() -> {
				run(viewer, PermissionLevel.ADMINS, "invsee countTarget");
				Map<Item, Integer> before = count(viewer, viewed(viewer));
				for (int i = 0; i < 400; i++) {
					randomClick(viewer, random);
					Map<Item, Integer> now = count(viewer, viewed(viewer));
					h.assertTrue(now.equals(before), "offline, click " + i + ": " + before + " became " + now);
				}
				viewer.closeContainer();
				// Opened again, so it comes from the file.
				run(viewer, PermissionLevel.ADMINS, "invsee countTarget");
				h.assertTrue(count(viewer, viewed(viewer)).equals(before), "offline, from the file");
				viewer.closeContainer();

				CompoundTag saved = server.playerDataStorage.load(viewer.nameAndId()).orElseThrow();
				h.assertTrue(saved.getListOrEmpty("Inventory").size() == stacks(viewer).stream().limit(36).filter(stack -> !stack.isEmpty()).count(),
					"the viewer's own file is saved along");
				server.getPlayerList().deop(viewer.nameAndId());
				server.getPlayerList().remove(viewer);
			})
			.thenSucceed();
	}

	/** Respawning makes a new player object with the same stacks, and a dead player's inventory is thrown away. */
	@GameTest(maxTicks = 200)
	public void invseeClosesOnRespawnAndDeath(GameTestHelper h) {
		MinecraftServer server = h.getLevel().getServer();
		ServerPlayer viewer = mockPlayer(h, "respawnViewer");
		ServerPlayer[] target = {mockPlayer(h, "respawnTarget")};
		op(server, viewer.nameAndId());
		server.services().nameToIdCache().add(target[0].nameAndId());
		h.startSequence()
			.thenExecute(() -> {
				target[0].getInventory().setItem(0, new ItemStack(Items.DIAMOND, 5));
				viewer.getInventory().setItem(0, new ItemStack(Items.EMERALD, 3));
				run(viewer, PermissionLevel.ADMINS, "invsee respawnTarget");
				var menu = viewer.containerMenu;
				// Like leaving the End: everything is kept.
				target[0] = server.getPlayerList().respawn(target[0], true, Entity.RemovalReason.CHANGED_DIMENSION);
				h.assertTrue(!menu.stillValid(viewer), "the view is of the old player object");
				menu.clicked(27, 0, ContainerInput.SWAP, viewer);
				h.assertTrue(target[0].getInventory().getItem(0).getCount() == 5 && viewer.getInventory().getItem(0).is(Items.EMERALD)
					&& !viewer.getInventory().contains(new ItemStack(Items.DIAMOND)), "clicks in the old view do nothing");
				viewer.closeContainer();

				run(viewer, PermissionLevel.ADMINS, "invsee respawnTarget");
				h.assertTrue(viewer.containerMenu.stillValid(viewer) && viewer.containerMenu.getSlot(27).getItem().getCount() == 5, "works on the new one");
				target[0].setHealth(0);
				h.assertTrue(!viewer.containerMenu.stillValid(viewer), "closes when they die");
				viewer.closeContainer();
				h.assertTrue(fails(viewer, PermissionLevel.ADMINS, "invsee respawnTarget"), "not while dead");
				run(viewer, PermissionLevel.ADMINS, "endersee respawnTarget");
				h.assertTrue(viewer.containerMenu.stillValid(viewer), "the ender chest is kept through death");
				viewer.closeContainer();
				server.getPlayerList().remove(target[0]);
			})
			.thenIdle(2)
			.thenExecute(() -> {
				h.assertTrue(fails(viewer, PermissionLevel.ADMINS, "invsee respawnTarget"), "left while dead");
				server.getPlayerList().deop(viewer.nameAndId());
				server.getPlayerList().remove(viewer);
			})
			.thenSucceed();
	}

	/** Unreadable items and large stacks in the file survive, and a click that can't be saved is undone. */
	@GameTest(maxTicks = 200)
	public void invseeOfflineFileIsSafe(GameTestHelper h) {
		MinecraftServer server = h.getLevel().getServer();
		ServerPlayer viewer = mockPlayer(h, "fileViewer");
		ServerPlayer target = mockPlayer(h, "fileTarget");
		NameAndId targetId = target.nameAndId();
		Path directory = server.getWorldPath(LevelResource.PLAYER_DATA_DIR);
		Path file = directory.resolve(targetId.id() + ".dat");
		Path backup = directory.resolve(targetId.id() + ".dat_old");
		op(server, viewer.nameAndId());
		server.services().nameToIdCache().add(targetId);
		h.startSequence()
			.thenExecute(() -> {
				target.getInventory().setItem(9, new ItemStack(Items.DIAMOND, 5));
				target.getInventory().setItem(10, new ItemStack(Items.ENDER_PEARL, 64));
				server.getPlayerList().remove(target);
			})
			.thenIdle(2)
			.thenExecute(() -> {
				try {
					CompoundTag saved = server.playerDataStorage.load(targetId).orElseThrow();
					CompoundTag gone = new CompoundTag();
					gone.putString("id", "removedmod:gadget");
					gone.putInt("count", 1);
					CompoundTag goneInSlot = gone.copy();
					goneInSlot.putByte("Slot", (byte) 20);
					saved.getListOrEmpty("Inventory").add(goneInSlot);
					CompoundTag worn = saved.getCompoundOrEmpty("equipment");
					worn.put("chest", gone);
					saved.put("equipment", worn);
					NbtIo.writeCompressed(saved, file);

					run(viewer, PermissionLevel.ADMINS, "invsee fileTarget");
					var menu = viewer.containerMenu;
					h.assertTrue(menu.getSlot(1).getItem().getCount() == 64, "large stack: " + menu.getSlot(1).getItem());
					menu.clicked(0, 1, ContainerInput.PICKUP, viewer); // Takes 3 of 5
					menu.clicked(63, 0, ContainerInput.PICKUP, viewer);
					String text = server.playerDataStorage.load(targetId).orElseThrow().toString();
					h.assertTrue(text.split("removedmod:gadget", -1).length == 3 && text.contains("64"), "unreadable items are kept: " + text);

					// A folder with something in it, where the game wants to put its backup, makes saving fail.
					Files.deleteIfExists(backup);
					Files.createDirectory(backup);
					Files.createFile(backup.resolve("block"));
					Map<Item, Integer> before = count(viewer, viewed(viewer));
					menu.clicked(0, 0, ContainerInput.QUICK_MOVE, viewer);
					menu.clicked(1, 1, ContainerInput.THROW, viewer);
					h.assertTrue(menu.getSlot(0).getItem().getCount() == 2 && menu.getSlot(1).getItem().getCount() == 64
						&& count(viewer, viewed(viewer)).equals(before), "undone when the file can't be saved");
					Files.delete(backup.resolve("block"));
					Files.delete(backup);
					menu.clicked(0, 0, ContainerInput.QUICK_MOVE, viewer);
					h.assertTrue(menu.getSlot(0).getItem().isEmpty() && count(viewer, viewed(viewer)).equals(before), "works again afterwards");

					// They join: the open view is over, and they have what the file said.
					ServerPlayer back = mockPlayer(h, "fileTarget");
					h.assertTrue(!menu.stillValid(viewer), "joining ends the offline view");
					server.getPlayerList().remove(back);
					h.assertTrue(!menu.stillValid(viewer), "for good, even if they leave at once");
					viewer.closeContainer();
				} catch (IOException e) {
					throw new AssertionError(e);
				}
				server.getPlayerList().deop(viewer.nameAndId());
				server.getPlayerList().remove(viewer);
			})
			.thenSucceed();
	}
}
