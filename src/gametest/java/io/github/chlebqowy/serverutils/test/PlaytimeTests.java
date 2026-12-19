package io.github.chlebqowy.serverutils.test;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import io.github.chlebqowy.serverutils.Playtime;
import io.github.chlebqowy.serverutils.test.ChunkloadTests.User;
import java.time.LocalDate;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.PermissionLevel;
import net.minecraft.server.players.NameAndId;
import net.minecraft.stats.Stats;

/** /playtime: totals from the vanilla statistic, AFK time and days, for online and offline players. */
public class PlaytimeTests {
	private static final int MINUTE = 20 * 60;
	private static final int HOUR = 60 * MINUTE;

	@GameTest
	public void durations(GameTestHelper h) {
		h.assertValueEqual(Playtime.duration(0), "0s", "nothing");
		h.assertValueEqual(Playtime.duration(MINUTE - 1), "59s", "below a minute");
		h.assertValueEqual(Playtime.duration(MINUTE), "1m", "a minute");
		h.assertValueEqual(Playtime.duration(3 * HOUR), "3h 0m", "hours");
		h.assertValueEqual(Playtime.duration(53L * HOUR + 3 * MINUTE), "2d 5h 3m", "days");
		h.succeed();
	}

	@GameTest
	public void formats(GameTestHelper h) {
		long ticks = 53L * HOUR + 3 * MINUTE + 7 * 20;
		String[][] formats = {
			{"+%d %H %M %S", "02 05 03 07"}, {"+%-dd %-Hh", "2d 5h"}, {"+%H:%M", "53:03"}, {"+%R", "53:03"}, {"+%T", "53:03:07"},
			{"+%M", "3183"}, {"+%d days %M", "02 days 303"}, {"+%s", "190987"}, {"+100%% $1 %%H", "100% $1 %H"}, {"+", ""}
		};
		try {
			for (String[] format : formats) {
				h.assertValueEqual(Playtime.format(ticks, format[0]), format[1], format[0]);
			}
		} catch (CommandSyntaxException e) {
			throw new AssertionError(e);
		}
		for (String wrong : new String[] {"%H", "+%Y", "+%", "+%-"}) {
			try {
				Playtime.format(ticks, wrong);
			} catch (CommandSyntaxException e) {
				continue;
			}
			h.fail(wrong + " should be refused");
		}
		h.succeed();
	}

	@GameTest(maxTicks = 100)
	public void totalsAndDays(GameTestHelper h) {
		MinecraftServer server = h.getLevel().getServer();
		// Counts are kept between runs, so every run needs a player nobody has counted yet.
		String name = "pt" + System.currentTimeMillis() % 1_000_000_000;
		ServerPlayer player = AfkInvSeeTests.mockPlayer(h, name);
		NameAndId id = player.nameAndId();
		User viewer = new User(h, "playtimeViewer", PermissionLevel.ALL);
		LocalDate today = LocalDate.now();
		h.startSequence()
			.thenExecute(() -> {
				Playtime data = Playtime.get(server);
				data.add(id, today, 2 * HOUR, HOUR / 2);
				data.add(id, today.minusDays(1), 3 * HOUR, 0);
				data.add(id, today.minusDays(3), HOUR, HOUR);
				player.getStats().setValue(player, Stats.CUSTOM.get(Stats.PLAY_TIME), 50 * HOUR + 30 * MINUTE);

				AfkInvSeeTests.run(player, PermissionLevel.ALL, "playtime");
				AfkInvSeeTests.run(player, PermissionLevel.ALL, "playtime days no-afk");
				checkTotals(h, viewer, name);
				checkFormats(h, viewer, player, name);

				viewer.run("playtime days " + name);
				String days = viewer.lastReply();
				h.assertTrue(days.contains("\nToday: 2h 0m (30m AFK)\nYesterday: 3h 0m\n") && days.contains(": -\n")
					&& days.contains(": 1h 0m (1h 0m AFK)\nSince ") && days.contains(": 6h 0m\n"), "days, newest first: " + days);
				viewer.run("playtime days no-afk " + name);
				days = viewer.lastReply();
				h.assertTrue(days.contains("\nToday: 1h 30m\nYesterday: 3h 0m\n") && days.contains(": 4h 30m\n"), "days without AFK: " + days);

				Playtime.get(server).add(id, today.minusDays(30), HOUR, 0);
				viewer.run("playtime days " + name);
				h.assertTrue(viewer.lastReply().contains("\nLast 7 days: 6h 0m\n"), "only the last days: " + viewer.lastReply());
				server.getPlayerList().remove(player);
			})
			.thenIdle(2)
			.thenExecute(() -> {
				checkTotals(h, viewer, name.toUpperCase(java.util.Locale.ROOT));
				viewer.run("playtime days " + name);
				viewer.fail(h, "playtime neverPlayedHere1", "");
			})
			.thenSucceed();
	}

