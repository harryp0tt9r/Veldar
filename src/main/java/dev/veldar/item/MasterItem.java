package dev.veldar.item;

import net.minecraft.world.item.Item;

/**
 * A master tool, weapon or armor piece of the masters' metal. May lie in a shulker box (0.2.14); a bundle refuses it
 * (BundleContentsMixin), as does a master id on a vanilla item.
 */
public class MasterItem extends Item {
	public MasterItem(Properties properties) {
		super(properties);
	}
}
