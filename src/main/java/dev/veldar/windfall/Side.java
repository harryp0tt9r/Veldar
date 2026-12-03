package dev.veldar.windfall;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import net.minecraft.core.Direction;

import dev.veldar.Veldar;

/**
 * The eight ways a trunk can lie (docs/powers/windfall.md): the four cardinal directions and the four diagonals, with
 * Minecraft's north being -Z and east +X. A line of landing cells runs from the stump by (dx, dz) a step. The order of the
 * constants is the order of a tie: north first, clockwise.
 */
public enum Side {
	NORTH(0, -1, "north"),
	NORTH_EAST(1, -1, "north_east"),
	EAST(1, 0, "east"),
	SOUTH_EAST(1, 1, "south_east"),
	SOUTH(0, 1, "south"),
	SOUTH_WEST(-1, 1, "south_west"),
	WEST(-1, 0, "west"),
	NORTH_WEST(-1, -1, "north_west");

	// Two sides closer to «away» than this apart are a tie, settled by the order above
	private static final double TIE = 1.0E-9;

	public final int dx;
	public final int dz;
	private final String key;

	Side(int dx, int dz, String key) {
		this.dx = dx;
		this.dz = dz;
		this.key = key;
	}

	// The lang key of the side's name, veldar.undercut.side.<name>: «север», «северо-восток»
	public String langKey() {
		return Veldar.MOD_ID + ".undercut.side." + key;
	}

	/**
	 * The axis the logs lie along: east-west or north-south for a cardinal side; for a diagonal the axis of the larger
	 * component of the direction away from the player (x on a tie).
	 */
	public Direction.Axis axis(double awayX, double awayZ) {
		if (dx == 0) return Direction.Axis.Z;
		if (dz == 0) return Direction.Axis.X;
		return Math.abs(awayX) >= Math.abs(awayZ) ? Direction.Axis.X : Direction.Axis.Z;
	}

	/**
	 * The eight sides by closeness to the direction (awayX, awayZ), nearest first: the cosine of the angle between that
	 * direction and the side's. A zero direction ranks them in the order of the constants.
	 */
	public static List<Side> ranked(double awayX, double awayZ) {
		double length = Math.sqrt(awayX * awayX + awayZ * awayZ);
		List<Side> sides = new ArrayList<>(List.of(values()));
		if (length < 1.0E-6) return sides;
		sides.sort(Comparator.comparingLong((Side side) -> -Math.round(side.cosine(awayX / length, awayZ / length) / TIE)));
		return sides;
	}

	private double cosine(double unitX, double unitZ) {
		return (dx * unitX + dz * unitZ) / Math.sqrt(dx * dx + dz * dz);
	}
}
