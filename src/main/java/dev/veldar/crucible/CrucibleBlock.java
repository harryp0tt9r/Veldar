package dev.veldar.crucible;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;

import dev.veldar.VeldarPermissions;

public final class CrucibleBlock extends BaseEntityBlock {
	public CrucibleBlock(Properties properties) {
		super(properties);
	}

	@Override
	public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
		return new CrucibleBlockEntity(pos, state);
	}

	@Override
	protected net.minecraft.world.level.block.RenderShape getRenderShape(BlockState state) {
		return net.minecraft.world.level.block.RenderShape.MODEL;
	}

	@Override
	protected InteractionResult useItemOn(ItemStack held, BlockState state, Level level, BlockPos pos, Player player,
			InteractionHand hand, BlockHitResult hit) {
		if (!(level.getBlockEntity(pos) instanceof CrucibleBlockEntity crucible)) return InteractionResult.PASS;
		if (!(level instanceof ServerLevel serverLevel)) return InteractionResult.SUCCESS;
		if (player.isSecondaryUseActive() && held.isEmpty()) {
			crucible.sendOfferingBeams(serverLevel);
			return InteractionResult.SUCCESS;
		}
		if (!crucible.getItem().isEmpty()) {
			boolean admin = player instanceof ServerPlayer serverPlayer && VeldarPermissions.isAdmin(serverPlayer);
			if (!crucible.canTakeItem(player.getUUID(), admin) || !player.getInventory().add(crucible.getItem().copy())) {
				return InteractionResult.FAIL;
			}
			crucible.takeItem(player.getUUID(), admin);
			return InteractionResult.SUCCESS;
		}
		return crucible.placeItem(serverLevel, player.getUUID(), held) ? InteractionResult.SUCCESS : InteractionResult.FAIL;
	}

	@Override
	protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
		return useItemOn(ItemStack.EMPTY, state, level, pos, player, InteractionHand.MAIN_HAND, hit);
	}
}
