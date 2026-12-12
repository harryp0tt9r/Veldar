package dev.veldar.drought;

import dev.veldar.power.PowerDef;

/**
 * The numbers of the Сухота (docs/powers/dry_wind.md), read from the params of the power's file (drought.json) at every
 * use, so a /reload changes them; the defaults are the documented ones. Times are ticks, distances blocks, the rest fractions.
 * <ul>
 * <li>maxStacks (5), bossMax (3) and weakMax (3): the most a mob, a boss and a hit made under the line of the Ether lay;
 * stackTicks: how long the stacks hold after the last counted hit (160 = 8 s); fullCharge: the attack strength of a counted
 * hit (0.9);</li>
 * <li>cutPerStack: the share of a dried mob's outgoing damage lost to each stack (0.08); slowPerStack: the share of its speed
 * (0.03);</li>
 * <li>driedScale: how much smaller the mob at maxStacks is, its box too (0.2); driedTaken: how much more it takes from
 * everything (0.1);</li>
 * <li>spreadMin: the stacks a mob needs to throw ash when it dies (3); spreadRadius: how far the ash reaches (4); spreadStacks:
 * what each receiver gets (2); spreadPerTick: the most receivers in a server tick, all deaths together (8).</li>
 * </ul>
 */
record DroughtRules(int maxStacks, int bossMax, int weakMax, int stackTicks, double fullCharge, double cutPerStack, double slowPerStack,
		double driedScale, double driedTaken, int spreadMin, double spreadRadius, int spreadStacks, int spreadPerTick,
		int witherTicks, double witherThreshold, double witherDamageCap, double witherDamageShare) {
	static DroughtRules of(PowerDef def) {
		return new DroughtRules(Math.max(1, Math.round(def.param("max_stacks", 5F))), Math.max(1, Math.round(def.param("boss_max", 3F))),
			Math.max(1, Math.round(def.param("weak_max", 3F))), Math.max(1, Math.round(def.param("stack_ticks", 160F))), exact(def, "full_charge", 0.9F),
			exact(def, "cut_per_stack", 0.08F), exact(def, "slow_per_stack", 0.03F), exact(def, "dried_scale", 0.2F), exact(def, "dried_taken", 0.1F),
			Math.max(1, Math.round(def.param("spread_min", 3F))), exact(def, "spread_radius", 4F), Math.max(1, Math.round(def.param("spread_stacks", 2F))),
			Math.max(0, Math.round(def.param("spread_per_tick", 8F))), Math.max(1, Math.round(def.param("wither_ticks", 20F))),
			Math.clamp(exact(def, "wither_threshold", 0.25F), 0.0, 1.0), Math.max(0.0, exact(def, "wither_damage_cap", 4F)),
			Math.clamp(exact(def, "wither_damage_share", 0.1F), 0.0, 1.0));
	}

	// The file's 0.08 is a float; as a double it would read 0.07999999821186066
	private static double exact(PowerDef def, String key, float fallback) {
		return Double.parseDouble(Float.toString(def.param(key, fallback)));
	}

	// What is left of a dried mob's outgoing damage at this many stacks: 1 - 0.08 per stack, never below 0
	float outgoing(int stacks) {
		return (float) Math.max(0.0, 1.0 - cutPerStack * stacks);
	}
}
