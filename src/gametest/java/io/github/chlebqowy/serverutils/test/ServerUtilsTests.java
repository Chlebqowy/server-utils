package io.github.chlebqowy.serverutils.test;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import io.github.chlebqowy.serverutils.Changelog;
import io.github.chlebqowy.serverutils.CommandList;
import io.github.chlebqowy.serverutils.Config;
import io.github.chlebqowy.serverutils.NameColors;
import io.github.chlebqowy.serverutils.SmallCaps;
import io.github.chlebqowy.serverutils.test.ChunkloadTests.User;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.commands.CommandBuildContext;
import net.minecraft.commands.arguments.ComponentArgument;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.PermissionLevel;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.flag.FeatureFlags;
import net.minecraft.world.scores.Scoreboard;
import net.minecraft.world.scores.TeamColor;

/** The config command, command access, name colors and permanent effects. */
public class ServerUtilsTests {
	@GameTest
	public void configCommandAndAccess(GameTestHelper h) throws IOException {
		User player = new User(h, "accessPlayer", PermissionLevel.ALL);
		User admin = ChunkloadTests.admin(h, "accessAdmin");

		player.fail(h, "server-utils", "");
		player.fail(h, "perm-effect list", ""); // Admin only by default
		admin.run("perm-effect list");

		player.run("namecolor red");
		admin.run("server-utils commands namecolor admin");
		player.fail(h, "namecolor blue", "");
		admin.run("namecolor blue");
		admin.run("server-utils commands namecolor disabled");
		admin.fail(h, "namecolor blue", "");
		admin.fail(h, "server-utils commands namecolor sometimes", "");
		admin.run("server-utils commands namecolor all");
		player.run("namecolor reset");
		admin.run("namecolor reset");

		admin.run("server-utils name-colors max-length 40");
		h.assertTrue(Config.NAME_MAX_LENGTH.get() == 40, "applies at once");
		JsonObject json = JsonParser.parseString(Files.readString(Config.path())).getAsJsonObject();
		h.assertTrue(json.getAsJsonObject("name-colors").get("max-length").getAsInt() == 40
			&& json.getAsJsonObject("commands").get("namecolor").getAsString().equals("all")
			&& json.getAsJsonObject("chunkload").has("max-chunks-player"), "saved in sections: " + json);
		admin.fail(h, "server-utils name-colors max-length 0", "");
		admin.run("server-utils name-colors max-length 32");

		admin.run("server-utils");
		h.assertTrue(admin.lastReply().contains("perm-effect") && admin.lastReply().contains("string-dupe"), admin.lastReply());
		admin.run("server-utils commands");
		h.assertTrue(admin.lastReply().contains("perm-effect = admin") && admin.lastReply().contains("chunkload = all"), admin.lastReply());
		admin.run("server-utils string-dupe enabled");
		h.assertTrue(admin.lastReply().contains("enabled = true"), admin.lastReply());

		admin.run("server-utils log 5");
		h.assertTrue(admin.lastReply().contains("accessAdmin: set name-colors.max-length to 32"), admin.lastReply());
		admin.run("server-utils log");
		h.assertTrue(admin.lastReply().startsWith("Admin log, last"), admin.lastReply());
		h.succeed();
	}

