package dev.veldar.crucible;

import net.minecraft.world.level.block.Block;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

public final class CrucibleShapes {
	public static final VoxelShape CRUCIBLE = Shapes.or(
		Block.box(0, 0, 0, 16, 3, 16),
		Block.box(2, 3, 2, 14, 12, 14),
		Block.box(0, 12, 0, 16, 16, 3),
		Block.box(0, 12, 13, 16, 16, 16),
		Block.box(0, 12, 3, 3, 16, 13),
		Block.box(13, 12, 3, 16, 16, 13),
		Block.box(1, 10, 1, 3, 12, 3),
		Block.box(1, 10, 13, 3, 12, 15),
		Block.box(13, 10, 1, 15, 12, 3),
		Block.box(13, 10, 13, 15, 12, 15)
	);
	public static final VoxelShape PEDESTAL = Shapes.or(
		Block.box(1, 0, 1, 15, 3, 15),
		Block.box(4, 3, 4, 12, 12, 12),
		Block.box(2, 12, 2, 14, 16, 14)
	);

	private CrucibleShapes() {
	}
}
