package dev.veldar.patrol;

import dev.veldar.power.PowerDef;

record WicketRules(int selfTicks, int otsvetTicks, double otsvetMult, double targetRange, double loseTargetRadius,
		double visibilityRange, int particlePeriod) {
	static WicketRules of(PowerDef def) {
		return new WicketRules(ticks(def.param("kalitka.self_ticks", 160F)), ticks(def.param("otsvet.ticks", 400F)),
			Math.max(0.0, def.param("otsvet.mult", 1.5F)), Math.max(0.0, def.param("target_range", 16F)),
			Math.max(0.0, def.param("lose_target_radius", 24F)), Math.max(0.0, def.param("visibility_range", 2F)),
			Math.max(1, Math.round(def.param("particle_period", 10F))));
	}

	private static int ticks(float value) {
		return Math.max(1, Math.round(value));
	}
}
