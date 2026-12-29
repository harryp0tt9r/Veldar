package dev.veldar.shrine;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.ToIntFunction;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;

final class ShrineApproach {
	private static final int RUN = 3;
	private static final int MAX_CUT_OR_FILL = 4;
	static final int WET = Integer.MIN_VALUE;

	private ShrineApproach() {
	}

	/** The first row is the last authored apron. The fourth outward row stays natural. */
	static Optional<List<BlockPos>> plan(BlockPos apron, Direction outward, ToIntFunction<BlockPos> drySurface) {
		Direction across = outward.getClockWise();
		int grade = apron.getY();
		int minLanding = Integer.MAX_VALUE;
		int maxLanding = Integer.MIN_VALUE;
		int[][] natural = new int[RUN + 2][5];
		for (int step = 0; step < natural.length; step++) {
			for (int side = -2; side <= 2; side++) {
				BlockPos column = column(apron, outward, across, step, side);
				int ground = drySurface.applyAsInt(column);
				if (ground == WET) {
					return Optional.empty();
				}
				natural[step][side + 2] = ground;
				if (step == RUN + 1 && Math.abs(side) <= 1) {
					if (side > -1 && Math.abs(ground - natural[step][side + 1]) > 1) {
						return Optional.empty();
					}
					minLanding = Math.min(minLanding, ground);
					maxLanding = Math.max(maxLanding, ground);
				}
			}
		}
		int lowFinal = Math.max(grade - RUN, maxLanding - 1);
		int highFinal = Math.min(grade + RUN, minLanding + 1);
		if (lowFinal > highFinal) {
			return Optional.empty();
		}
		int end = Math.clamp(natural[RUN][2], lowFinal, highFinal);
		var profile = new ArrayList<BlockPos>(3 * (RUN + 2));
		int target = grade;
		for (int step = 0; step <= RUN + 1; step++) {
			if (step > 0 && step <= RUN) {
				int reach = RUN - step;
				target = Math.clamp(natural[step][2], Math.max(target - 1, end - reach), Math.min(target + 1, end + reach));
			}
			for (int side = -1; side <= 1; side++) {
				int ground = natural[step][side + 2];
				int floor = step == RUN + 1 ? ground : target;
				if (Math.abs(floor - ground) > MAX_CUT_OR_FILL) {
					return Optional.empty();
				}
				profile.add(column(apron, outward, across, step, side).atY(floor));
			}
		}
		return Optional.of(List.copyOf(profile));
	}

	private static BlockPos column(BlockPos apron, Direction outward, Direction across, int step, int side) {
		return apron.relative(outward, step).relative(across, side);
	}
}
