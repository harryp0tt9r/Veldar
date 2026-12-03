package dev.veldar.starfall;

import dev.veldar.power.PowerDef;

/**
 * The numbers of the Подхват (docs/powers/starfall.md), read from the params of the power's file (catch_fall.json) at every
 * use, so a /reload changes them; the defaults are the documented ones. Heights and distances are in blocks, times in ticks.
 * <ul>
 * <li>landingSmall and landingBig: the fall from which a landing is paid and makes a small Падучая (5), and a big one (10);</li>
 * <li>ringBase, ringPerBlock and ringMax: the ring's radius, 1.0 + 0.2 per block of height, at most 5;
 * ringKnockback: how hard it throws an enemy back (0.4, the force of a sword hit);</li>
 * <li>ringDamageOver, ringDamagePerBlock and ringDamageMax: 0.4 damage for each block of the fall over 4, at most 6;</li>
 * <li>smallTicks and bigTicks: how long a Падучая lives (2 and 4 minutes); maxMarks: how many ordinary ones one owner
 * keeps (3); padRadius: how far from the point of a Падучая it still throws (1.0, also the drawn star);</li>
 * <li>bounceMin: the least fall that is thrown back (3); bounceBase, bouncePerBlock and bounceMax: the upward speed,
 * 0.5 + 0.03 per block of the fall, at most 1.1 (blocks per tick); bouncePause: one bounce per player in this many ticks (20);</li>
 * <li>tossExtra and tossMax: the «подброшен» mark lasts the flight plus tossExtra ticks (20), never longer than tossMax (120).</li>
 * </ul>
 */
record CatchFallRules(double landingSmall, double landingBig, double ringBase, double ringPerBlock, double ringMax, double ringKnockback,
		double ringDamageOver, double ringDamagePerBlock, double ringDamageMax, int smallTicks, int bigTicks, int maxMarks, double padRadius,
		double bounceMin, double bounceBase, double bouncePerBlock, double bounceMax, int bouncePause, int tossExtra, int tossMax) {
	static CatchFallRules of(PowerDef def) {
		return new CatchFallRules(exact(def, "landing_small", 5F), exact(def, "landing_big", 10F), exact(def, "ring_base", 1F),
			exact(def, "ring_per_block", 0.2F), exact(def, "ring_max", 5F), exact(def, "ring_knockback", 0.4F), exact(def, "ring_damage_over", 4F),
			exact(def, "ring_damage_per_block", 0.4F), exact(def, "ring_damage_max", 6F), Math.round(def.param("small_ticks", 2400F)),
			Math.round(def.param("big_ticks", 4800F)), Math.max(1, Math.round(def.param("max_marks", 3F))), exact(def, "pad_radius", 1F),
			exact(def, "bounce_min", 3F), exact(def, "bounce_base", 0.5F), exact(def, "bounce_per_block", 0.03F), exact(def, "bounce_max", 1.1F),
			Math.round(def.param("bounce_pause", 20F)), Math.round(def.param("toss_extra", 20F)), Math.round(def.param("toss_max", 120F)));
	}

	// The file's 0.03 is a float; as a double it would read 0.029999999329447746
	private static double exact(PowerDef def, String key, float fallback) {
		return Double.parseDouble(Float.toString(def.param(key, fallback)));
	}

	// The ring's radius for a fall of this height
	double ringRadius(double height) {
		return Math.min(ringMax, ringBase + ringPerBlock * height);
	}

	// The ring's damage for a fall of this height: 0.4 per block over 4, at most 6
	float ringDamage(double height) {
		return (float) Math.max(0.0, Math.min(ringDamageMax, ringDamagePerBlock * (height - ringDamageOver)));
	}

	// The upward speed of a bounce from a fall of this height, in blocks per tick
	double bounceSpeed(double height) {
		return Math.min(bounceMax, bounceBase + bouncePerBlock * height);
	}
}
