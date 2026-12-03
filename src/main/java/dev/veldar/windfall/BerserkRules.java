package dev.veldar.windfall;

import dev.veldar.power.PowerDef;

/**
 * The numbers of the Берсерк (docs/powers/windfall.md), read from the params of the power's file (berserk.json) at every use, so
 * a /reload changes them; the defaults are the documented ones.
 * <ul>
 * <li>ticks: how long the rage lasts (200 = 10 s);</li>
 * <li>attackSpeed: the share the attack speed grows by while the axe is in the hand (0.25, ADD_MULTIPLIED_TOTAL);</li>
 * <li>damageBonus: the share a blow of the axe does more to an enemy mob (0.30);</li>
 * <li>damageTaken: the share every hit of a mob, its projectile or an explosion does more to the raging player (0.40).</li>
 * </ul>
 */
record BerserkRules(int ticks, double attackSpeed, double damageBonus, double damageTaken) {
	static BerserkRules of(PowerDef def) {
		return new BerserkRules(Math.max(1, Math.round(def.param("ticks", 200F))), Math.max(0F, def.param("attack_speed", 0.25F)),
			Math.max(0F, def.param("damage_bonus", 0.3F)), Math.max(0F, def.param("damage_taken", 0.4F)));
	}
}
