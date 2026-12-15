package dev.veldar.item;

import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

final class CutCrystalItem extends Item {
	CutCrystalItem(Properties properties) {
		super(properties);
	}

	@Override
	public boolean isFoil(ItemStack stack) {
		return stack.has(VeldarComponents.CRYSTAL_CHARGED) || super.isFoil(stack);
	}
}
