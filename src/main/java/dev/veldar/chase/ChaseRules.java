package dev.veldar.chase;

import dev.veldar.power.PowerDef;

/**
 * The numbers of the Гон (docs/powers/snake_tongue.md), read from the params of the power's file (chase.json) at every use,
 * so a /reload changes them; the defaults are the documented ones. Times are ticks, distances blocks, angles degrees.
 * <ul>
 * <li>markTicks: how long a След holds after the last marking hit (240 = 12 s); bonus: what an arrow of any player deals more
 * to a marked mob (0.20);</li>
 * <li>steer: the flag of the course correction (the file writes 1 or 0, default on); coneDegrees: the half-angle of the cone
 * round the aim in which a marked mob is found (6, which is about 3.4 blocks at 32); steerRange: how far (32);
 * steerSpread: the inaccuracy of a steered arrow in the units of the vanilla bow (1.0 is the bow's own spread, 0 is exact);
 * minTurnDegrees: a turn under this is no turn and costs nothing;</li>
 * <li>trailRadius: how far from a marked mob the green dust is sent to a player (48).</li>
 * </ul>
 */
record ChaseRules(int markTicks, double bonus, boolean steer, double coneDegrees, double steerRange, double steerSpread, double minTurnDegrees,
		double trailRadius) {
	static ChaseRules of(PowerDef def) {
		return new ChaseRules(Math.max(1, Math.round(def.param("mark_ticks", 240F))), exact(def, "bonus", 0.2F), def.param("steer", 1F) > 0.5F,
			exact(def, "cone_degrees", 6F), exact(def, "steer_range", 32F), Math.max(0.0, exact(def, "steer_spread", 0.2F)),
			Math.max(0.0, exact(def, "min_turn_degrees", 0.05F)), exact(def, "trail_radius", 48F));
	}

	// The file's 0.2 is a float; as a double it would read 0.20000000298023224
	private static double exact(PowerDef def, String key, float fallback) {
		return Double.parseDouble(Float.toString(def.param(key, fallback)));
	}
}
