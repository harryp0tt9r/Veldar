package dev.veldar.ritual;

import java.util.List;

public record RitualReloadResult(RitualTable table, List<String> errors, boolean published) {
	public RitualReloadResult {
		errors = List.copyOf(errors);
	}
}
