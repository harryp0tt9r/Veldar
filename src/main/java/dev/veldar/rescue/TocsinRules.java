package dev.veldar.rescue;

import dev.veldar.power.PowerDef;

/**
 * The numbers of the Набат (docs/powers/iron_heart.md), read from the params of the power's file (tocsin.json) at every
 * use, so a /reload changes them; the defaults are the documented ones. Ticks are ticks, health is health points (a heart
 * is 2), the radius is in blocks.
 * <ul>
 * <li>debtCap: the most the debt grows to (40); forgive: what a rescue forgives of it (20);</li>
 * <li>edgeTicks: the term on the edge (8 s); pvpEdgeTicks: when the lethal hit came from a player (4 s);</li>
 * <li>rescueHealth and pvpRescueHealth: the health a rescue stands the player up with (6; 4 in PvP);</li>
 * <li>rescueRadius and rescueTicks: how near and how long the rescuer crouches (3 blocks, 2 s);</li>
 * <li>recoverMargin: the health above debt + this ends the edge (4); floor: the health a recovery, a leave and a login
 * after a crash keep at least (4);</li>
 * <li>slow: the fraction of the speed taken on the edge (0.3); bellTicks: the bell and the ring (2 s);</li>
 * <li>lodgeTicks and lodgeCut: «Долг Ложа», 10 minutes and 4 health points (2 hearts) off the maximum.</li>
 * </ul>
 */
record TocsinRules(float debtCap, float forgive, int edgeTicks, int pvpEdgeTicks, float rescueHealth, float pvpRescueHealth, double rescueRadius,
		int rescueTicks, float recoverMargin, float floor, double slow, int bellTicks, int lodgeTicks, int lodgeCut) {
	static TocsinRules of(PowerDef def) {
		return new TocsinRules(def.param("debt_cap", 40F), def.param("forgive", 20F), Math.round(def.param("edge_ticks", 160F)),
			Math.round(def.param("pvp_edge_ticks", 80F)), def.param("rescue_health", 6F), def.param("pvp_rescue_health", 4F),
			def.param("rescue_radius", 3F), Math.round(def.param("rescue_ticks", 40F)), def.param("recover_margin", 4F),
			def.param("floor", 4F), exact(def.param("slow", 0.3F)), Math.max(1, Math.round(def.param("bell_ticks", 40F))),
			Math.round(def.param("lodge_ticks", 12000F)), Math.round(def.param("lodge_cut", 4F)));
	}

	// The file's 0.3 is a float; as a double it would read 0.30000001192092896
	private static double exact(float value) {
		return Double.parseDouble(Float.toString(value));
	}
}