	@GameTest
	public void nameColorRules(GameTestHelper h) throws CommandSyntaxException {
		var parser = ComponentArgument.textComponent(CommandBuildContext.simple(h.getLevel().registryAccess(), FeatureFlags.DEFAULT_FLAGS));
		var all = new NameColors.Rules(true, true, true, 256);
		h.assertTrue(NameColors.parseText(parser, "'[VIP] '", all).getString().equals("[VIP] "), "tag");
		h.assertTrue(NameColors.parseText(parser, "'&6A &rB'", all).getString().equals("A B"), "codes");
		h.assertTrue(NameColors.parseText(parser, "'{text:\"Hi\",bold:true}'", all).getStyle().isBold(), "component");
		h.assertTrue(NameColors.parseText(parser, "'[\"a\",{text:\"b\"}]'", all).getString().equals("ab"), "list");
		h.assertTrue(NameColors.parseText(parser, "reset", all).getString().isEmpty(), "reset");

		var strict = new NameColors.Rules(false, false, false, 5);
		h.assertTrue(NameColors.parseText(parser, "'&6A'", strict).getString().equals("&6A"), "codes off keeps &");
		assertFails(h, () -> NameColors.parseText(parser, "'{text:\"Hi\"}'", strict), "Text components are turned off");
		assertFails(h, () -> NameColors.check(NameColors.parseText(parser, "'&kX'", all), strict), "Obfuscated");
		assertFails(h, () -> NameColors.check(Component.literal("123456"), strict), "At most 5");
		NameColors.check(Component.literal("12345"), strict);

		var board = new Scoreboard();
		var replies = new ArrayList<Component>();
		var old = board.addPlayerTeam("old");
		board.addPlayerToTeam("Alex", old);
		String cmd = "prefix 'Hi '";
		assertFails(h, () -> NameColors.apply(board, "Alex", "nc_test", cmd, true, false, t -> { }, replies::add), "can't take you out");
		NameColors.apply(board, "Alex", "nc_test", cmd, false, true, t -> { }, replies::add);
		h.assertTrue(board.getPlayersTeam("Alex") == old && board.getPlayerTeam("nc_test") == null, "asks first");
		var yes = replies.getFirst().getSiblings().getFirst();
		h.assertTrue(yes.getStyle().getClickEvent().equals(new ClickEvent.RunCommand(cmd + NameColors.CONFIRM)), "yes button");
		NameColors.apply(board, "Alex", "nc_test", cmd, true, true, t -> t.setPlayerPrefix(Component.literal("Hi ")), replies::add);
		NameColors.apply(board, "Alex", "nc_test", "namecolor red", false, true, t -> t.setColor(Optional.of(TeamColor.RED)), replies::add);
		var team = board.getPlayersTeam("Alex");
		h.assertTrue(team.getName().equals("nc_test") && team.getPlayerPrefix().getString().equals("Hi ")
			&& team.getColor().orElseThrow() == TeamColor.RED, "own team");
		h.succeed();
	}

	private interface Action {
		void run() throws CommandSyntaxException;
	}

	private static void assertFails(GameTestHelper h, Action action, String expected) {
		try {
			action.run();
		} catch (CommandSyntaxException e) {
			h.assertTrue(e.getMessage().contains(expected), "failed with: " + e.getMessage());
			return;
		}
		h.fail("should have failed with " + expected);
	}

