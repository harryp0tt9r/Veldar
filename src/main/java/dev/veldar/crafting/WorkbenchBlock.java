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
		Block.box(0, 0, 0, 16, 1.5, 16),
		Block.box(0, 1.5, 5, 16, 14, 16),
		Block.box(0, 1.5, 0, 2.25, 10.5, 5),
		Block.box(13.75, 1.5, 0, 16, 14, 5),
		Block.box(2.25, 1.5, 0.125, 13.75, 2.5, 5),
		Block.box(2.25, 6.25, 0.125, 13.75, 7.25, 5),
		Block.box(2.25, 7.25, 0.375, 13.75, 10.5, 5),
		Block.box(5.5, 10.5, 0.375, 13.75, 12, 5),
		Block.box(5.5, 12, 0, 13.75, 14, 5),
		Block.box(0, 10.5, 0.25, 5.5, 13.5, 5),
		Block.box(0.25, 13.5, 0.375, 1.875, 15.75, 4.875),
		Block.box(3.25, 13.5, 0.375, 4.875, 15.75, 4.875),
		Block.box(8.5, 14, 6.75, 10.5, 14.875, 9.25)
	));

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
