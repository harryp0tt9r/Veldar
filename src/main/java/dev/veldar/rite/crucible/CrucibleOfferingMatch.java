package dev.veldar.rite.crucible;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;

final class CrucibleOfferingMatch {
	private CrucibleOfferingMatch() {
	}

	@FunctionalInterface
	interface Acceptance {
		boolean accepts(int requirement, int pedestal);
	}

	/** Assign each requirement its own pedestal, reassigning earlier matches when predicates overlap. */
	static Optional<List<Integer>> assign(int requirements, int pedestals, Acceptance acceptance) {
		int[] assigned = new int[pedestals];
		Arrays.fill(assigned, -1);
		for (int requirement = 0; requirement < requirements; requirement++) {
			if (!assign(requirement, assigned, new boolean[pedestals], acceptance)) return Optional.empty();
		}
		Integer[] positions = new Integer[requirements];
		for (int slot = 0; slot < assigned.length; slot++) {
			if (assigned[slot] >= 0) positions[assigned[slot]] = slot;
		}
		return Optional.of(List.of(positions));
	}

	private static boolean assign(int requirement, int[] assigned, boolean[] visited, Acceptance acceptance) {
		for (int slot = 0; slot < assigned.length; slot++) {
			if (visited[slot] || !acceptance.accepts(requirement, slot)) continue;
			visited[slot] = true;
			if (assigned[slot] == -1 || assign(assigned[slot], assigned, visited, acceptance)) {
				assigned[slot] = requirement;
				return true;
			}
		}
		return false;
	}
}
