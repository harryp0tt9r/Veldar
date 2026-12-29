package dev.veldar.accessory;

import net.minecraft.world.inventory.InventoryMenu;

/** The accessory extension of the ordinary player inventory menu. */
public interface AccessoryInventory {
	static AccessoryInventory of(InventoryMenu menu) {
		return (AccessoryInventory) menu;
	}

	void veldar$setAccessoriesExpanded(boolean expanded);

	boolean veldar$accessoriesActive();

	int veldar$accumulationCharge();
}
