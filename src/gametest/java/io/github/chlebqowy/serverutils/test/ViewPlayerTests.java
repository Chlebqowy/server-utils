package io.github.chlebqowy.serverutils.test;

import static io.github.chlebqowy.serverutils.test.AfkInvSeeTests.fails;
import static io.github.chlebqowy.serverutils.test.AfkInvSeeTests.mockPlayer;
import static io.github.chlebqowy.serverutils.test.AfkInvSeeTests.op;
import static io.github.chlebqowy.serverutils.test.AfkInvSeeTests.run;

import io.github.chlebqowy.serverutils.Vanish;
import io.github.chlebqowy.serverutils.ViewPlayer;
import io.netty.channel.embedded.EmbeddedChannel;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.game.ClientboundBundlePacket;
import net.minecraft.network.protocol.game.ClientboundPlayerChatPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoRemovePacket;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.network.protocol.game.ServerboundChunkBatchReceivedPacket;
import net.minecraft.network.protocol.game.ServerboundClientCommandPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerCommonPacketListenerImpl;
import net.minecraft.server.permissions.PermissionLevel;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.phys.Vec3;

/** /viewplayer: hidden, follows through everything, and always back to the start. */
public class ViewPlayerTests {
	/** Mock clients don't confirm chunks by themselves, and nobody sees entities in chunks they don't have. */
	private static void receiveChunks(ServerPlayer... players) {
		for (ServerPlayer player : players) {
			player.connection.handleChunkBatchReceived(new ServerboundChunkBatchReceivedPacket(64));
		}
	}

	private static boolean listed(ServerPlayer player) {
		return ClientboundPlayerInfoUpdatePacket.createPlayerInitializing(List.of(player)).entries().getFirst().listed();
	}

	private static void isBack(GameTestHelper h, ServerPlayer viewer, Vec3 start, String when) {
		h.assertTrue(viewer.level() == h.getLevel() && viewer.position().distanceTo(start) < 0.01, when + ": back at " + viewer.position());
		h.assertTrue(viewer.gameMode() == GameType.SURVIVAL && viewer.getCamera() == viewer, when + ": old game mode");
		h.assertTrue(!ViewPlayer.isViewing(viewer.getUUID()) && !ViewPlayer.isAway(viewer) && listed(viewer), when + ": visible again");
	}

	/** How others' clients see it: the packets they were sent since the last call. */
	static List<Object> received(ServerPlayer player) {
		try {
			Field connection = ServerCommonPacketListenerImpl.class.getDeclaredField("connection");
			connection.setAccessible(true);
			Field channel = Connection.class.getDeclaredField("channel");
			channel.setAccessible(true);
			EmbeddedChannel sent = (EmbeddedChannel) channel.get(connection.get(player.connection));
			sent.flush();
			var messages = sent.outboundMessages();
			List<Object> packets = new ArrayList<>();
			for (Object message : messages) {
				if (message instanceof ClientboundBundlePacket bundle) {
					bundle.subPackets().forEach(packets::add);
				} else {
					packets.add(message);
				}
			}
			messages.clear();
			return packets;
		} catch (ReflectiveOperationException e) {
			throw new AssertionError(e);
		}
	}

	static boolean told(List<Object> packets, String text) {
		return packets.stream().anyMatch(packet -> packet instanceof ClientboundSystemChatPacket chat && chat.content().getString().equals(text));
	}

	static boolean introduced(List<Object> packets, ServerPlayer player) {
		return packets.stream().anyMatch(packet -> packet instanceof ClientboundPlayerInfoUpdatePacket info
			&& info.newEntries().stream().anyMatch(entry -> entry.profileId().equals(player.getUUID())));
	}

	static boolean online(MinecraftServer server, ServerPlayer player) {
		return List.of(server.getPlayerNames()).contains(player.getGameProfile().name());
	}

