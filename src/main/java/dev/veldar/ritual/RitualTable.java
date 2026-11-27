package dev.veldar.ritual;

import java.util.Map;
import java.util.Optional;

import net.minecraft.resources.Identifier;

public record RitualTable(Map<Identifier, RitualStep> steps) {
	public static final RitualTable EMPTY = new RitualTable(Map.of());

	public RitualTable {
		steps = Map.copyOf(steps);
	}

	public Optional<RitualStep> stage2(Identifier master) {
		return Optional.ofNullable(steps.get(master));
	}
}
