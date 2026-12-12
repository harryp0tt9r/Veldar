package dev.veldar.chase;

import dev.veldar.power.PowerDef;

/** Datapack parameters for Гон. Distances are blocks, times are ticks and angles are degrees. */
record ChaseRules(int markTicks, double bonus, boolean steer, double coneDegrees, double steerRange, double steerSpread, double minTurnDegrees, double maxTurnDegrees, double nearMiss,
		double trailRadius) {
	static ChaseRules of(PowerDef def) {
		return new ChaseRules(Math.max(1, Math.round(def.param("mark_ticks", 240F))), exact(def, "bonus", 0.2F), def.param("steer", 1F) > 0.5F,
			Math.clamp(exact(def, "cone_degrees", 12F), 0.0, 90.0), Math.clamp(exact(def, "steer_range", 32F), 0.0, 64.0),
			Math.clamp(exact(def, "steer_spread", 0F), 0.0, 1.0),
			Math.max(0.0, exact(def, "min_turn_degrees", 0.05F)), Math.clamp(exact(def, "max_turn_degrees", 12F), 0.0, 45.0),
			Math.clamp(exact(def, "near_miss", 1F), 0.0, 4.0), exact(def, "trail_radius", 48F));
	}

	// The file's 0.2 is a float; as a double it would read 0.20000000298023224
	private static double exact(PowerDef def, String key, float fallback) {
		return Double.parseDouble(Float.toString(def.param(key, fallback)));
	}
}
