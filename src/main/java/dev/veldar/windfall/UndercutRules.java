package dev.veldar.windfall;

import dev.veldar.power.PowerDef;

/**
 * The numbers of the Подруб (docs/powers/windfall.md), read from the params of the power's file (undercut.json) at every
 * use, so a /reload changes them; the defaults are the documented ones. The 8 s pause is not here: it is the cooldown of
 * the grant (windfall.json), so the axe shows its sweep and CooldownService stays the one place a length is computed.
 * <ul>
 * <li>minHeight and maxLogs: the column is from 4 logs; more than 40 is chopped as usual;</li>
 * <li>minLeaves within leafRadius of the column: the crown (natural leaves only);</li>
 * <li>maxForeign: blocks next to the trunk that are not on the list of #veldar:undercut_nearby (2);</li>
 * <li>warnTicks: the creak and the warning come this long before the first log moves (12 = 0.6 s); stepTicks: one log
 * moves every this many ticks (2); damage: what an enemy under a landing log takes (6); warnRadius: who reads the warning
 * (24 blocks);</li>
 * <li>chopSpeed: the extra speed of breaking the owner's own laid logs while he holds the axe and looks at them (0.5);</li>
 * <li>keptTrunks and keptTicks: how many felled trunks the owner's memory keeps (4) and for how long (12000 = 10 min).</li>
 * </ul>
 */
public record UndercutRules(int minHeight, int maxLogs, int minLeaves, int leafRadius, int maxForeign, int warnTicks, int stepTicks, float damage,
		double warnRadius, double chopSpeed, int keptTrunks, int keptTicks) {
	public static UndercutRules of(PowerDef def) {
		return new UndercutRules(Math.round(def.param("min_height", 4F)), Math.round(def.param("max_logs", 40F)), Math.round(def.param("min_leaves", 8F)),
			Math.round(def.param("leaf_radius", 2F)), Math.round(def.param("max_foreign", 2F)), Math.round(def.param("warn_ticks", 12F)),
			Math.max(1, Math.round(def.param("step_ticks", 2F))), def.param("damage", 6F), exact(def, "warn_radius", 24F), exact(def, "chop_speed", 0.5F),
			Math.max(1, Math.round(def.param("kept_trunks", 4F))), Math.round(def.param("kept_ticks", 12000F)));
	}

	// The file's 0.5 is a float; as a double it must not read 0.5000000298
	private static double exact(PowerDef def, String key, float fallback) {
		return Double.parseDouble(Float.toString(def.param(key, fallback)));
	}
}