	/** Joins with the saved player file, like a real login. */
	static ServerPlayer rejoin(MinecraftServer server, ServerPlayer old) {
		var cookie = CommonListenerCookie.createInitial(old.getGameProfile(), false);
		ServerPlayer player = new ServerPlayer(server, server.overworld(), cookie.gameProfile(), cookie.clientInformation());
		player.load(TagValueInput.create(ProblemReporter.DISCARDING, server.registryAccess(),
			server.playerDataStorage.load(old.nameAndId()).orElseThrow()));
		Connection connection = new Connection(PacketFlow.SERVERBOUND);
		new EmbeddedChannel(connection);
		server.getPlayerList().placeNewPlayer(connection, player, cookie);
		return player;
	}

	@GameTest(maxTicks = 3000)
	public void viewsAndReturns(GameTestHelper h) {
		MinecraftServer server = h.getLevel().getServer();
		ServerPlayer[] viewer = {mockPlayer(h, "viewAdmin")};
		ServerPlayer[] target = {mockPlayer(h, "viewTarget")};
		ServerLevel nether = server.getLevel(Level.NETHER);
		Vec3 start = Vec3.atBottomCenterOf(h.absolutePos(new BlockPos(2, 2, 2)));
		op(server, viewer[0].nameAndId());
		h.startSequence()
			.thenExecute(() -> {
				viewer[0].setGameMode(GameType.SURVIVAL);
				viewer[0].teleportTo(h.getLevel(), start.x, start.y, start.z, Set.of(), 30, 10, true);
				target[0].setGameMode(GameType.CREATIVE);
				target[0].teleportTo(h.getLevel(), start.x + 300, start.y + 20, start.z, Set.of(), 0, 0, true);
				h.assertTrue(fails(viewer[0], PermissionLevel.ALL, "viewplayer on viewTarget"), "admins only");
				h.assertTrue(fails(viewer[0], PermissionLevel.ADMINS, "viewplayer on viewAdmin"), "not yourself");
				h.assertTrue(fails(viewer[0], PermissionLevel.ADMINS, "viewplayer off"), "not viewing yet");

				run(target[0], PermissionLevel.ALL, "msg viewAdmin hello");
				h.assertTrue(online(server, viewer[0]), "online before");
				run(viewer[0], PermissionLevel.ADMINS, "viewplayer on viewTarget");
				h.assertTrue(!online(server, viewer[0]) && online(server, target[0]), "no name suggestion");
				h.assertTrue(server.getPlayerCount() == server.getPlayerList().getPlayerCount() - Vanish.names().size(), "not counted");
				h.assertTrue(fails(target[0], PermissionLevel.ALL, "msg viewAdmin hello"), "players can't find them");
				run(target[0], PermissionLevel.ADMINS, "msg viewAdmin hello");
				run(viewer[0], PermissionLevel.ADMINS, "msg viewTarget hello");
				h.assertTrue(viewer[0].isSpectator() && !listed(viewer[0]) && listed(target[0]), "hidden spectator");
				h.assertTrue(fails(target[0], PermissionLevel.ADMINS, "viewplayer on viewAdmin"), "no viewing in circles");
			})
			.thenWaitUntil(() -> {
				receiveChunks(viewer[0], target[0]);
				h.assertTrue(viewer[0].getCamera() == target[0], "camera on them, far away");
			})
			.thenExecute(() -> {
				List<Object> packets = received(target[0]);
				h.assertTrue(told(packets, "viewAdmin left the game") && packets.stream().anyMatch(packet ->
					packet instanceof ClientboundPlayerInfoRemovePacket remove && remove.profileIds().contains(viewer[0].getUUID())), "seems to leave");
				h.assertTrue(packets.stream().noneMatch(packet -> packet instanceof ClientboundPlayerChatPacket chat
					&& chat.sender().equals(viewer[0].getUUID())), "no signed chat from someone unknown");

				ServerPlayer late = mockPlayer(h, "viewLate");
				List<Object> first = received(late);
				h.assertTrue(introduced(first, target[0]) && !introduced(first, viewer[0]), "whoever joins later isn't told");
				server.getPlayerList().remove(late);
			})
			.thenExecute(() -> viewer[0].setShiftKeyDown(true))
			.thenIdle(5)
			.thenExecute(() -> {
				viewer[0].setShiftKeyDown(false);
				h.assertTrue(viewer[0].getCamera() == viewer[0] && ViewPlayer.isViewing(viewer[0].getUUID()), "sneaking looks around");
				run(viewer[0], PermissionLevel.ADMINS, "viewplayer on viewTarget");
			})
			.thenWaitUntil(() -> {
				receiveChunks(viewer[0], target[0]);
				h.assertTrue(viewer[0].getCamera() == target[0], "follows again");
			})
			.thenExecute(() -> target[0].teleportTo(h.getLevel(), start.x - 500, start.y + 20, start.z, Set.of(), 0, 0, true))
			.thenIdle(3)
			.thenWaitUntil(() -> {
				receiveChunks(viewer[0], target[0]);
				h.assertTrue(viewer[0].getCamera() == target[0] && viewer[0].distanceTo(target[0]) < 1, "follows a long teleport");
			})
			.thenExecute(() -> target[0].teleportTo(nether, 8, 200, 8, Set.of(), 0, 0, true))
			.thenIdle(3)
			.thenWaitUntil(() -> {
				receiveChunks(viewer[0], target[0]);
				h.assertTrue(viewer[0].level() == nether && viewer[0].getCamera() == target[0], "into the Nether");
			})
			.thenExecute(() -> {
				var advancement = server.getAdvancements().get(Identifier.withDefaultNamespace("story/enter_the_nether"));
				h.assertTrue(!viewer[0].getAdvancements().getOrStartProgress(advancement).isDone(), "no advancement for watching");
				target[0].kill(nether);
			})
			.thenIdle(3)
			.thenExecute(() -> {
				h.assertTrue(ViewPlayer.isViewing(viewer[0].getUUID()) && viewer[0].isSpectator(), "waits while they are dead");
				target[0].connection.handleClientCommand(new ServerboundClientCommandPacket(ServerboundClientCommandPacket.Action.PERFORM_RESPAWN));
				target[0] = server.getPlayerList().getPlayer(target[0].getUUID());
				h.assertTrue(target[0].isAlive(), "respawned");
			})
			.thenWaitUntil(() -> {
				receiveChunks(viewer[0], target[0]);
				h.assertTrue(viewer[0].getCamera() == target[0], "follows after they respawn");
			})
			.thenExecute(() -> {
				run(viewer[0], PermissionLevel.ADMINS, "viewplayer off");
				isBack(h, viewer[0], start, "off");
				h.assertTrue(online(server, viewer[0]) && !Vanish.isVanished(viewer[0]), "online again");
				List<Object> packets = received(target[0]);
				h.assertTrue(told(packets, "viewAdmin joined the game") && introduced(packets, viewer[0]), "seems to join");
				h.assertTrue(Math.abs(viewer[0].getYRot() - 30) < 0.01, "looking the same way");

				// Cut off while viewing, in another dimension.
				target[0].teleportTo(nether, 8, 200, 8, Set.of(), 0, 0, true);
				run(viewer[0], PermissionLevel.ADMINS, "viewplayer on viewTarget");
			})
			.thenIdle(3)
			.thenExecute(() -> {
				h.assertTrue(viewer[0].level() == nether, "with them");
				server.getPlayerList().remove(viewer[0]);
				viewer[0] = rejoin(server, viewer[0]);
				isBack(h, viewer[0], start, "rejoined");

				run(viewer[0], PermissionLevel.ADMINS, "viewplayer on viewTarget");
			})
			.thenIdle(3)
			.thenExecute(() -> server.getPlayerList().remove(target[0]))
			.thenIdle(2)
			.thenExecute(() -> {
				isBack(h, viewer[0], start, "they left");
				server.getPlayerList().deop(viewer[0].nameAndId());
				server.getPlayerList().remove(viewer[0]);
			})
			.thenSucceed();
	}
}
