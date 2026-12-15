package dev.veldar.crafting;

import net.minecraft.core.BlockPos;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ContainerData;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.inventory.SimpleContainerData;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

import dev.veldar.item.VeldarBlocks;

public final class FoundryMenu extends StationMenu {
	static final int DATA_SIZE = 2;
	static final int DATA_SCALE = 1000;

	private final Container items;
	private final ContainerData data;
	private final ContainerLevelAccess access;

	FoundryMenu(int window, Inventory inventory, BlockPos pos) {
		this(window, inventory, new SimpleContainer(FoundryBlockEntity.SIZE), new SimpleContainerData(DATA_SIZE),
			ContainerLevelAccess.create(inventory.player.level(), pos));
	}

	FoundryMenu(int window, Inventory inventory, FoundryBlockEntity foundry, ContainerData data) {
		this(window, inventory, foundry, data, ContainerLevelAccess.NULL);
	}

	private FoundryMenu(int window, Inventory inventory, Container items, ContainerData data, ContainerLevelAccess access) {
		super(CraftingStations.FOUNDRY_MENU, window, FoundryBlockEntity.SIZE);
		this.items = items;
		this.data = data;
		this.access = access;

		addInputs(items, 30);
		addSlot(new Slot(items, FoundryBlockEntity.FUEL, 44, 58) {
			@Override
			public boolean mayPlace(ItemStack stack) {
				return FoundryBlockEntity.isFuel(stack);
			}
		});
		addOutput(items, FoundryBlockEntity.OUTPUT, 36);
		addPlayerInventory(inventory);
		addDataSlots(data);
	}

	@Override
	boolean moveToStation(ItemStack stack) {
		if (FoundryBlockEntity.isFuel(stack)) {
			return moveItemStackTo(stack, FoundryBlockEntity.FUEL, FoundryBlockEntity.FUEL + 1, false);
		}
		return super.moveToStation(stack);
	}

	@Override
	public boolean stillValid(Player player) {
		return items.stillValid(player) && stillValid(access, player, VeldarBlocks.SMALL_FOUNDRY);
	}

	public float heatFraction() {
		return data.get(0) / (float) DATA_SCALE;
	}

	public float progressFraction() {
		return data.get(1) / (float) DATA_SCALE;
	}
}
