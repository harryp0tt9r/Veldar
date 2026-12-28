package dev.veldar.crucible;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;

/** Both layouts are centered on the same block and lie on the same horizontal plane. */
public enum CrucibleLayout {
	SMALL(0, List.of()),
	LARGE(1, List.of(new BlockPos(-2, 0, -2), new BlockPos(2, 0, -2),
		new BlockPos(2, 0, 2), new BlockPos(-2, 0, 2)));

	private final List<BlockPos> pedestals;
	private final List<BlockPos> corners;

	CrucibleLayout(int halfRow, List<BlockPos> corners) {
		var positions = new ArrayList<BlockPos>();
		for (Direction side : List.of(Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST)) {
			Direction along = side.getClockWise();
			for (int offset = -halfRow; offset <= halfRow; offset++) {
				positions.add(new BlockPos(2 * side.getStepX() + offset * along.getStepX(), 0,
					2 * side.getStepZ() + offset * along.getStepZ()));
			}
		}
		pedestals = List.copyOf(positions);
		this.corners = corners;
	}

	public List<BlockPos> pedestals() {
		return pedestals;
	}

	public List<BlockPos> corners() {
		return corners;
	}
}
