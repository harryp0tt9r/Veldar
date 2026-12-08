package dev.veldar.crucible;

import net.minecraft.world.level.block.Block;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

public final class CrucibleShapes {
	// Cuboids follow the visible model, including the open surface of each recess.
	public static final VoxelShape CRUCIBLE = Shapes.or(
		Block.box(0, 0, 0, 16, 2, 16),
		Block.box(0.75, 2, 0.75, 15.25, 2.75, 15.25),
		Block.box(1.25, 2.75, 1.25, 14.75, 4.5, 14.75),
		Block.box(2, 4.5, 2, 14, 5.25, 14),
		Block.box(3, 5.25, 3, 13, 10.75, 13),
		Block.box(2.25, 10.75, 2.25, 13.75, 11.75, 13.75),
		Block.box(0.25, 1.75, 0.25, 3.0, 3.5, 3.0),
		Block.box(13, 1.75, 0.25, 15.75, 3.5, 3.0),
		Block.box(0.25, 1.75, 13, 3.0, 3.5, 15.75),
		Block.box(13, 1.75, 13, 15.75, 3.5, 15.75),
		Block.box(2, 5.25, 2, 5, 10.75, 5),
		Block.box(11, 5.25, 2, 14, 10.75, 5),
		Block.box(2, 5.25, 11, 5, 10.75, 14),
		Block.box(11, 5.25, 11, 14, 10.75, 14),
		Block.box(1.375, 4.25, 1.375, 3.625, 11.25, 3.625),
		Block.box(12.375, 4.25, 1.375, 14.625, 11.25, 3.625),
		Block.box(1.375, 4.25, 12.375, 3.625, 11.25, 14.625),
		Block.box(12.375, 4.25, 12.375, 14.625, 11.25, 14.625),
		Block.box(1.125, 11.75, 1.125, 14.875, 14.5, 3.75),
		Block.box(1.125, 11.75, 12.25, 14.875, 14.5, 14.875),
		Block.box(1.125, 11.75, 3.75, 3.75, 14.5, 12.25),
		Block.box(12.25, 11.75, 3.75, 14.875, 14.5, 12.25),
		Block.box(0.5, 14.5, 0.5, 15.5, 15.5, 3.25),
		Block.box(0.5, 14.5, 12.75, 15.5, 15.5, 15.5),
		Block.box(0.5, 14.5, 3.25, 3.25, 15.5, 12.75),
		Block.box(12.75, 14.5, 3.25, 15.5, 15.5, 12.75),
		Block.box(0.25, 14.375, 0.25, 3.5, 16.0, 3.5),
		Block.box(12.5, 14.375, 0.25, 15.75, 16.0, 3.5),
		Block.box(0.25, 14.375, 12.5, 3.5, 16.0, 15.75),
		Block.box(12.5, 14.375, 12.5, 15.75, 16.0, 15.75)
	).optimize();

	public static final VoxelShape PEDESTAL = Shapes.or(
		Block.box(0.5, 0, 0.5, 15.5, 2, 15.5),
		Block.box(1.25, 2, 1.25, 14.75, 2.75, 14.75),
		Block.box(2, 2.75, 2, 14, 4.25, 14),
		Block.box(3.25, 4.25, 3.25, 12.75, 5, 12.75),
		Block.box(4.5, 5, 4.5, 11.5, 11.75, 11.5),
		Block.box(3.5, 11.75, 3.5, 12.5, 12.75, 12.5),
		Block.box(1.75, 12.75, 1.75, 14.25, 14.75, 14.25),
		Block.box(1.5, 1.75, 1.5, 3.75, 3.5, 3.75),
		Block.box(12.25, 1.75, 1.5, 14.5, 3.5, 3.75),
		Block.box(1.5, 1.75, 12.25, 3.75, 3.5, 14.5),
		Block.box(12.25, 1.75, 12.25, 14.5, 3.5, 14.5),
		Block.box(3.75, 4.75, 3.75, 5.75, 12.0, 5.75),
		Block.box(10.25, 4.75, 3.75, 12.25, 12.0, 5.75),
		Block.box(3.75, 4.75, 10.25, 5.75, 12.0, 12.25),
		Block.box(10.25, 4.75, 10.25, 12.25, 12.0, 12.25),
		Block.box(1.375, 14.75, 1.375, 14.625, 15.5, 4.5),
		Block.box(1.375, 14.75, 11.5, 14.625, 15.5, 14.625),
		Block.box(1.375, 14.75, 4.5, 4.5, 15.5, 11.5),
		Block.box(11.5, 14.75, 4.5, 14.625, 15.5, 11.5),
		Block.box(1.125, 14.25, 1.125, 3.875, 16.0, 3.875),
		Block.box(12.125, 14.25, 1.125, 14.875, 16.0, 3.875),
		Block.box(1.125, 14.25, 12.125, 3.875, 16.0, 14.875),
		Block.box(12.125, 14.25, 12.125, 14.875, 16.0, 14.875)
	).optimize();

	private CrucibleShapes() {
	}
}
