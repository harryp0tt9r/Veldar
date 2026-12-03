package dev.veldar.item;

import net.minecraft.world.item.Item;

/**
 * A master tool, weapon or armor piece of the masters' metal. Never inside a shulker box or bundle: the only callers of
 * canFitInsideContainerItems are ShulkerBoxSlot.mayPlace and BundleContents.canItemBeInBundle.
 */
public class MasterItem extends Item {
	public MasterItem(Properties properties) {
		super(properties);
	}

	@Override
	public boolean canFitInsideContainerItems() {
		return false;
	}
}
