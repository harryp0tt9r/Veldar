package dev.veldar.crafting;


import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;

abstract class CraftingStationBlock extends BaseEntityBlock {
	CraftingStationBlock(Properties properties) {
		super(properties);
	}

	@Override
	protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
		if (player instanceof ServerPlayer serverPlayer) {
			var provider = getMenuProvider(state, level, pos);
			if (provider == null) return InteractionResult.PASS;
			serverPlayer.openMenu(provider);
		}
		return InteractionResult.SUCCESS;
	}
}