	@GameTest(maxTicks = 200)
	public void permEffectsLastThroughDeath(GameTestHelper h) {
		User admin = ChunkloadTests.admin(h, "effectAdmin");
		ServerPlayer[] player = {AfkInvSeeTests.mockPlayer(h, "effectPlayer")};
		String name = player[0].getGameProfile().name();
		Config.PERM_CHECK_TICKS.set(5);
		h.startSequence()
			.thenExecute(() -> {
				admin.fail(h, "perm-effect give " + name + " minecraft:instant_health", "can't be permanent");
				Config.PERM_MAX_STRENGTH.set(3);
				admin.fail(h, "perm-effect give " + name + " minecraft:speed 4", "highest strength");
				Config.PERM_MAX_STRENGTH.set(Config.PERM_MAX_STRENGTH.defaultValue);
				admin.run("perm-effect give " + name + " minecraft:speed 3");
				admin.run("perm-effect give " + name + " minecraft:speed 2");
				h.assertTrue(admin.lastReply().contains("Speed II to " + name + " (was Speed III)"), admin.lastReply());
				admin.fail(h, "perm-effect give " + name + " minecraft:speed 2", "already have");
				admin.run("perm-effect give " + name + " minecraft:night_vision");

				// Admins edit name colors of others, without the player limits. The test world may still have this
				// name in an earlier run's team, so the switch is confirmed.
				String target = "@a[name=" + name + "]";
				User someone = new User(h, "colorPlayer", PermissionLevel.ALL);
				someone.fail(h, "prefix for " + target + " 'x'", "");
				admin.run("prefix for " + target + " '&k&6Hi' confirm-team-switch");
				admin.run("namecolor for " + target + " gold");
				var team = h.getLevel().getServer().getScoreboard().getPlayersTeam(name);
				h.assertTrue(team.getName().equals("nc_" + player[0].getUUID()) && team.getPlayerPrefix().getString().equals("Hi")
					&& team.getColor().orElseThrow() == TeamColor.GOLD, "set by an admin");
				admin.run("prefix for " + target + " reset");
				admin.run("namecolor for " + target + " reset");
				MobEffectInstance speed = player[0].getEffect(MobEffects.SPEED);
				h.assertTrue(speed != null && speed.getAmplifier() == 1 && speed.isInfiniteDuration() && !speed.isVisible() && speed.showIcon(),
					"given as infinite Speed II without particles: " + speed);
				player[0].removeAllEffects(); // Like milk
			})
			.thenIdle(6)
			.thenExecute(() -> {
				h.assertTrue(player[0].hasEffect(MobEffects.SPEED) && player[0].hasEffect(MobEffects.NIGHT_VISION), "back after milk");
				player[0] = player[0].level().getServer().getPlayerList().respawn(player[0], false, Entity.RemovalReason.KILLED);
				h.assertTrue(player[0].hasEffect(MobEffects.SPEED), "back right after respawning");

				admin.run("server-utils perm-effect particles true");
				h.assertTrue(player[0].getEffect(MobEffects.SPEED).isVisible(), "style changes apply at once");
				admin.run("server-utils perm-effect particles false");

				admin.run("perm-effect list " + name);
				h.assertTrue(admin.lastReply().contains(name + ": Speed II [x], Night Vision [x]"), admin.lastReply());
				admin.run("perm-effect remove " + name + " minecraft:speed");
				h.assertTrue(!player[0].hasEffect(MobEffects.SPEED) && player[0].hasEffect(MobEffects.NIGHT_VISION), "removed only speed");

				admin.run("perm-effect give @everyone minecraft:haste");
				h.assertTrue(player[0].hasEffect(MobEffects.HASTE), "everyone gets it");
				admin.run("perm-effect remove " + name + " minecraft:haste");
				h.assertTrue(!player[0].hasEffect(MobEffects.HASTE) && admin.lastReply().contains("left them out of everyone's Haste"), admin.lastReply());
				admin.run("perm-effect list");
				h.assertTrue(admin.lastReply().contains("@everyone: Haste [x]") && admin.lastReply().contains("left out of: Haste"), admin.lastReply());
				admin.run("perm-effect give " + name + " minecraft:haste");
				h.assertTrue(player[0].hasEffect(MobEffects.HASTE), "given back");
				admin.run("perm-effect remove " + name + " minecraft:haste");
				admin.run("perm-effect remove @everyone minecraft:haste");
				h.assertTrue(!player[0].hasEffect(MobEffects.HASTE), "gone for everyone");

				admin.run("server-utils perm-effect active false");
				h.assertTrue(!player[0].hasEffect(MobEffects.NIGHT_VISION), "turned off");
				admin.run("server-utils perm-effect active true");
				h.assertTrue(player[0].hasEffect(MobEffects.NIGHT_VISION), "turned on");
				admin.run("perm-effect remove " + name + " all");
				h.assertTrue(!player[0].hasEffect(MobEffects.NIGHT_VISION), "all removed");
				admin.fail(h, "perm-effect remove " + name + " all", "no permanent effects");
			})
			.thenIdle(6)
			.thenExecute(() -> {
				h.assertTrue(player[0].getActiveEffects().isEmpty(), "nothing comes back");
				Config.PERM_CHECK_TICKS.set(Config.PERM_CHECK_TICKS.defaultValue);
				player[0].level().getServer().getPlayerList().remove(player[0]);
			})
			.thenSucceed();
	}

