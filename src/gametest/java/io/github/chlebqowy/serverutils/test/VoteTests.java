package io.github.chlebqowy.serverutils.test;

import static io.github.chlebqowy.serverutils.test.AfkInvSeeTests.fails;
import static io.github.chlebqowy.serverutils.test.AfkInvSeeTests.mockPlayer;
import static io.github.chlebqowy.serverutils.test.AfkInvSeeTests.op;
import static io.github.chlebqowy.serverutils.test.AfkInvSeeTests.run;

import io.github.chlebqowy.serverutils.Afk;
import io.github.chlebqowy.serverutils.Config;
import io.github.chlebqowy.serverutils.Votes;
import java.util.List;
import java.util.stream.IntStream;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.PermissionLevel;

/** Votes among admins and among all players. Those of other tests may be online too, so results can come only when the time is up. */
public class VoteTests {
	private static void admin(ServerPlayer player, String command) {
		run(player, PermissionLevel.ADMINS, command);
	}

	private static boolean refused(ServerPlayer player, String command) {
		return fails(player, PermissionLevel.ADMINS, command);
	}

	/** Only works while no vote is running. */
	private static boolean over(ServerPlayer player) {
		return refused(player, "adminvote cancel");
	}

	@GameTest(maxTicks = 1200)
	public void votesOnCommands(GameTestHelper h) {
		MinecraftServer server = h.getLevel().getServer();
		ServerPlayer a = mockPlayer(h, "voteA");
		ServerPlayer b = mockPlayer(h, "voteB");
		ServerPlayer c = mockPlayer(h, "voteC");
		List<ServerPlayer> admins = List.of(a, b, c);
		h.startSequence()
			.thenExecute(() -> {
				h.assertTrue(Config.VOTE_PERCENT_FOR.get() == 80 && Config.VOTE_MIN_ADMINS.get() == 3, "defaults");
				h.assertTrue(!Votes.passes(2, 0, 3, 80) && Votes.passes(3, 0, 3, 80) && !Votes.passes(2, 1, 3, 80), "3 votes");
				h.assertTrue(!Votes.passes(3, 1, 3, 80) && Votes.passes(4, 1, 3, 80) && !Votes.passes(0, 5, 3, 80), "4 and 5 votes");

				admins.forEach(player -> op(server, player.nameAndId()));
				Config.VOTE_SECONDS.set(10);
				h.assertTrue(fails(a, PermissionLevel.ALL, "adminvote ask hello"), "admins only");
				h.assertTrue(refused(a, "adminvote yes") && over(a), "no vote yet");
				h.assertTrue(refused(a, "adminvote run tagg @s add voted"), "typo");
				h.assertTrue(refused(a, "adminvote run tag @s add"), "incomplete");
				h.assertTrue(refused(a, "adminvote run stop"), "nothing the admin couldn't run alone");
				h.assertTrue(refused(a, "adminvote run adminvote ask hello"), "no votes about votes");

				admin(a, "adminvote run /tag @s add voted");
				h.assertTrue(refused(b, "adminvote ask another"), "one at a time");
				h.assertTrue(refused(a, "adminvote yes"), "the one who asks has voted yes");
				h.assertTrue(refused(b, "adminvote cancel"), "only they can cancel");
				h.assertTrue(refused(b, "adminvote yes 1000000"), "the button of another vote");
				admin(b, "adminvote no");
				admin(b, "adminvote yes");
			})
			.thenIdle(20)
			.thenExecute(() -> {
				h.assertTrue(!a.entityTags().contains("voted"), "two votes are not enough");
				admin(c, "adminvote yes");
			})
			.thenWaitUntil(() -> h.assertTrue(a.entityTags().contains("voted"), "runs as the one who asked"))
			.thenExecute(() -> {
				h.assertTrue(!b.entityTags().contains("voted") && over(a), "only once, and then it is over");

				admin(a, "adminvote run tag @s add changed");
				admin(b, "adminvote yes");
				admin(c, "adminvote no");
			})
			.thenIdle(20)
			.thenExecute(() -> {
				h.assertTrue(refused(b, "adminvote ask another"), "everyone voted and it is below 80%, but it doesn't fail early");
				admin(c, "adminvote yes");
			})
			.thenWaitUntil(() -> h.assertTrue(a.entityTags().contains("changed"), "passes after someone changed their mind"))
			.thenExecute(() -> {
				admin(a, "adminvote run tag @s add against");
				admin(b, "adminvote yes");
				admin(c, "adminvote no");
			})
			.thenIdle(205)
			.thenExecute(() -> {
				h.assertTrue(over(a) && !a.entityTags().contains("against"), "2 of 3 is less than 80%");

				admin(a, "adminvote run tag @s add few");
				admin(b, "adminvote yes");
			})
			.thenIdle(205)
			.thenExecute(() -> {
				h.assertTrue(over(a) && !a.entityTags().contains("few"), "time is up with two votes");

				admin(a, "adminvote run tag @s add cancelled");
				admin(a, "adminvote cancel");
				h.assertTrue(refused(b, "adminvote yes"), "cancelled");

				admin(a, "adminvote ask more spawn protection?");
				admin(a, "adminvote cancel");

				Config.VOTE_SECONDS.set(Config.VOTE_SECONDS.defaultValue);
				admins.forEach(player -> {
					server.getPlayerList().deop(player.nameAndId());
					server.getPlayerList().remove(player);
				});
			})
			.thenSucceed();
	}

