package dev.veldar.crafting;

import java.util.Map;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

public final class FoundryBlock extends CraftingStationBlock {
	public static final BooleanProperty LIT = BlockStateProperties.LIT;
	private static final Map<Direction, VoxelShape> SHAPES = Shapes.rotateHorizontal(Shapes.or(
		Block.box(0.5, 0, 0.5, 15.5, 2, 15.5),
		Block.box(7.75, 2, 2.25, 15.25, 4, 14.75),
		Block.box(7.75, 4, 4.25, 15.25, 8.5, 14.75),
		Block.box(7.75, 8.5, 2.25, 15.25, 12.25, 14.75),
		Block.box(7.625, 3.75, 1.875, 9.375, 8.875, 4.25),
		Block.box(13.625, 3.75, 1.875, 15.375, 8.875, 4.25),
		Block.box(8.9, 3.75, 1.75, 14.1, 4.4, 4.25),
		Block.box(8.9, 8.125, 1.75, 14.1, 8.9, 4.25),
		Block.box(8.25, 12.25, 3.5, 14.75, 13.75, 14.25),
		Block.box(9.5, 13.75, 9, 13.875, 16, 14),
		Block.box(1.25, 2, 2.25, 6.75, 5.25, 12.75),
		Block.box(0.75, 5.25, 1.625, 7.25, 6.625, 13.375),
		Block.box(1.875, 6.625, 4, 6.375, 6.9375, 10.75),
		Block.box(1.25, 6.625, 3.5, 7, 7.625, 4.5),
		Block.box(1.25, 6.625, 10.25, 7, 7.625, 11.25),
		Block.box(1.25, 6.625, 4.5, 2.375, 7.625, 10.25),
		Block.box(5.875, 6.625, 4.5, 7, 7.625, 10.25),
		Block.box(7.25, 8.75, 5.75, 8.25, 10.75, 8.75),
		Block.box(5.375, 8.625, 6.25, 7.25, 9.875, 8.25),
		Block.box(4.875, 8.25, 6.4375, 5.375, 9.25, 8.0625)
	));

	public FoundryBlock(Properties properties) {
		super(properties);
		registerDefaultState(defaultBlockState().setValue(LIT, false));
	}

	@Override
	public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
		return new FoundryBlockEntity(pos, state);
	}

	@Override
	public <T extends BlockEntity> @Nullable BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
		if (!(level instanceof ServerLevel serverLevel)) return null;
		return createTickerHelper(type, CraftingStations.FOUNDRY_ENTITY,
			(world, pos, current, foundry) -> foundry.tick(serverLevel, current));
	}

	@Override
	protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
		return SHAPES.get(state.getValue(FACING));
	}

	@Override
	public void animateTick(BlockState state, Level level, BlockPos pos, RandomSource random) {
		if (!state.getValue(LIT) || random.nextInt(8) != 0) return;
		Direction front = state.getValue(FACING);
		Direction side = front.getClockWise();
		// The flue sits behind and to the side of the block centre in the north-facing model.
		double x = pos.getX() + 0.5 - front.getStepX() * 0.21875 + side.getStepX() * 0.23;
		double z = pos.getZ() + 0.5 - front.getStepZ() * 0.21875 + side.getStepZ() * 0.23;
		level.addParticle(ParticleTypes.SMOKE, x, pos.getY() + 1, z, 0, 0.04, 0);
	}

	@Override
	protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
		super.createBlockStateDefinition(builder);
		builder.add(LIT);
	}
}
