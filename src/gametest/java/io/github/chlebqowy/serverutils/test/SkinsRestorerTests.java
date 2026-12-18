package io.github.chlebqowy.serverutils.test;

import com.mojang.authlib.GameProfile;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.UUID;
import io.github.chlebqowy.serverutils.Config;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.network.ServerLoginPacketListenerImpl;
import net.skinsrestorer.shared.listeners.AdminInfoListenerAdapter;
import net.skinsrestorer.shared.listeners.OfflineModeWarningService;
import net.skinsrestorer.shared.subjects.SRPlayer;
import net.skinsrestorer.shared.update.UpdateCause;
import net.skinsrestorer.shared.update.UpdateCheckerGitHub;

/**
 * The login fix, with a stand-in for SkinsRestorer. runGameTest forces the fix on, since SkinsRestorer isn't installed.
 * Checks that the profile SkinsRestorer picks is the one the player is built from. Real logins aren't covered.
 */
public class SkinsRestorerTests {
	public static GameProfile selected;
	public static GameProfile packet;

	@GameTest
	public void loginKeepsSkinsRestorerProfile(GameTestHelper h) throws ReflectiveOperationException {
		Class<ServerLoginPacketListenerImpl> type = ServerLoginPacketListenerImpl.class;
		Field field = type.getDeclaredField("authenticatedProfile");
		// Fabric API's networking also hooks this method and needs the connection.
		Field connection = type.getDeclaredField("connection");
		connection.setAccessible(true);
		Method finish = type.getDeclaredMethod("finishLoginAndWaitForClient", GameProfile.class);
		field.setAccessible(true);
		finish.setAccessible(true);
		Field unsafeField = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
		unsafeField.setAccessible(true);
		sun.misc.Unsafe unsafe = (sun.misc.Unsafe) unsafeField.get(null);

		GameProfile base = new GameProfile(UUID.randomUUID(), "Player");
		for (String scenario : new String[]{"unchanged", "own skin", "override", "rejoin"}) {
			Object handler = unsafe.allocateInstance(type);
			field.set(handler, base);
			connection.set(handler, new Connection(PacketFlow.SERVERBOUND));
			packet = null;
			selected = scenario.equals("unchanged") ? null : new GameProfile(base.id(), base.name());
			finish.invoke(handler, base);
			GameProfile expected = selected == null ? base : selected;
			h.assertTrue(packet == expected && field.get(handler) == expected, scenario + ": the player would get the wrong profile");
		}
		selected = null;
		h.succeed();
	}

	@GameTest
	public void warningsCanBeHidden(GameTestHelper h) {
		SRPlayer player = new SRPlayer() {
		};
		var launcher = new OfflineModeWarningService();
		var admins = new AdminInfoListenerAdapter();
		var updates = new UpdateCheckerGitHub();
		Runnable join = () -> {
			launcher.handleConnect(player);
			admins.handleConnect(player);
			updates.printUpdateAvailable(UpdateCause.STARTUP, "15.12.7", false);
		};
		h.assertTrue(Config.SR_HIDE_LAUNCHER_WARNING.defaultValue && Config.SR_HIDE_UPDATE_WARNING.defaultValue, "hidden by default");
		join.run();
		h.assertTrue(launcher.warnings == 0 && admins.outdatedMessages == 0 && updates.banners == 0, "all hidden");
		Config.SR_HIDE_LAUNCHER_WARNING.set(false);
		join.run();
		h.assertTrue(launcher.warnings == 1 && admins.outdatedMessages == 0 && updates.banners == 0, "launcher warning back");
		Config.SR_HIDE_UPDATE_WARNING.set(false);
		join.run();
		h.assertTrue(launcher.warnings == 2 && admins.outdatedMessages == 1 && updates.banners == 1, "update warnings back");
		Config.SR_HIDE_LAUNCHER_WARNING.set(true);
		Config.SR_HIDE_UPDATE_WARNING.set(true);
		h.succeed();
	}
}
