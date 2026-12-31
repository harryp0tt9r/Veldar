package dev.veldar.shrine;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import org.jspecify.annotations.Nullable;

final class ShrineStarter extends BaseEntityBlock {
	ShrineStarter(Properties properties) {
		super(properties);
	}

	@Override
	protected RenderShape getRenderShape(BlockState state) {
		return RenderShape.MODEL;
	}

	@Override
	public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
		return new Anchor(pos, state);
	}

	@Override
	public <T extends BlockEntity> @Nullable BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
		if (!(level instanceof ServerLevel serverLevel)) return null;
		return createTickerHelper(type, ShrineTrials.STARTER_ENTITY,
			(world, pos, current, anchor) -> ShrineTrials.tickLegacy(serverLevel, anchor));
	}

	static final class Anchor extends BlockEntity {
		Anchor(BlockPos pos, BlockState state) {
			super(ShrineTrials.STARTER_ENTITY, pos, state);
		}
	}
}