	/** The format goes last, with or without a name before it. */
	private static void checkFormats(GameTestHelper h, User viewer, ServerPlayer player, String name) {
		viewer.run("playtime " + name + " +%H:%M");
		h.assertTrue(viewer.lastReply().contains("'s playtime: 50:30\n[Without AFK]"), "only the format: " + viewer.lastReply());
		viewer.run("playtime no-afk " + name + " +%-d days and %-H hours");
		h.assertTrue(viewer.lastReply().contains(" without AFK: 2 days and 1 hours\n"), "with spaces: " + viewer.lastReply());
		viewer.run("playtime days " + name + " +%R");
		h.assertTrue(viewer.lastReply().contains("\nToday: 02:00 (00:30 AFK)\nYesterday: 03:00\n"), "each day: " + viewer.lastReply());
		viewer.fail(h, "playtime " + name + " +%Y", "Unknown %Y");
		viewer.fail(h, "playtime " + name + " %H", "starts with +");
		for (String own : new String[] {"+%H:%M", "no-afk +%T", "days +%H h", "days no-afk +%s", "+hours %H", "+hello"}) {
			AfkInvSeeTests.run(player, PermissionLevel.ALL, "playtime " + own);
		}
	}

	/** The longest playtime in the test world, so it leads the list. Many players of earlier runs follow. */
	@GameTest(maxTicks = 100)
	public void listOfEveryone(GameTestHelper h) {
		MinecraftServer server = h.getLevel().getServer();
		ServerPlayer player = AfkInvSeeTests.mockPlayer(h, "ptList");
		User viewer = new User(h, "playtimeLister", PermissionLevel.ALL);
		h.startSequence()
			.thenExecute(() -> {
				player.getStats().setValue(player, Stats.CUSTOM.get(Stats.PLAY_TIME), 20_000 * HOUR);
				viewer.run("playtime list");
				String list = viewer.lastReply();
				h.assertTrue(list.startsWith("Everyone's playtime") && list.contains("\n1. ptList: 833d 8h 0m")
					&& list.contains(" together: ") && list.contains("[Without AFK]"), "online player leads: " + list);
				viewer.run("playtime list +%H:%M");
				h.assertTrue(viewer.lastReply().contains("\n1. ptList: 20000:00"), "format: " + viewer.lastReply());
				viewer.run("playtime list no-afk 1 +%-H hours");
				h.assertTrue(viewer.lastReply().startsWith("Everyone's playtime without AFK")
					&& viewer.lastReply().contains("\n1. ptList: 20000 hours\n"), "page and format: " + viewer.lastReply());
				viewer.fail(h, "playtime list 100000", "only");
				viewer.fail(h, "playtime list 0", "");
				player.getStats().setValue(player, Stats.CUSTOM.get(Stats.PLAY_TIME), 20_001 * HOUR);
				server.getPlayerList().remove(player);
			})
			.thenIdle(2)
			.thenExecute(() -> {
				for (int i = 0; i < 2; i++) {
					viewer.run("playtime list +%H");
					h.assertTrue(viewer.lastReply().contains("\n1. ptList: 20001"), "offline, from the file: " + viewer.lastReply());
				}
			})
			.thenSucceed();
	}

	private static void checkTotals(GameTestHelper h, User viewer, String name) {
		viewer.run("playtime " + name);
		String total = viewer.lastReply();
		h.assertTrue(total.contains("'s playtime: 2d 2h 30m\n2d 1h 0m without AFK, 1h 30m AFK\nAFK time is only counted since "), "total: " + total);
		viewer.run("playtime no-afk " + name);
		total = viewer.lastReply();
		h.assertTrue(total.contains("'s playtime without AFK: 2d 1h 0m\n2d 2h 30m with 1h 30m AFK\n"), "without AFK: " + total);
	}
}
