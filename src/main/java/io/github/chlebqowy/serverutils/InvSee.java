package io.github.chlebqowy.serverutils;

import static net.minecraft.commands.Commands.argument;
import static net.minecraft.commands.Commands.literal;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.serialization.DynamicOps;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.arguments.GameProfileArgument;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.NameAndId;
import net.minecraft.util.Util;
import net.minecraft.world.Container;
import net.minecraft.world.ItemStackWithSlot;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.EntityEquipment;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.storage.LevelResource;

/**
 * {@code /invsee} and {@code /endersee}: another player's inventory or ender chest as a chest menu, live and editable.
 * Offline players work too: only their inventory, equipment and ender chest are read from and written back to their
 * saved player file, after every click, so nothing else about them changes. When they join, open views close.
 */
public final class InvSee {
	/**
	 * The inventory view, 5 rows: main inventory, hotbar, then helmet, chestplate, leggings, boots, offhand and filler.
	 */
	private static final int INVENTORY_ROWS = 5;
	private static final Set<Integer> INVENTORY_LOCKED = Set.of(41, 42, 43, 44);
	private static final EquipmentSlot[] EQUIPMENT_ROW = {
		EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET, EquipmentSlot.OFFHAND
	};
	/** Offline players being viewed, shared by every admin viewing them so their edits don't overwrite each other. */
	private static final Map<UUID, OfflineData> OFFLINE = new HashMap<>();

	private InvSee() {
	}

