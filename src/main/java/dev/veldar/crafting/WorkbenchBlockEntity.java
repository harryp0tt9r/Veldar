package dev.veldar.crafting;

import net.fabricmc.fabric.api.menu.v1.ExtendedMenuProvider;

import net.minecraft.core.BlockPos;
import net.minecraft.core.NonNullList;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.ContainerHelper;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BaseContainerBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;

final class WorkbenchBlockEntity extends BaseContainerBlockEntity implements ExtendedMenuProvider<BlockPos> {
	static final int GRID_SIZE = 9;
	static final int MAGIC_OUTPUT = GRID_SIZE + StationRecipe.INPUTS;
	static final int SIZE = MAGIC_OUTPUT + 1;

	private NonNullList<ItemStack> items = NonNullList.withSize(SIZE, ItemStack.EMPTY);
	private int inventoryRevision;

	WorkbenchBlockEntity(BlockPos pos, BlockState state) {
		super(CraftingStations.WORKBENCH_ENTITY, pos, state);
	}

	@Override
	public BlockPos getScreenOpeningData(ServerPlayer player) {
		return getBlockPos();
	}

	@Override
	protected Component getDefaultName() {
		return getBlockState().getBlock().getName();
	}

	@Override
	protected WorkbenchMenu createMenu(int window, Inventory inventory) {
		return new WorkbenchMenu(window, inventory, this);
	}

	@Override
	public int getContainerSize() {
		return SIZE;
	}

	@Override
	protected NonNullList<ItemStack> getItems() {
		return items;
	}

	@Override
	protected void setItems(NonNullList<ItemStack> items) {
		this.items = items;
	}

	@Override
	public boolean canPlaceItem(int slot, ItemStack stack) {
		if (slot >= MAGIC_OUTPUT) return false;
		return slot < GRID_SIZE ? StationRecipe.isOrdinary(stack) : StationRecipe.canUseIngredient(stack);
	}

	@Override
	public void clearContent() {
		super.clearContent();
		setChanged();
	}

	@Override
	public void setChanged() {
		inventoryRevision++;
		super.setChanged();
	}

	int inventoryRevision() {
		return inventoryRevision;
	}

	@Override
	protected void loadAdditional(ValueInput input) {
		super.loadAdditional(input);
		items = NonNullList.withSize(SIZE, ItemStack.EMPTY);
		ContainerHelper.loadAllItems(input, items);
		inventoryRevision++;
	}

	@Override
	protected void saveAdditional(ValueOutput output) {
		super.saveAdditional(output);
		ContainerHelper.saveAllItems(output, items);
	}
}
