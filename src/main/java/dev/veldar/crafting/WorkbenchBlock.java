package dev.veldar.crafting;

import java.util.Map;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

public final class WorkbenchBlock extends CraftingStationBlock {
	private static final Map<Direction, VoxelShape> SHAPES = Shapes.rotateHorizontal(Shapes.or(
		Block.box(1.375, 0, 1.375, 4.125, 9.75, 4.125),
		Block.box(11.875, 0, 1.375, 14.625, 9.75, 4.125),
		Block.box(1.375, 0, 11.875, 4.125, 9.75, 14.625),
		Block.box(11.875, 0, 11.875, 14.625, 9.75, 14.625),
		Block.box(2.5, 2, 3, 13.5, 3.25, 13.5),
		Block.box(3.5, 4.5, 12.25, 12.5, 6, 13.75),
		Block.box(0.9375, 8.25, 0.9375, 15.0625, 11.125, 15.0625),
		Block.box(5, 8.5, 0.6875, 11, 10.875, 0.9375),
		Block.box(0.5, 11.125, 0.5, 15.5, 12.875, 15.5),
		Block.box(3.625, 12.875, 1.625, 12.375, 13.125, 10.625),
		crystalSocket(2.375, 8.75, 0.9375, 0.71875, 14.625),
		crystalSocket(4.625, 12.25, 0.9375, 0.71875, 15.125),
		crystalSocket(8, 13.625, 1.125, 0.884, 15.5),
		crystalSocket(11.375, 12.25, 0.9375, 0.71875, 15.125),
		crystalSocket(13.625, 8.75, 0.9375, 0.71875, 14.625)
	));

	private static VoxelShape crystalSocket(double x, double z, double rimRadius, double crystalRadius, double height) {
		return Shapes.or(
			Block.box(x - rimRadius, 12.875, z - rimRadius, x + rimRadius, 13.375, z + rimRadius),
			Block.box(x - crystalRadius, 13.375, z - crystalRadius, x + crystalRadius, height, z + crystalRadius)
		);
	}

	public WorkbenchBlock(Properties properties) {
		super(properties);
	}

	@Override
	protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
		return SHAPES.get(state.getValue(FACING));
	}

	@Override
	public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
		return new WorkbenchBlockEntity(pos, state);
	}
}
