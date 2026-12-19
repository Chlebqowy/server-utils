package io.github.chlebqowy.serverutils;

import java.util.Set;
import java.util.function.BooleanSupplier;
import net.minecraft.world.Container;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

/**
 * A chest-style menu over another player's items, so the viewer needs no mod. Locked slots are filler and can't be
 * taken or filled. Every click goes through {@code clicks}, so offline changes are saved at once or undone.
 */
final class ViewMenu extends AbstractContainerMenu {
	private final Container view;
	private final Set<Integer> locked;
	private final BooleanSupplier valid;
	private final Clicks clicks;
	private final Runnable onClose;

	/** Runs a click on the menu, with whatever has to happen before and after it. */
	interface Clicks {
		void run(ViewMenu menu, boolean throwsFromView, Runnable click);
	}

	ViewMenu(MenuType<?> type, int rows, int containerId, Inventory viewer, Container view, Set<Integer> locked,
			 BooleanSupplier valid, Clicks clicks, Runnable onClose) {
		super(type, containerId);
		this.view = view;
		this.locked = locked;
		this.valid = valid;
		this.clicks = clicks;
		this.onClose = onClose;
		for (int row = 0; row < rows; row++) {
			for (int column = 0; column < 9; column++) {
				int index = row * 9 + column;
				addSlot(new Slot(view, index, 8 + column * 18, 18 + row * 18) {
					@Override
					public boolean mayPlace(ItemStack stack) {
						return !locked.contains(index);
					}

					@Override
					public boolean mayPickup(Player player) {
						return !locked.contains(index);
					}
				});
			}
		}
		addStandardInventorySlots(viewer, 8, 18 + rows * 18 + 13);
	}

	@Override
	public ItemStack quickMoveStack(Player player, int slotIndex) {
		Slot slot = slots.get(slotIndex);
		if (!slot.hasItem() || !slot.mayPickup(player)) {
			return ItemStack.EMPTY;
		}
		ItemStack stack = slot.getItem();
		ItemStack clicked = stack.copy();
		int viewSize = view.getContainerSize();
		// Locked slots are at the end of the view; merging only looks at the open ones, never into a filler.
		int open = locked.isEmpty() ? viewSize : locked.stream().mapToInt(Integer::intValue).min().getAsInt();
		if (slotIndex < viewSize ? !moveItemStackTo(stack, viewSize, slots.size(), true) : !moveItemStackTo(stack, 0, open, false)) {
			return ItemStack.EMPTY;
		}
		if (stack.isEmpty()) {
			slot.setByPlayer(ItemStack.EMPTY);
		} else {
			slot.setChanged();
		}
		return clicked;
	}

	@Override
	public boolean canTakeItemForPickAll(ItemStack carried, Slot target) {
		return !(target.container == view && locked.contains(target.getContainerSlot()));
	}

	@Override
	public void clicked(int slotIndex, int buttonNum, ContainerInput input, Player player) {
		if (!stillValid(player)) {
			return;
		}
		boolean throwsFromView = input == ContainerInput.THROW && slotIndex >= 0 && slotIndex < view.getContainerSize();
		clicks.run(this, throwsFromView, () -> super.clicked(slotIndex, buttonNum, input, player));
	}

	@Override
	public boolean stillValid(Player player) {
		return valid.getAsBoolean();
	}

	@Override
	public void removed(Player player) {
		super.removed(player);
		onClose.run();
	}
}
