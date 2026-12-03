package dev.veldar.item;

import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemUseAnimation;
import net.minecraft.world.level.Level;

/**
 * Путеводная Звезда, «звезда в оправе»: a star shard in a setting, raised over the head while the use key is held. The
 * pointer is the vanilla lodestone tracker read by the item model (minecraft:compass, target lodestone). Holding does
 * nothing in 0.1.7; the transfer to the Hearth becomes a hold-to-channel power later.
 */
public class LodestarItem extends Item {
	// Held as long as the key is down, as a bow is
	public static final int USE_DURATION = 72000;

	public LodestarItem(Properties properties) {
		super(properties);
	}

	@Override
	public InteractionResult use(Level level, Player player, InteractionHand hand) {
		player.startUsingItem(hand);
		return InteractionResult.CONSUME;
	}

	// The trident pose: the arm with the star raised over the head
	@Override
	public ItemUseAnimation getUseAnimation(ItemStack stack) {
		return ItemUseAnimation.TRIDENT;
	}

	@Override
	public int getUseDuration(ItemStack stack, LivingEntity entity) {
		return USE_DURATION;
	}

	@Override
	public boolean canFitInsideContainerItems() {
		return false;
	}
}
