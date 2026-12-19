package io.github.chlebqowy.serverutils.test;

import static io.github.chlebqowy.serverutils.test.AfkInvSeeTests.fails;
import static io.github.chlebqowy.serverutils.test.AfkInvSeeTests.mockPlayer;
import static io.github.chlebqowy.serverutils.test.AfkInvSeeTests.op;
import static io.github.chlebqowy.serverutils.test.AfkInvSeeTests.run;

import io.github.chlebqowy.serverutils.AdminVote;
import io.github.chlebqowy.serverutils.Config;
import java.util.List;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.PermissionLevel;

/** Votes among admins. Admins of other tests may be online too, so results can come only when the time is up. */
public class AdminVoteTests {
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
				h.assertTrue(!AdminVote.passes(2, 0) && AdminVote.passes(3, 0) && !AdminVote.passes(2, 1), "3 votes");
				h.assertTrue(!AdminVote.passes(3, 1) && AdminVote.passes(4, 1) && !AdminVote.passes(0, 5), "4 and 5 votes");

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
}
