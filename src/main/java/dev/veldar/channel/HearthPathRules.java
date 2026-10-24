package dev.veldar.channel;

import dev.veldar.power.PowerDef;

/**
 * The numbers of «К огню» (docs/powers/lodestar.md), read from the params of the power's file (hearth_path.json) at every
 * use, so a /reload changes them; the defaults are the documented ones. duration: how long the channel runs (50 ticks, 2.5
 * s); columnAt: the tick of the channel from which the light column stands at the Hearth (10: two seconds before the
 * arrival); columnHeight: its height in blocks (12). The price and the cooldown are the grant's.
 */
record HearthPathRules(int duration, int columnAt, int columnHeight) {
	static HearthPathRules of(PowerDef def) {
		return new HearthPathRules(Math.max(1, Math.round(def.param("duration", 50F))), Math.max(0, Math.round(def.param("column_at", 10F))),
			Math.max(1, Math.round(def.param("column_height", 12F))));
	}
}
