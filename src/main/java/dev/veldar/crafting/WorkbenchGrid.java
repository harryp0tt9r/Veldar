package dev.veldar.crafting;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.world.Container;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.player.StackedItemContents;
import net.minecraft.world.inventory.CraftingContainer;
import net.minecraft.world.item.ItemStack;

/** The crafting view of the first nine persistent slots. The ordinary result lives only in the open menu. */
record WorkbenchGrid(Container items) implements CraftingContainer {
	static final int WIDTH = 3;
	static final int HEIGHT = 3;

	@Override
	public int getWidth() {
		return WIDTH;
	}

	@Override
	public int getHeight() {
		return HEIGHT;
	}

	@Override
	public int getContainerSize() {
		return WorkbenchBlockEntity.GRID_SIZE;
	}

	@Override
	public List<ItemStack> getItems() {
		List<ItemStack> stacks = new ArrayList<>(getContainerSize());
		for (int index = 0; index < getContainerSize(); index++) stacks.add(getItem(index));
		return stacks;
	}

	@Override
	public boolean isEmpty() {
		for (int index = 0; index < getContainerSize(); index++) {
			if (!getItem(index).isEmpty()) return false;
		}
		return true;
	}

	@Override
	public ItemStack getItem(int slot) {
		return items.getItem(slot);
	}

	@Override
	public ItemStack removeItem(int slot, int count) {
		return items.removeItem(slot, count);
	}

	@Override
	public ItemStack removeItemNoUpdate(int slot) {
		return items.removeItemNoUpdate(slot);
	}

	@Override
	public void setItem(int slot, ItemStack stack) {
		items.setItem(slot, stack);
	}

	@Override
	public void setChanged() {
		items.setChanged();
	}

	@Override
	public boolean stillValid(Player player) {
		return items.stillValid(player);
	}

	@Override
	public void clearContent() {
		for (int index = 0; index < getContainerSize(); index++) items.removeItemNoUpdate(index);
		items.setChanged();
	}

	@Override
	public void fillStackedContents(StackedItemContents contents) {
		for (int index = 0; index < getContainerSize(); index++) {
			ItemStack stack = getItem(index);
			if (StationRecipe.isOrdinary(stack)) contents.accountStack(stack);
		}
	}
}
