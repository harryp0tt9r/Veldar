package dev.veldar.crafting;

import net.fabricmc.fabric.api.menu.v1.ExtendedMenuProvider;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.NonNullList;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.ContainerHelper;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BaseContainerBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;

public final class WorkbenchBlockEntity extends BaseContainerBlockEntity implements ExtendedMenuProvider<BlockPos> {
	static final int GRID_SIZE = 9;
	// Existing worlds stored the previous magic inputs in 9..11 and the paid output in 12.
	static final int LEGACY_INPUTS = GRID_SIZE;
	static final int LEGACY_OUTPUT = LEGACY_INPUTS + StationRecipe.INPUTS;
	static final int SOCKETS = LEGACY_OUTPUT + 1;
	static final int SIZE = SOCKETS + WorkbenchSockets.COUNT;

	private NonNullList<ItemStack> items = NonNullList.withSize(SIZE, ItemStack.EMPTY);
	private int inventoryRevision;
	private final int[] socketColors = new int[WorkbenchSockets.COUNT];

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
		migrateLegacyShards();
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
		if (slot < GRID_SIZE) return StationRecipe.isOrdinary(stack);
		return slot >= SOCKETS && WorkbenchSockets.mayPlace(this, slot, stack);
	}

	private void migrateLegacyShards() {
		for (int oldSlot = LEGACY_INPUTS; oldSlot < LEGACY_OUTPUT; oldSlot++) {
			ItemStack stack = getItem(oldSlot);
			if (!stack.is(WorkbenchSockets.WORLD_SHARDS)) continue;
			for (int socket = SOCKETS; socket < SIZE; socket++) {
				ItemStack stored = getItem(socket);
				if (!WorkbenchSockets.mayPlace(this, socket, stack)
						|| !StationRecipe.canAdd(stored, stack, getMaxStackSize())) continue;
				setItem(socket, stack.copyWithCount(stored.getCount() + stack.getCount()));
				setItem(oldSlot, ItemStack.EMPTY);
				break;
			}
		}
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
		if (level instanceof ServerLevel server && refreshSocketColors()) {
			server.getChunkSource().blockChanged(worldPosition);
		}
	}

	int inventoryRevision() {
		return inventoryRevision;
	}

	@Override
	protected void loadAdditional(ValueInput input) {
		super.loadAdditional(input);
		items = NonNullList.withSize(SIZE, ItemStack.EMPTY);
		ContainerHelper.loadAllItems(input, items);
		int[] renderColors = input.getIntArray("socket_colors").orElse(null);
		if (renderColors != null && renderColors.length == socketColors.length) {
			System.arraycopy(renderColors, 0, socketColors, 0, socketColors.length);
		} else {
			refreshSocketColors();
		}
		inventoryRevision++;
	}

	public int socketColor(int index) {
		return socketColors[index];
	}

	private boolean refreshSocketColors() {
		boolean changed = false;
		for (int index = 0; index < socketColors.length; index++) {
			int color = StationCrystalColors.of(items.get(SOCKETS + index));
			changed |= socketColors[index] != color;
			socketColors[index] = color;
		}
		return changed;
	}

	@Override
	public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
		CompoundTag tag = new CompoundTag();
		tag.putIntArray("socket_colors", socketColors.clone());
		return tag;
	}

	@Override
	public ClientboundBlockEntityDataPacket getUpdatePacket() {
		return ClientboundBlockEntityDataPacket.create(this);
	}

	@Override
	protected void saveAdditional(ValueOutput output) {
		super.saveAdditional(output);
		ContainerHelper.saveAllItems(output, items);
	}
}
