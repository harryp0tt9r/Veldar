package dev.veldar.item;

import org.jspecify.annotations.Nullable;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemUseAnimation;
import net.minecraft.world.level.Level;
import dev.veldar.access.Reconciler;
import dev.veldar.channel.HearthPath;
import dev.veldar.channel.PersonalAnchor;
import dev.veldar.hearth.HearthService;

/**
 * Путеводная Звезда, «звезда в оправе»: a star shard in a setting, raised over the head while the use key is held. The
 * pointer is the vanilla lodestone tracker read by the item model (minecraft:compass, target lodestone). Holding the use key
 * with the star in the main hand starts the channel of «К огню» (0.2.13) through the same gate as X (HearthPath), and
 * letting the key go cancels it; the offhand only raises the star, which then starts nothing.
 */
public class LodestarItem extends Item {
	// Held as long as the key is down, as a bow is
	public static final int USE_DURATION = 72000;

	public LodestarItem(Properties properties) {
		super(properties);
	}

	@Override
	public void inventoryTick(ItemStack stack, ServerLevel level, Entity holder, @Nullable EquipmentSlot slot) {
		if (holder instanceof ServerPlayer player) {
			Reconciler.refreshOpal(stack, player);
			HearthService.aim(stack, level.getServer());
			PersonalAnchor.refresh(player, stack);
		}
	}

	@Override
	public InteractionResult use(Level level, Player player, InteractionHand hand) {
		// The raise comes first: the channel of a held key lasts while the player is using the item
		player.startUsingItem(hand);
		if (hand == InteractionHand.MAIN_HAND && player instanceof ServerPlayer serverPlayer) HearthPath.startHeld(serverPlayer);
		return InteractionResult.CONSUME;
	}

	// The key let go: a channel it started is cancelled (the player keeps the right to start again)
	@Override
	public boolean releaseUsing(ItemStack stack, Level level, LivingEntity entity, int remainingTime) {
		if (entity instanceof ServerPlayer serverPlayer) HearthPath.released(serverPlayer);
		return false;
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
}
