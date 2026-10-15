package dev.veldar.item;

import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * Змееуст: a vanilla bow in behaviour. The client compares the held stack with Items.BOW for the FOV pull and for
 * hiding the other hand while drawing; the client mixins count this bow as one through countsAsBow.
 */
public class MasterBowItem extends BowItem {
	public MasterBowItem(Properties properties) {
		super(properties);
	}

	// True where vanilla asks stack.is(Items.BOW) and the stack is a master bow
	public static boolean countsAsBow(ItemStack stack, Object item) {
		return item == Items.BOW && stack.getItem() instanceof MasterBowItem;
	}

	@Override
	public boolean canFitInsideContainerItems() {
		return false;
	}
}
