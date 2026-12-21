package dev.veldar.ritual;

import java.util.Map;
import java.util.Optional;

import net.minecraft.resources.Identifier;

public record RitualTable(Map<Identifier, RitualStep> steps, Map<Identifier, RitualStep> thirdSteps) {
	public static final RitualTable EMPTY = new RitualTable(Map.of(), Map.of());

	public RitualTable {
		steps = Map.copyOf(steps);
		thirdSteps = Map.copyOf(thirdSteps);
	}

	public Optional<RitualStep> stage3(Identifier master) {
		return Optional.ofNullable(thirdSteps.get(master));
	}

	public Optional<RitualStep> stage2(Identifier master) {
		return Optional.ofNullable(steps.get(master));
	}
}
