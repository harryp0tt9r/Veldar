package dev.veldar.crucible;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;

public final class PedestalBlock extends BaseEntityBlock {
	public PedestalBlock(Properties properties) {
		super(properties);
	}

	@Override
	public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
		return new PedestalBlockEntity(pos, state);
	}

	@Override
	protected net.minecraft.world.level.block.RenderShape getRenderShape(BlockState state) {
		return net.minecraft.world.level.block.RenderShape.MODEL;
	}

	@Override
	protected InteractionResult useItemOn(ItemStack held, BlockState state, Level level, BlockPos pos, Player player,
			InteractionHand hand, BlockHitResult hit) {
		if (!(level.getBlockEntity(pos) instanceof PedestalBlockEntity pedestal)) return InteractionResult.PASS;
		if (!(level instanceof ServerLevel)) return InteractionResult.SUCCESS;
		if (dev.veldar.rite.crucible.CrucibleRiteService.isClaimed(pedestal)) {
			player.sendSystemMessage(Component.translatable("veldar.crucible.claim"));
			return InteractionResult.FAIL;
		}
		if (!pedestal.getItem().isEmpty() && (held.isEmpty() || !ItemStack.isSameItemSameComponents(pedestal.getItem(), held)
			|| pedestal.getItem().getCount() == pedestal.getItem().getMaxStackSize())) {
			if (!player.getInventory().add(pedestal.getItem().copy())) return InteractionResult.FAIL;
			pedestal.takeItem();
			return InteractionResult.SUCCESS;
		}
		return pedestal.placeItem(held) ? InteractionResult.SUCCESS : InteractionResult.FAIL;
	}

	@Override
	protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
		return useItemOn(ItemStack.EMPTY, state, level, pos, player, InteractionHand.MAIN_HAND, hit);
	}
}
