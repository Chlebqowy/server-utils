package io.github.chlebqowy.serverutils;

import static net.minecraft.commands.Commands.argument;
import static net.minecraft.commands.Commands.literal;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.ParseResults;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.context.ContextChain;
import com.mojang.brigadier.context.StringRange;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.suggestion.Suggestion;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import org.jspecify.annotations.Nullable;

/**
 * {@code /adminvote} and {@code /playervote}: a vote among everyone who may use that command, one of each at a time.
 * {@code run} votes on a command that runs when the vote passes, {@code ask} on any text, which somebody then does by
 * hand. A passed command runs as the player who asked, with their own permissions, so a vote never allows more than they
 * could do alone. The outcome is always decided in {@link #tick}. Server thread only.
 */
public final class Votes {
	private static final int TICKS_PER_SECOND = 20;

	private static final Votes ADMIN = new Votes("adminvote", "Admin vote", "admins", Config.ADMINVOTE_COMMAND,
		Config.VOTE_PERCENT_FOR, Config.VOTE_MIN_ADMINS, Config.VOTE_SECONDS);
	private static final Votes PLAYER = new Votes("playervote", "Player vote", "players", Config.PLAYERVOTE_COMMAND,
		Config.PLAYER_VOTE_PERCENT_FOR, Config.PLAYER_VOTE_MIN_PLAYERS, Config.PLAYER_VOTE_SECONDS);
	private static final List<Votes> ALL = List.of(ADMIN, PLAYER);

	/** Never reused while the server runs, so the buttons of an old message can't vote on something new. */
	private static int lastId;

	private final String name;
	private final String title;
	private final String who;
	private final Config.Option<Access> access;
	private final Config.Option<Integer> percentFor;
	private final Config.Option<Integer> minVoters;
	private final Config.Option<Integer> seconds;
	private @Nullable Vote current;

	private Votes(String name, String title, String who, Config.Option<Access> access, Config.Option<Integer> percentFor,
		Config.Option<Integer> minVoters, Config.Option<Integer> seconds) {
		this.name = name;
		this.title = title;
		this.who = who;
		this.access = access;
		this.percentFor = percentFor;
		this.minVoters = minVoters;
		this.seconds = seconds;
	}

	private record Ballot(String name, boolean yes) {
	}

	private record Vote(int id, UUID owner, String ownerName, String text, boolean command, int endTick, Map<UUID, Ballot> ballots) {
		int yes() {
			return (int) ballots.values().stream().filter(Ballot::yes).count();
		}

		int no() {
			return ballots.size() - yes();
		}

		String shown() {
			return command ? "/" + text : text;
		}
	}

