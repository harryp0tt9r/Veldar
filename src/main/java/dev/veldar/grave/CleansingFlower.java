package dev.veldar.grave;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.FlowerBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.IntegerProperty;

import dev.veldar.item.VeldarBlocks;

public final class CleansingFlower extends FlowerBlock {
	public static final IntegerProperty PULSES = IntegerProperty.create("pulses", 0, 49);

	public CleansingFlower(Properties properties) {
		super(MobEffects.REGENERATION, 0.35F, properties);
		registerDefaultState(defaultBlockState().setValue(PULSES, 0));
	}

	@Override
	protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
		super.createBlockStateDefinition(builder);
		builder.add(PULSES);
	}

	@Override
	protected boolean mayPlaceOn(BlockState state, BlockGetter level, BlockPos pos) {
		return state.is(VeldarBlocks.BLACKENED_EARTH) || super.mayPlaceOn(state, level, pos);
	}

	@Override
	protected void onPlace(BlockState state, Level level, BlockPos pos, BlockState old, boolean movedByPiston) {
		super.onPlace(state, level, pos, old, movedByPiston);
		if (level instanceof ServerLevel serverLevel && !old.is(this)) ObeliskCorruption.trackFlower(serverLevel, pos, true);
	}

	@Override
	protected void affectNeighborsAfterRemoval(BlockState state, ServerLevel level, BlockPos pos, boolean movedByPiston) {
		if (!level.getBlockState(pos).is(this)) ObeliskCorruption.trackFlower(level, pos, false);
		super.affectNeighborsAfterRemoval(state, level, pos, movedByPiston);
	}
}