	private static void player(ServerPlayer player, String command) {
		run(player, PermissionLevel.ALL, command);
	}

	@GameTest(maxTicks = 1200)
	public void votesAmongPlayers(GameTestHelper h) {
		MinecraftServer server = h.getLevel().getServer();
		List<ServerPlayer> players = IntStream.range(0, 8).mapToObj(i -> mockPlayer(h, "playerVote" + i)).toList();
		ServerPlayer first = players.getFirst();
		ServerPlayer last = players.getLast();
		h.startSequence()
			.thenExecute(() -> {
				h.assertTrue(Config.PLAYER_VOTE_PERCENT_FOR.get() == 80 && Config.PLAYER_VOTE_MIN_PLAYERS.get() == 8, "defaults");
				h.assertTrue(!Votes.passes(7, 0, 8, 80) && Votes.passes(7, 1, 8, 80) && !Votes.passes(6, 2, 8, 80), "8 votes");
				Config.PLAYER_VOTE_SECONDS.set(10);
				Config.PLAYER_VOTE_MIN_PLAYERS.set(1000);
				h.assertTrue(fails(first, PermissionLevel.ALL, "playervote ask hello"), "not enough players online");
				Config.PLAYER_VOTE_MIN_PLAYERS.set(8);

				h.assertTrue(fails(first, PermissionLevel.ALL, "playervote run tag @s add voted"), "nothing they couldn't run alone");
				h.assertTrue(fails(first, PermissionLevel.ALL, "playervote run playervote ask hello"), "no votes about votes");
				player(first, "playervote run afk");
				h.assertTrue(fails(last, PermissionLevel.ALL, "playervote ask another"), "one at a time");
				players.subList(1, 7).forEach(player -> player(player, "playervote yes"));
			})
			.thenIdle(205)
			.thenExecute(() -> {
				h.assertTrue(fails(first, PermissionLevel.ALL, "playervote cancel") && !Afk.isAfk(first), "7 votes are not enough");

				player(first, "playervote run afk");
				players.subList(1, 6).forEach(player -> player(player, "playervote yes"));
				players.subList(6, 8).forEach(player -> player(player, "playervote no"));
			})
			.thenIdle(150)
			.thenExecute(() -> {
				h.assertTrue(fails(last, PermissionLevel.ALL, "playervote ask another"), "below 80%, but it doesn't fail early");
				player(last, "playervote yes");
			})
			.thenWaitUntil(() -> h.assertTrue(Afk.isAfk(first), "7 of 8 passes, and runs as the one who asked"))
			.thenExecute(() -> {
				h.assertTrue(!Afk.isAfk(last), "only as them");
				Config.PLAYER_VOTE_SECONDS.set(Config.PLAYER_VOTE_SECONDS.defaultValue);
				players.forEach(player -> server.getPlayerList().remove(player));
			})
			.thenSucceed();
	}
}