	static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
		ALL.forEach(votes -> votes.registerCommand(dispatcher));
	}

	private void registerCommand(CommandDispatcher<CommandSourceStack> dispatcher) {
		dispatcher.register(literal(name).requires(source -> ModCommands.allows(source, access))
			.executes(this::show)
			.then(literal("run").then(argument("command", StringArgumentType.greedyString())
				.suggests((c, builder) -> suggestCommand(dispatcher, c.getSource(), builder))
				.executes(c -> start(c, StringArgumentType.getString(c, "command"), true))))
			.then(literal("ask").then(argument("text", StringArgumentType.greedyString())
				.executes(c -> start(c, StringArgumentType.getString(c, "text"), false))))
			.then(literal("yes").executes(c -> vote(c, true, null))
				.then(argument("id", IntegerArgumentType.integer(1)).executes(c -> vote(c, true, IntegerArgumentType.getInteger(c, "id")))))
			.then(literal("no").executes(c -> vote(c, false, null))
				.then(argument("id", IntegerArgumentType.integer(1)).executes(c -> vote(c, false, IntegerArgumentType.getInteger(c, "id")))))
			.then(literal("cancel").executes(this::cancel)));
	}

	/** Completes the voted command as if it were typed on its own. */
	private static CompletableFuture<Suggestions> suggestCommand(
		CommandDispatcher<CommandSourceStack> dispatcher, CommandSourceStack source, SuggestionsBuilder builder
	) {
		String typed = builder.getRemaining();
		String command = withoutSlash(typed);
		int offset = builder.getStart() + typed.length() - command.length();
		return dispatcher.getCompletionSuggestions(dispatcher.parse(command, source)).thenApply(found -> {
			List<Suggestion> moved = found.getList().stream().map(suggestion -> new Suggestion(
				new StringRange(suggestion.getRange().getStart() + offset, suggestion.getRange().getEnd() + offset),
				suggestion.getText(), suggestion.getTooltip())).toList();
			return Suggestions.create(builder.getInput(), moved);
		});
	}

	private static String withoutSlash(String command) {
		return command.startsWith("/") ? command.substring(1) : command;
	}

	private int start(CommandContext<CommandSourceStack> c, String text, boolean command) throws CommandSyntaxException {
		ServerPlayer player = c.getSource().getPlayerOrException();
		MinecraftServer server = c.getSource().getServer();
		if (current != null) {
			throw ModCommands.error("There is already a vote, by " + current.ownerName() + ". Wait for it to end.");
		}
		int voters = voters(server).size();
		if (voters < minVoters.get()) {
			throw ModCommands.error("A vote needs at least " + minVoters.get() + " " + who + " online, and there "
				+ (voters == 1 ? "is 1." : "are " + voters + "."));
		}
		String shown = (command ? withoutSlash(text) : text).strip();
		if (command) {
			checkCommand(server, player, shown);
		}

		Vote vote = new Vote(++lastId, player.getUUID(), player.getGameProfile().name(), shown, command,
			server.getTickCount() + seconds.get() * TICKS_PER_SECOND, new LinkedHashMap<>());
		vote.ballots().put(player.getUUID(), new Ballot(vote.ownerName(), true));
		current = vote;
		log(vote, "started a vote: ");
		tell(server, describe(server, vote));
		return 1;
	}

	/** Finds typos and missing permissions before anyone votes, instead of after. */
	private static void checkCommand(MinecraftServer server, ServerPlayer player, String command) throws CommandSyntaxException {
		ParseResults<CommandSourceStack> parsed = server.getCommands().getDispatcher().parse(command, player.createCommandSourceStack());
		CommandSyntaxException problem = Commands.getParseException(parsed);
		if (problem != null) {
			throw problem;
		}
		if (ContextChain.tryFlatten(parsed.getContext().build(command)).isEmpty()) {
			throw ModCommands.error("That command isn't complete.");
		}
		if (ALL.stream().anyMatch(votes -> votes.name.equals(parsed.getContext().getNodes().getFirst().getNode().getName()))) {
			throw ModCommands.error("A vote can't be about another vote.");
		}
	}

	private int vote(CommandContext<CommandSourceStack> c, boolean yes, @Nullable Integer id) throws CommandSyntaxException {
		ServerPlayer player = c.getSource().getPlayerOrException();
		Vote vote = running();
		if (id != null && id != vote.id()) {
			throw ModCommands.error("That vote is over.");
		}
		String voter = player.getGameProfile().name();
		Ballot before = vote.ballots().put(player.getUUID(), new Ballot(voter, yes));
		if (before != null && before.yes() == yes) {
			throw ModCommands.error("You already voted " + (yes ? "yes." : "no."));
		}
		tell(c.getSource().getServer(), Component.literal(voter).append(Component.literal(" voted ").withStyle(ChatFormatting.GRAY))
			.append(yes ? Component.literal("yes").withStyle(ChatFormatting.GREEN) : Component.literal("no").withStyle(ChatFormatting.RED))
			.append(Component.literal(" (" + tally(vote) + ")").withStyle(ChatFormatting.GRAY)));
		return 1;
	}

	private int cancel(CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
		Vote vote = running();
		if (!c.getSource().getPlayerOrException().getUUID().equals(vote.owner())) {
			throw ModCommands.error("Only " + vote.ownerName() + " can cancel this vote. You can vote no.");
		}
		current = null;
		log(vote, "cancelled the vote: ");
		tell(c.getSource().getServer(), Component.literal(vote.ownerName() + " cancelled the vote.").withStyle(ChatFormatting.YELLOW));
		return 1;
	}

	private int show(CommandContext<CommandSourceStack> c) {
		if (current != null) {
			Component message = describe(c.getSource().getServer(), current);
			c.getSource().sendSuccess(() -> message, false);
			return 1;
		}
		MutableComponent help = ModCommands.title(title);
		ModCommands.helpLine(help, name + " run <command>", "Vote on a command. It runs as you if the vote passes");
		ModCommands.helpLine(help, name + " ask <text>", "Vote on anything else. Somebody then does it by hand");
		ModCommands.helpLine(help, name + " yes", "Vote yes. You can change your vote until the end");
		ModCommands.helpLine(help, name + " no", "Vote no");
		ModCommands.helpLine(help, name + " cancel", "Stop your own vote");
		help.append(Component.literal("\n" + rules()).withStyle(ChatFormatting.GRAY));
		c.getSource().sendSuccess(() -> help, false);
		return 1;
	}

	private Vote running() throws CommandSyntaxException {
		if (current == null) {
			throw ModCommands.error("There is no vote right now.");
		}
		return current;
	}

	private String rules() {
		return "Passes with " + percentFor.get() + "% yes if at least " + minVoters.get() + " vote.";
	}

	/** Questions among players are no admin action, only commands are. */
	private void log(Vote vote, String action) {
		if (this == ADMIN || vote.command()) {
			AdminLog.log(vote.ownerName(), name + ": " + action + vote.shown());
		}
	}

	private static String tally(Vote vote) {
		return vote.yes() + " yes, " + vote.no() + " no";
	}

	private Component describe(MinecraftServer server, Vote vote) {
		int secondsLeft = Math.max(0, vote.endTick() - server.getTickCount()) / TICKS_PER_SECOND;
		return ModCommands.title(title).append(Component.literal(" by " + vote.ownerName()
				+ (vote.command() ? ", to run" : "")).withStyle(ChatFormatting.GRAY))
			.append("\n").append(Component.literal(vote.shown()).withStyle(vote.command() ? ChatFormatting.AQUA : ChatFormatting.WHITE))
			.append("\n").append(ModCommands.button("Yes", name + " yes " + vote.id(), true, ChatFormatting.GREEN, "Vote yes"))
			.append(" ").append(ModCommands.button("No", name + " no " + vote.id(), true, ChatFormatting.RED, "Vote no"))
			.append(Component.literal(" " + tally(vote) + ", " + secondsLeft + " s left. " + rules()).withStyle(ChatFormatting.GRAY));
	}

	private List<ServerPlayer> voters(MinecraftServer server) {
		return server.getPlayerList().getPlayers().stream()
			.filter(player -> ModCommands.allows(player.createCommandSourceStack(), access)).toList();
	}

	private void tell(MinecraftServer server, Component message) {
		voters(server).forEach(player -> player.sendSystemMessage(message));
	}

	/** Shows running votes to voters who join. */
	static void join(ServerPlayer player) {
		for (Votes votes : ALL) {
			if (votes.current != null && ModCommands.allows(player.createCommandSourceStack(), votes.access)) {
				player.sendSystemMessage(votes.describe(player.level().getServer(), votes.current));
			}
		}
	}

	/** Whether these votes are enough, as a share of the votes given. */
	private boolean passes(int yes, int no) {
		return passes(yes, no, minVoters.get(), percentFor.get());
	}

	public static boolean passes(int yes, int no, int minVoters, int percentFor) {
		return yes + no >= minVoters && yes * 100 >= (yes + no) * percentFor;
	}

	static void tick(MinecraftServer server) {
		ALL.forEach(votes -> votes.decide(server));
	}

	private void decide(MinecraftServer server) {
		Vote vote = current;
		if (vote == null) {
			return;
		}
		List<ServerPlayer> voters = voters(server);
		// Someone who is online but may no longer use the command has no say. Those who left keep their vote.
		vote.ballots().keySet().removeIf(id -> server.getPlayerList().getPlayer(id) != null
			&& voters.stream().noneMatch(voter -> voter.getUUID().equals(id)));
		int open = (int) voters.stream().filter(voter -> !vote.ballots().containsKey(voter.getUUID())).count();
		int yes = vote.yes();
		int no = vote.no();
		if (server.getTickCount() >= vote.endTick()) {
			end(server, vote, passes(yes, no));
		} else if (yes + no >= minVoters.get() && passes(yes, no + open)) {
			end(server, vote, true); // Even if everyone else said no
		}
		// It never fails early: until time is up, anyone can change their mind or join.
	}

	private void end(MinecraftServer server, Vote vote, boolean passed) {
		current = null; // First, since the command may do anything
		String names = String.join(", ", vote.ballots().values().stream().map(ballot -> ballot.name() + " " + (ballot.yes() ? "yes" : "no")).toList());
		log(vote, "vote " + (passed ? "passed" : "failed") + " (" + names + "): ");

		MutableComponent message = ModCommands.title(title + " ")
			.append(Component.literal(passed ? "passed" : "failed").withStyle(passed ? ChatFormatting.GREEN : ChatFormatting.RED))
			.append(Component.literal(" (" + tally(vote) + "): ").withStyle(ChatFormatting.GRAY)).append(vote.shown());
		if (!passed) {
			if (vote.ballots().size() < minVoters.get()) {
				message.append(Component.literal("\nNot enough votes, it needs " + minVoters.get() + ".").withStyle(ChatFormatting.GRAY));
			}
			tell(server, message);
			return;
		}
		if (!vote.command()) {
			tell(server, message.append(Component.literal("\nSomebody can do it by hand now.").withStyle(ChatFormatting.GRAY)));
			return;
		}
		ServerPlayer owner = server.getPlayerList().getPlayer(vote.owner());
		if (owner == null || !ModCommands.allows(owner.createCommandSourceStack(), access)) {
			tell(server, message.append(Component.literal("\n" + vote.ownerName() + " isn't here to run it, so one of you has to. ").withStyle(ChatFormatting.YELLOW))
				.append(ModCommands.button("Fill in", vote.text(), false)));
			return;
		}
		tell(server, message.append(Component.literal("\nRunning it as " + vote.ownerName() + ".").withStyle(ChatFormatting.GRAY)));
		server.getCommands().performPrefixedCommand(owner.createCommandSourceStack(), vote.text());
	}

	static void clear() {
		ALL.forEach(votes -> votes.current = null);
	}
}