	static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
		dispatcher.register(literal("invsee").requires(source -> ModCommands.allows(source, Config.INVSEE_COMMAND))
			.then(argument("player", GameProfileArgument.gameProfile()).executes(c -> open(c, false))));
		dispatcher.register(literal("endersee").requires(source -> ModCommands.allows(source, Config.ENDERSEE_COMMAND))
			.then(argument("player", GameProfileArgument.gameProfile()).executes(c -> open(c, true))));
	}

	private static int open(CommandContext<CommandSourceStack> c, boolean ender) throws CommandSyntaxException {
		ServerPlayer viewer = c.getSource().getPlayerOrException();
		Collection<NameAndId> targets = GameProfileArgument.getGameProfiles(c, "player");
		if (targets.size() != 1) {
			throw ModCommands.error("Choose one player.");
		}
		NameAndId target = targets.iterator().next();
		if (target.id().equals(viewer.getUUID())) {
			throw ModCommands.error(ender ? "Open your ender chest instead." : "That's your own inventory.");
		}
		MinecraftServer server = c.getSource().getServer();
		ServerPlayer online = server.getPlayerList().getPlayer(target.id());
		String what = ender ? "ender chest" : "inventory";
		Component title = Component.literal(target.name() + "'s " + what + (online == null ? " (offline)" : ""));
		boolean[] changed = {false};

		Container view;
		java.util.function.BooleanSupplier valid;
		Runnable afterClick;
		Runnable onClose;
		if (online != null) {
			view = ender ? online.getEnderChestInventory() : new InventoryView(new Online(online));
			valid = () -> !online.hasDisconnected() && ModCommands.allows(viewer.createCommandSourceStack(), ender ? Config.ENDERSEE_COMMAND : Config.INVSEE_COMMAND);
			afterClick = () -> changed[0] = true;
			onClose = () -> { };
		} else {
			OfflineData data = OfflineData.open(server, target);
			view = ender ? data.ender : new InventoryView(data);
			valid = () -> server.getPlayerList().getPlayer(target.id()) == null && !data.closed
				&& ModCommands.allows(viewer.createCommandSourceStack(), ender ? Config.ENDERSEE_COMMAND : Config.INVSEE_COMMAND);
			afterClick = () -> {
				changed[0] = true;
				// Only while they stay offline: once they join, the game has their file and it is theirs.
				if (server.getPlayerList().getPlayer(target.id()) == null) {
					data.save();
				}
			};
			onClose = data::release;
		}
		Runnable logOnClose = onClose;
		viewer.openMenu(new SimpleMenuProvider((id, inventory, player) -> new ViewMenu(
			ender ? MenuType.GENERIC_9x3 : MenuType.GENERIC_9x5, ender ? 3 : INVENTORY_ROWS, id, inventory, view,
			ender ? Set.of() : INVENTORY_LOCKED, valid, afterClick, () -> {
				logOnClose.run();
				if (changed[0]) {
					AdminLog.log(viewer.getGameProfile().name(), "used the " + what + " of " + target.name() + (online == null ? " (offline)" : ""));
				}
			}), title));
		AdminLog.log(c.getSource(), "opened the " + what + " of " + target.name() + (online == null ? " (offline)" : ""));
		return 1;
	}

	/** Where the inventory view reads and writes: a live player, or saved data. */
	private interface Items36 {
		ItemStack main(int slot);

		void setMain(int slot, ItemStack stack);

		ItemStack equipment(EquipmentSlot slot);

		void setEquipment(EquipmentSlot slot, ItemStack stack);

		void changed();
	}

	private record Online(ServerPlayer player) implements Items36 {
		@Override
		public ItemStack main(int slot) {
			return player.getInventory().getItem(slot);
		}

		@Override
		public void setMain(int slot, ItemStack stack) {
			player.getInventory().setItem(slot, stack);
		}

		@Override
		public ItemStack equipment(EquipmentSlot slot) {
			return player.getItemBySlot(slot);
		}

		@Override
		public void setEquipment(EquipmentSlot slot, ItemStack stack) {
			player.setItemSlot(slot, stack);
		}

		@Override
		public void changed() {
			player.getInventory().setChanged();
		}
	}

	/** The player inventory laid out as 5 chest rows. */
	private static final class InventoryView implements Container {
		private static final ItemStack FILLER = filler();
		private final Items36 items;

		InventoryView(Items36 items) {
			this.items = items;
		}

		private static ItemStack filler() {
			ItemStack stack = new ItemStack(Items.STAINED_GLASS_PANE.gray());
			stack.set(DataComponents.CUSTOM_NAME, Component.literal(" "));
			return stack;
		}

		@Override
		public int getContainerSize() {
			return INVENTORY_ROWS * 9;
		}

		@Override
		public boolean isEmpty() {
			return false;
		}

		@Override
		public ItemStack getItem(int slot) {
			if (slot < 27) {
				return items.main(slot + 9);
			}
			if (slot < 36) {
				return items.main(slot - 27);
			}
			if (slot < 36 + EQUIPMENT_ROW.length) {
				return items.equipment(EQUIPMENT_ROW[slot - 36]);
			}
			return FILLER.copy();
		}

		@Override
		public void setItem(int slot, ItemStack stack) {
			if (slot < 27) {
				items.setMain(slot + 9, stack);
			} else if (slot < 36) {
				items.setMain(slot - 27, stack);
			} else if (slot < 36 + EQUIPMENT_ROW.length) {
				items.setEquipment(EQUIPMENT_ROW[slot - 36], stack);
			}
		}

		@Override
		public ItemStack removeItem(int slot, int count) {
			if (INVENTORY_LOCKED.contains(slot)) {
				return ItemStack.EMPTY;
			}
			ItemStack stack = getItem(slot);
			ItemStack taken = stack.isEmpty() || count <= 0 ? ItemStack.EMPTY : stack.split(count);
			if (stack.isEmpty()) {
				setItem(slot, ItemStack.EMPTY);
			}
			setChanged();
			return taken;
		}

		@Override
		public ItemStack removeItemNoUpdate(int slot) {
			if (INVENTORY_LOCKED.contains(slot)) {
				return ItemStack.EMPTY;
			}
			ItemStack stack = getItem(slot);
			setItem(slot, ItemStack.EMPTY);
			return stack;
		}

		@Override
		public void setChanged() {
			items.changed();
		}

		@Override
		public boolean stillValid(Player player) {
			return true;
		}

		@Override
		public void clearContent() {
		}
	}

	/** The items of an offline player, from their player file. Everything else in the file is kept as it was. */
	private static final class OfflineData implements Items36 {
		private final MinecraftServer server;
		private final NameAndId player;
		private final CompoundTag tag;
		private final SimpleContainer main = new SimpleContainer(36);
		private final EntityEquipment equipment;
		private final SimpleContainer ender = new SimpleContainer(27);
		private int users;
		private boolean closed;

		private OfflineData(MinecraftServer server, NameAndId player, CompoundTag tag) {
			this.server = server;
			this.player = player;
			this.tag = tag;
			DynamicOps<Tag> ops = server.registryAccess().createSerializationContext(NbtOps.INSTANCE);
			readSlots(ops, tag.getListOrEmpty("Inventory"), main);
			readSlots(ops, tag.getListOrEmpty("EnderItems"), ender);
			Tag saved = tag.get("equipment");
			equipment = saved == null ? new EntityEquipment()
				: EntityEquipment.CODEC.parse(ops, saved).resultOrPartial(ServerUtils.LOGGER::warn).orElseGet(EntityEquipment::new);
		}

		static OfflineData open(MinecraftServer server, NameAndId player) throws CommandSyntaxException {
			OfflineData data = OFFLINE.get(player.id());
			if (data == null) {
				CompoundTag tag = server.playerDataStorage.load(player)
					.orElseThrow(() -> ModCommands.error(player.name() + " has never played here, or their player file can't be read."));
				data = new OfflineData(server, player, tag);
				OFFLINE.put(player.id(), data);
			}
			data.users++;
			return data;
		}

		void release() {
			if (--users <= 0) {
				closed = true;
				OFFLINE.remove(player.id());
			}
		}

		private static void readSlots(DynamicOps<Tag> ops, ListTag list, SimpleContainer into) {
			for (Tag element : list) {
				ItemStackWithSlot.CODEC.parse(ops, element).resultOrPartial(ServerUtils.LOGGER::warn)
					.filter(item -> item.isValidInContainer(into.getContainerSize()))
					.ifPresent(item -> into.setItem(item.slot(), item.stack()));
			}
		}

		private static ListTag writeSlots(DynamicOps<Tag> ops, SimpleContainer from) {
			ListTag list = new ListTag();
			for (int slot = 0; slot < from.getContainerSize(); slot++) {
				if (!from.getItem(slot).isEmpty()) {
					list.add(ItemStackWithSlot.CODEC.encodeStart(ops, new ItemStackWithSlot(slot, from.getItem(slot))).getOrThrow());
				}
			}
			return list;
		}

		/** Writes the items into the player file the way the game does: a temporary file, then a safe replace. */
		void save() {
			DynamicOps<Tag> ops = server.registryAccess().createSerializationContext(NbtOps.INSTANCE);
			tag.put("Inventory", writeSlots(ops, main));
			tag.put("EnderItems", writeSlots(ops, ender));
			if (equipment.isEmpty()) {
				tag.remove("equipment");
			} else {
				tag.put("equipment", EntityEquipment.CODEC.encodeStart(ops, equipment).getOrThrow());
			}
			// The data was brought up to the current version when it was read.
			NbtUtils.addCurrentDataVersion(tag);
			try {
				Path directory = server.getWorldPath(LevelResource.PLAYER_DATA_DIR);
				Path temporary = Files.createTempFile(directory, player.id() + "-", ".dat");
				NbtIo.writeCompressed(tag, temporary);
				Util.safeReplaceFile(directory.resolve(player.id() + ".dat"), temporary, directory.resolve(player.id() + ".dat_old"));
			} catch (IOException e) {
				ServerUtils.LOGGER.error("Could not save the items of {}: {}", player.name(), e.getMessage());
			}
		}

		@Override
		public ItemStack main(int slot) {
			return main.getItem(slot);
		}

		@Override
		public void setMain(int slot, ItemStack stack) {
			main.setItem(slot, stack);
		}

		@Override
		public ItemStack equipment(EquipmentSlot slot) {
			return equipment.get(slot);
		}

		@Override
		public void setEquipment(EquipmentSlot slot, ItemStack stack) {
			equipment.set(slot, stack);
		}

		@Override
		public void changed() {
		}
	}
}
