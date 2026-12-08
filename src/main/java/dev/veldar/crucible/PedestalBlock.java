package dev.veldar.crucible;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

import dev.veldar.rite.crucible.CrucibleRiteService;
import dev.veldar.rite.crucible.SmallCrucibleRites;

public final class PedestalBlock extends BaseEntityBlock {
	public PedestalBlock(Properties properties) {
		super(properties.lightLevel(state -> CrucibleLighting.isLit(state) ? 5 : 0));
		registerDefaultState(defaultBlockState().setValue(CrucibleLighting.RITUAL_LIT, false));
	}

	@Override
	protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
		builder.add(CrucibleLighting.RITUAL_LIT);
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
	protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
		return CrucibleShapes.PEDESTAL;
	}

	@Override
	protected InteractionResult useItemOn(ItemStack held, BlockState state, Level level, BlockPos pos, Player player,
			InteractionHand hand, BlockHitResult hit) {
		if (!(level.getBlockEntity(pos) instanceof PedestalBlockEntity pedestal)) return InteractionResult.PASS;
		if (!(level instanceof ServerLevel serverLevel)) return InteractionResult.SUCCESS;
		if (CrucibleRiteService.isClaimed(pedestal)) {
			if (CrucibleRiteService.isClaimedBySmallRite(pedestal)) {
				return held.isEmpty() ? InteractionResult.FAIL : InteractionResult.CONSUME;
			}
			player.sendSystemMessage(Component.translatable("veldar.crucible.claim"));
			return InteractionResult.FAIL;
		}
		boolean single = SmallCrucibleRites.usesSinglePlacement(serverLevel, pos);
		if (!pedestal.getItem().isEmpty()) {
			if (single && !held.isEmpty()) return InteractionResult.CONSUME;
			boolean take = held.isEmpty() || (!ItemStack.isSameItemSameComponents(pedestal.getItem(), held)
				|| pedestal.getItem().getCount() == pedestal.getItem().getMaxStackSize());
			if (take) {
				if (!CrucibleService.transferToPlayer(player, pedestal.getItem())) return InteractionResult.FAIL;
				pedestal.takeItem();
				return InteractionResult.SUCCESS;
			}
		}
		boolean placed = single ? pedestal.placeSingleItem(held) : pedestal.placeItem(held);
		return placed ? InteractionResult.SUCCESS : InteractionResult.FAIL;
	}

	@Override
	protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
		return useItemOn(ItemStack.EMPTY, state, level, pos, player, InteractionHand.MAIN_HAND, hit);
	}
}
