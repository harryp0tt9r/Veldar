package dev.veldar.crafting;

import net.minecraft.world.Container;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

abstract class StationMenu extends AbstractContainerMenu {
	private final int stationSize;

	StationMenu(MenuType<?> type, int window, int stationSize) {
		super(type, window);
		this.stationSize = stationSize;
	}

	final void addInputs(Container container, int y) {
		for (int index = 0; index < StationRecipe.INPUTS; index++) {
			addSlot(new Slot(container, index, 22 + 22 * index, y) {
				@Override
				public boolean mayPlace(ItemStack stack) {
					return StationRecipe.canUseIngredient(stack);
				}
			});
		}
	}

	final void addOutput(Container container, int index, int y) {
		addSlot(new Slot(container, index, 134, y) {
			@Override
			public boolean mayPlace(ItemStack stack) {
				return false;
			}
		});
	}

	final void addPlayerInventory(Inventory inventory) {
		addStandardInventorySlots(inventory, 8, 92);
	}

	boolean moveToStation(ItemStack stack) {
		return moveItemStackTo(stack, 0, StationRecipe.INPUTS, false);
	}

	@Override
	public final ItemStack quickMoveStack(Player player, int index) {
		if (index < 0 || index >= slots.size() || !stillValid(player)) return ItemStack.EMPTY;
		Slot slot = slots.get(index);
		if (!slot.hasItem() || !slot.mayPickup(player)) return ItemStack.EMPTY;

		ItemStack stack = slot.getItem();
		ItemStack original = stack.copy();
		boolean moved;
		if (index < stationSize) {
			moved = moveItemStackTo(stack, stationSize, slots.size(), true);
		} else if (moveToStation(stack)) {
			moved = true;
		} else {
			int hotbar = slots.size() - Inventory.getSelectionSize();
			moved = index < hotbar ? moveItemStackTo(stack, hotbar, slots.size(), false)
				: moveItemStackTo(stack, stationSize, hotbar, false);
		}
		if (!moved) return ItemStack.EMPTY;

		if (stack.isEmpty()) slot.setByPlayer(ItemStack.EMPTY);
		else slot.setChanged();
		slot.onTake(player, stack);
		return original;
	}
}
