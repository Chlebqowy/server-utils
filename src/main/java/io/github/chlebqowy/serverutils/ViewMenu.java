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
 * taken or filled. Runs {@code afterClick} after every click, so offline changes are saved at once.
 */
final class ViewMenu extends AbstractContainerMenu {
	private final Container view;
	private final Set<Integer> locked;
	private final BooleanSupplier valid;
	private final Runnable afterClick;
	private final Runnable onClose;

	ViewMenu(MenuType<?> type, int rows, int containerId, Inventory viewer, Container view, Set<Integer> locked,
			 BooleanSupplier valid, Runnable afterClick, Runnable onClose) {
		super(type, containerId);
		this.view = view;
		this.locked = locked;
		this.valid = valid;
		this.afterClick = afterClick;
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
		super.clicked(slotIndex, buttonNum, input, player);
		afterClick.run();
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
