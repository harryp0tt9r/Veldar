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
		Block.box(0, 0, 0, 16, 13, 16),
		Block.box(0, 13, 1.5, 3, 14.375, 3.5),
		Block.box(13, 13, 1.5, 16, 14.375, 3.5),
		Block.box(0, 13, 3.5, 3, 16, 13),
		Block.box(13, 13, 3.5, 16, 16, 13),
		Block.box(0, 13, 13, 16, 16, 16),
		Block.box(4, 13, 4, 12, 13.375, 12),
		Block.box(4, 13.375, 4, 12, 14.25, 5),
		Block.box(4, 13.375, 11, 12, 14.25, 12),
		Block.box(4, 13.375, 5, 5, 14.25, 11),
		Block.box(11, 13.375, 5, 12, 14.25, 11)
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
		level.addParticle(ParticleTypes.SMOKE, pos.getX() + 0.5, pos.getY() + 1,
			pos.getZ() + 0.5, 0, 0.04, 0);
	}

	@Override
	protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
		super.createBlockStateDefinition(builder);
		builder.add(LIT);
	}
}
