package io.github.chlebqowy.serverutils;

import static net.minecraft.commands.Commands.argument;
import static net.minecraft.commands.Commands.literal;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.vehicle.boat.Boat;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.portal.TeleportTransition;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * {@code /boatmobile [boats]}: boats riding each other, for {@link #OWNER} alone. The owner sits in the top one and drives
 * the bottom one, which is fast, climbs full blocks and flies, or jumps after {@code /boatmobile land}.
 *
 * <p>Clients steer a boat with a player in it themselves, and don't let the player look far away from where it points. So the
 * owner sits on an invisible {@link Seat} riding in the top boat: their client only follows and leaves their view alone, and
 * the server drives by the keys it is sent. To clients they are normal oak boats. They are never saved, since they would come back as normal ones.
 */
public final class Boatmobile {
	public static final String OWNER = "Chlebqowy";
	public static final int DEFAULT_BOATS = 10;
	public static final int MAX_BOATS = 100;
	/** Blocks per tick: 30 blocks per second. */
	private static final double SPEED = 1.5;
	private static final double CLIMB_SPEED = 0.6;
	/** About 3 blocks high with a boat's gravity. */
	private static final double JUMP_SPEED = 0.5;
	/** How much of the way to the wanted speed is made up every tick. */
	private static final double ACCELERATION = 0.2;

	private static @Nullable StackedBoat bottom;
	/** Jump jumps instead of taking off. Kept for the next boatmobile, until a restart. */
	private static boolean landMode;

	private Boatmobile() {
	}

	static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
		dispatcher.register(literal("boatmobile").requires(source -> ModCommands.allows(source, Config.BOATMOBILE_COMMAND))
			.executes(c -> spawn(c.getSource(), DEFAULT_BOATS))
			.then(argument("boats", IntegerArgumentType.integer(1, MAX_BOATS))
				.executes(c -> spawn(c.getSource(), IntegerArgumentType.getInteger(c, "boats"))))
			.then(literal("land").executes(c -> setLandMode(c.getSource(), true)))
			.then(literal("fly").executes(c -> setLandMode(c.getSource(), false))));
	}

	public static boolean isOwner(@Nullable Entity entity) {
		return entity instanceof ServerPlayer player && player.getGameProfile().name().equals(OWNER);
	}

	private static int setLandMode(CommandSourceStack source, boolean land) {
		landMode = land;
		source.sendSuccess(Boatmobile::describeMode, false);
		return 1;
	}

	private static Component describeMode() {
		return Component.literal(landMode ? "Land mode: jump jumps. " : "Flying mode: jump flies up, sprint goes down. ")
			.withStyle(ChatFormatting.GRAY)
			.append(landMode ? ModCommands.button("fly", "boatmobile fly", true) : ModCommands.button("land", "boatmobile land", true));
	}

	private static int spawn(CommandSourceStack source, int boats) throws CommandSyntaxException {
		ServerPlayer player = source.getPlayerOrException();
		clear();
		ServerLevel level = player.level();
		Vec3 pos = player.position().add(Vec3.directionFromRotation(0, player.getYRot()).scale(2.5));
		List<StackedBoat> stack = new ArrayList<>();
		for (int i = 0; i < boats; i++) {
			StackedBoat boat = new StackedBoat(level, stack);
			boat.setYRot(player.getYRot());
			boat.setInitialPos(pos.x, pos.y, pos.z);
			if (i == 0 && !level.noCollision(boat)) {
				pos = player.position();
				boat.setInitialPos(pos.x, pos.y, pos.z);
			}
			if (i > 0) {
				StackedBoat below = stack.getLast();
				boat.startRiding(below, true, false);
				below.positionRider(boat);
			}
			stack.add(boat);
		}
		StackedBoat top = stack.getLast();
		Seat seat = new Seat(level);
		seat.setPos(top.position());
		seat.startRiding(top, true, false);
		if (!level.tryAddFreshEntityWithPassengers(stack.getFirst())) {
			throw ModCommands.error("The boatmobile couldn't be made here.");
		}
		bottom = stack.getFirst();
		source.sendSuccess(() -> Component.literal("Your boatmobile is ready. Right-click it to get in. ")
			.withStyle(ChatFormatting.GRAY).append(describeMode()), false);
		return 1;
	}

	/** Removes the boatmobile, if there is one. */
	static void clear() {
		if (bottom != null) {
			bottom.discard();
			bottom = null;
		}
	}

	static void leave(ServerPlayer player) {
		if (isOwner(player)) {
			clear();
		}
	}

	/** The game only takes entities it saves out of an unloaded chunk, so this one would stay in it unseen. */
	static void onChunkUnload(ServerLevel level, LevelChunk chunk) {
		if (bottom != null && bottom.level() == level && bottom.chunkPosition().equals(chunk.getPos())) {
			clear();
		}
	}

	/** An empty item display, which clients show as nothing. */
	public static final class Seat extends Display.ItemDisplay {
		private Seat(ServerLevel level) {
			super(EntityTypes.ITEM_DISPLAY, level);
		}

		@Override
		protected boolean canAddPassenger(Entity passenger) {
			return isOwner(passenger) && getPassengers().isEmpty();
		}

		/** Beside the boats, not in the top one. */
		@Override
		public Vec3 getDismountLocationForPassenger(LivingEntity passenger) {
			return getVehicle() instanceof StackedBoat boat ? boat.getDismountLocationForPassenger(passenger) : super.getDismountLocationForPassenger(passenger);
		}

		@Override
		public boolean shouldBeSaved() {
			return false;
		}
	}

	public static final class StackedBoat extends Boat {
		/** The whole boatmobile, bottom first. */
		private final List<StackedBoat> stack;
		private Vec3 velocity = Vec3.ZERO;
		/** From jumping until landing. Otherwise it drives: it falls and floats like any boat. */
		private boolean flying;

		private StackedBoat(ServerLevel level, List<StackedBoat> stack) {
			super(EntityTypes.OAK_BOAT, level, () -> Items.OAK_BOAT);
			this.stack = stack;
		}

		private boolean isBottom() {
			return stack.getFirst() == this;
		}

		private @Nullable Seat seat() {
			return stack.getLast().getFirstPassenger() instanceof Seat seat ? seat : null;
		}

		private @Nullable ServerPlayer driver() {
			Seat seat = seat();
			return seat != null && seat.getFirstPassenger() instanceof ServerPlayer player ? player : null;
		}

		@Override
		public void tick() {
			if (isBottom()) {
				ServerPlayer driver = driver();
				if (driver != null) {
					steer(driver);
				} else {
					velocity = Vec3.ZERO;
					flying = false;
				}
			}
			super.tick();
			// Boats are only sent every third tick otherwise.
			needsSync = true;
		}

		private void steer(ServerPlayer driver) {
			Input input = driver.getLastClientInput();
			if (!input.equals(Input.EMPTY)) {
				driver.resetLastActionTime(); // Clients only send keys when they change
			}
			stack.forEach(boat -> boat.setYRot(driver.getYRot()));
			flying = !landMode && (flying || input.jump());
			double climb = !flying || input.jump() == input.sprint() ? 0 : input.jump() ? CLIMB_SPEED : -CLIMB_SPEED;
			velocity = velocity.lerp(driver.getLastClientMoveIntent().scale(SPEED).add(0, climb, 0), ACCELERATION);
		}

		@Override
		public void move(MoverType type, Vec3 movement) {
			if (!isBottom()) {
				return; // Carried by the boat below
			}
			ServerPlayer driver = driver();
			if (type != MoverType.SELF || driver == null) {
				super.move(type, movement);
				return;
			}
			boolean jumping = landMode && driver.getLastClientInput().jump() && (onGround() || isInWater());
			Vec3 driven = new Vec3(velocity.x, jumping ? JUMP_SPEED : flying ? velocity.y : movement.y, velocity.z);
			setDeltaMovement(driven);
			super.move(type, driven);
			if (flying && verticalCollisionBelow) {
				flying = false;
				velocity = velocity.multiply(1, 0, 1);
			}
		}

		@Override
		public float maxUpStep() {
			return 1.01F; // A full block, with room for rounding
		}

		@Override
		protected boolean canAddPassenger(Entity passenger) {
			return false;
		}

		/** The boats overlap, so the owner may click any of them to get into the top one. No leads either. */
		@Override
		public InteractionResult interact(Player player, InteractionHand hand, Vec3 location) {
			Seat seat = seat();
			return !player.isSecondaryUseActive() && seat != null && player.startRiding(seat) ? InteractionResult.SUCCESS : InteractionResult.PASS;
		}

		/** Water would throw out the driver and the other boats. */
		@Override
		public void ejectPassengers() {
		}

		/** Only the owner can break it, with one hit. It drops nothing. */
		@Override
		public boolean hurtServer(ServerLevel level, DamageSource source, float damage) {
			if (!isOwner(source.getEntity())) {
				return false;
			}
			discard();
			return true;
		}

		@Override
		public void remove(RemovalReason reason) {
			List<Entity> passengers = getPassengers();
			super.remove(reason);
			for (Entity passenger : passengers) {
				if (!(passenger instanceof Player) && !passenger.isRemoved()) {
					passenger.discard();
				}
			}
			for (StackedBoat boat : stack) {
				if (!boat.isRemoved()) {
					boat.discard();
				}
			}
		}

		@Override
		public boolean shouldBeSaved() {
			return false;
		}

		/** Asked when saving a player, to save the vehicle with them. */
		@Override
		public boolean hasExactlyOnePlayerPassenger() {
			return false;
		}

		/** Another dimension would get copies, which are normal boats. */
		@Override
		public boolean canUsePortal(boolean ignorePassenger) {
			return false;
		}

		@Override
		public @Nullable Entity teleport(TeleportTransition transition) {
			return transition.newLevel() == level() ? super.teleport(transition) : null;
		}
	}
}
