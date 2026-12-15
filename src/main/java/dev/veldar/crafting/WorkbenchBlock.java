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
		Block.box(1.18, 0, 1.18, 4.32, 1.15, 4.32),
		Block.box(11.68, 0, 1.18, 14.82, 1.15, 4.32),
		Block.box(1.18, 0, 11.68, 4.32, 1.15, 14.82),
		Block.box(11.68, 0, 11.68, 14.82, 1.15, 14.82),
		Block.box(1.5, 1.15, 1.5, 4, 9.3, 4),
		Block.box(12, 1.15, 1.5, 14.5, 9.3, 4),
		Block.box(1.5, 1.15, 12, 4, 9.3, 14.5),
		Block.box(12, 1.15, 12, 14.5, 9.3, 14.5),
		Block.box(2.13, 2.35, 2.13, 13.87, 3.15, 13.87),
		Block.box(3.5, 4, 12.5, 12.5, 5.75, 14),
		Block.box(0.75, 8.6, 0.75, 15.25, 10.65, 15.25),
		Block.box(0.23, 10.65, 0.23, 15.77, 12.75, 15.77)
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
