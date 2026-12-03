package dev.veldar.item;

import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;

import dev.veldar.access.StrangerGuard;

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

	// A draw begun while the bow answered shoots nothing once it no longer does (owner changed or reissued mid-draw, A45)
	@Override
	public boolean releaseUsing(ItemStack stack, Level level, LivingEntity entity, int remainingTime) {
		if (entity instanceof Player player && StrangerGuard.refuseHeld(player, stack) != InteractionResult.PASS) return false;
		return super.releaseUsing(stack, level, entity, remainingTime);
	}

	@Override
	public boolean canFitInsideContainerItems() {
		return false;
	}
}