	@GameTest
	public void versionAndChangelog(GameTestHelper h) {
		String version = Changelog.version();
		h.assertTrue(Changelog.release(version).isPresent(), "CHANGELOG.md has an entry for " + version);
		h.assertTrue(Changelog.compare("1.10.0", "1.9.0") > 0 && Changelog.compare("1.4", "1.4.0") == 0, "numeric order");
		var parsed = Changelog.releases().stream().filter(release -> release.version().equals("1.2.0")).findFirst().orElseThrow();
		h.assertTrue(parsed.lines().stream().anyMatch(line -> line.endsWith("redstone blocks per kind of block")), "continued lines are joined: " + parsed.lines());

		User admin = ChunkloadTests.admin(h, "versionAdmin");
		admin.run("server-utils version");
		h.assertTrue(admin.lastReply().startsWith("Chlebqowy Server Utils " + version) && admin.lastReply().contains("Releases: "), admin.lastReply());
		admin.run("server-utils version 1.0.0");
		h.assertTrue(admin.lastReply().contains("Overlapping chunkloads"), admin.lastReply());
		admin.fail(h, "server-utils version 9.9.9", "No release");
		new User(h, "versionPlayer", PermissionLevel.ALL).fail(h, "server-utils version", "");

		MinecraftServer server = h.getLevel().getServer();
		UUID id = UUID.randomUUID();
		h.assertTrue(Changelog.forJoin(server, id, false, false).isEmpty(), "nothing for players without /commands");
		String told = Changelog.forJoin(server, id, false, true).orElseThrow().getString();
		h.assertTrue(told.contains("/commands") && !told.contains(version), "players are only told about /commands: " + told);
		h.assertTrue(Changelog.forJoin(server, id, false, true).isEmpty(), "once per version");
		Changelog.Seen.get(server).setSeen(id, "1.2.0");
		Config.CHANGELOG_ON_JOIN.set(false);
		h.assertTrue(Changelog.forJoin(server, id, true, true).isEmpty(), "turned off");
		Config.CHANGELOG_ON_JOIN.set(true);
		String text = Changelog.forJoin(server, id, true, true).orElseThrow().getString();
		h.assertTrue(text.startsWith("Chlebqowy Server Utils was updated from 1.2.0 to " + version) && text.contains("\n1.3.0")
			&& text.contains("\n" + version) && text.endsWith("[Your commands]") && !text.contains("Admin log in"), "skipped releases, not older ones: " + text);
		h.assertTrue(Changelog.forJoin(server, id, true, true).isEmpty(), "only once");
		h.assertTrue(Changelog.forJoin(server, UUID.randomUUID(), true, true).map(Component::getString)
			.map(first -> first.startsWith("Chlebqowy Server Utils ") && !first.contains("\n1.3.0")).orElse(true),
			"a new admin gets only what changed since the server's previous version");
		h.succeed();
	}

	@GameTest
	public void commandListShowsOnlyYours(GameTestHelper h) {
		h.assertTrue(CommandList.SUMMARIES.keySet().equals(Set.copyOf(Config.Section.COMMANDS.options())), "every command is described");
		User player = new User(h, "listPlayer", PermissionLevel.ALL);
		player.run("commands");
		String list = player.lastReply();
		h.assertTrue(list.contains("\n/commands - ") && list.contains("\n/duel - ") && list.contains("\n/chunkload - "), "player: " + list);
		h.assertTrue(!list.contains("/viewplayer") && !list.contains("/server-utils"), "no admin commands: " + list);
		User admin = ChunkloadTests.admin(h, "listAdmin");
		admin.run("commands");
		h.assertTrue(admin.lastReply().contains("\n/viewplayer - ") && admin.lastReply().contains("\n/server-utils - "), "admin: " + admin.lastReply());
		h.succeed();
	}

	@GameTest
	public void smallCaps(GameTestHelper h) {
		String all = SmallCaps.convert("The quick brown fox jumps over the lazy DOG");
		h.assertTrue(all.equals("ᴛʜᴇ ǫᴜɪᴄᴋ ʙʀᴏᴡɴ ꜰᴏx ᴊᴜᴍᴘꜱ ᴏᴠᴇʀ ᴛʜᴇ ʟᴀᴢʏ ᴅᴏɢ"), all);
		String polish = SmallCaps.convert("Żółw, 100%! 😀");
		h.assertTrue(polish.equals("ᴢᴏʟᴡ, 100%! 😀"), "accents dropped, the rest kept: " + polish);
		String codes = SmallCaps.convert("&6&lVip R&D &");
		h.assertTrue(codes.equals("&6&lᴠɪᴘ ʀ&ᴅ &"), "formatting codes kept: " + codes);
		h.assertTrue(SmallCaps.describe(all).getStyle().getClickEvent().equals(new ClickEvent.CopyToClipboard(all)), "copies it");
		User player = new User(h, "capsPlayer", PermissionLevel.ALL);
		player.run("smallcaps Hello there");
		h.assertTrue(player.lastReply().equals("ʜᴇʟʟᴏ ᴛʜᴇʀᴇ [Copy]"), player.lastReply());
		h.succeed();
	}
}
