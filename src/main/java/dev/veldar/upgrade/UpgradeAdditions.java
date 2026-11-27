package dev.veldar.upgrade;

import java.util.List;
import java.util.Map;

import dev.veldar.power.PowerGrant;

/** Ordered grants and the last unlocked value of every numeric parameter. */
public record UpgradeAdditions(List<PowerGrant> grants, Map<String, Float> params) {
	public static final UpgradeAdditions EMPTY = new UpgradeAdditions(List.of(), Map.of());

	public UpgradeAdditions {
		grants = List.copyOf(grants);
		params = Map.copyOf(params);
	}
}
