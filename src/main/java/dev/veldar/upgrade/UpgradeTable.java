package dev.veldar.upgrade;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import net.minecraft.resources.Identifier;

import dev.veldar.data.MasterEntry;
import dev.veldar.power.PowerGrant;

/** A completely built immutable snapshot. Stage steps precede tuning steps, whose ids are sorted. */
public record UpgradeTable(Map<Identifier, List<UpgradeStep>> stages, Map<Identifier, List<UpgradeStep>> tuning, long revision) {
	public static final UpgradeTable EMPTY = new UpgradeTable(Map.of(), Map.of(), 0);

	public UpgradeTable {
		stages = immutable(stages, Comparator.comparing(step -> step.stage().orElseThrow()));
		tuning = immutable(tuning, Comparator.comparing(step -> step.tuning().orElseThrow().toString()));
	}

	public UpgradeAdditions additions(Identifier master, MasterEntry entry) {
		return additions(master, entry, true);
	}

	public UpgradeAdditions additions(Identifier master, MasterEntry entry, boolean includeTuning) {
		List<PowerGrant> grants = new ArrayList<>();
		Map<String, Float> params = new LinkedHashMap<>();
		for (UpgradeStep step : stages.getOrDefault(master, List.of())) {
			if (step.stage().orElseThrow() <= entry.stage()) append(step, grants, params);
		}
		for (UpgradeStep step : tuning.getOrDefault(master, List.of())) {
			if (includeTuning && activeTuning(entry, step)) {
				append(step, grants, params);
			}
		}
		return grants.isEmpty() && params.isEmpty() ? UpgradeAdditions.EMPTY : new UpgradeAdditions(grants, params);
	}

	public boolean hasTuning(Identifier master, MasterEntry entry, Identifier id) {
		return tuning(master, id).filter(step -> activeTuning(entry, step)).isPresent();
	}

	private boolean activeTuning(MasterEntry entry, UpgradeStep step) {
		return entry.stage() >= step.requiredStage() && entry.tuning().contains(step.tuning().orElseThrow())
			&& !conflicts(step, entry.tuning());
	}

	/** Either node can declare the exclusion. Dormant nodes still occupy the core. */
	public boolean conflicts(UpgradeStep candidate, Iterable<Identifier> installed) {
		Identifier id = candidate.tuning().orElseThrow();
		for (Identifier other : installed) {
			if (candidate.incompatibleWith().contains(other)
					|| tuning(candidate.master(), other).filter(step -> step.incompatibleWith().contains(id)).isPresent()) {
				return true;
			}
		}
		return false;
	}

	public Optional<UpgradeStep> tuning(Identifier master, Identifier id) {
		return tuning.getOrDefault(master, List.of()).stream().filter(step -> step.tuning().equals(Optional.of(id))).findFirst();
	}

	public List<Identifier> availableTuning(Identifier master) {
		return tuning.getOrDefault(master, List.of()).stream().map(step -> step.tuning().orElseThrow()).toList();
	}

	private static void append(UpgradeStep step, List<PowerGrant> grants, Map<String, Float> params) {
		grants.addAll(step.adds());
		params.putAll(step.params());
	}

	private static Map<Identifier, List<UpgradeStep>> immutable(Map<Identifier, List<UpgradeStep>> input,
			Comparator<UpgradeStep> order) {
		Map<Identifier, List<UpgradeStep>> out = new LinkedHashMap<>();
		input.entrySet().stream().sorted(Map.Entry.comparingByKey(Comparator.comparing(Identifier::toString))).forEach(entry -> {
			List<UpgradeStep> steps = new ArrayList<>(entry.getValue());
			steps.sort(order);
			out.put(entry.getKey(), List.copyOf(steps));
		});
		return Map.copyOf(out);
	}
}
