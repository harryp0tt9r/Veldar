package dev.veldar.petrel;

import java.util.Map;

import dev.veldar.power.PowerDef;
import dev.veldar.power.PowerKind;
import dev.veldar.power.Powers;

/**
 * The numbers of the Торная дорога (docs/powers/storm_petrel.md «Ступень 1»), read from the params of the power's file
 * (beaten_path.json) at every use, so a /reload changes them; the defaults are the documented ones. Bonuses are fractions
 * (0.30 is +30%), times in ticks.
 * <ul>
 * <li>step and cap: +5% for each count of the best cell, at most +30%; countMax: the highest count of a cell (6, at most 7:
 * the count lives in three bits of the stored value);</li>
 * <li>passTicks: a cell counts at most once in this many ticks (200, ten seconds); decayTicks: a cell loses one count after
 * this many ticks without a pass (36000, thirty minutes); cells: how many cells one pair of leggings remembers (8000);</li>
 * <li>rampTicks: the bonus moves from 0 to the cap in this many ticks (20), linear;</li>
 * <li>sparkFrom: the least count of a cell that sparks when entered (5);</li>
 * <li>runBlocks: the road is paid for only by a player who walked at least this far over the second (1 block, the path he
 * took and not the net distance); 0 pays standing too.</li>
 * </ul>
 * The free part (up to +10%) is the core's own number: DripService.ROAD_FREE_BONUS.
 */
public record BeatenPathRules(double step, double cap, int countMax, int passTicks, int decayTicks, int cells, int rampTicks, int sparkFrom,
		double runBlocks) {
	// The count is kept in three bits of a cell's value
	static final int MAX_COUNT = 7;

	public static BeatenPathRules of(PowerDef def) {
		return new BeatenPathRules(Math.max(0.0, exact(def, "step", 0.05F)), Math.max(0.0, exact(def, "cap", 0.30F)),
			Math.max(1, Math.min(MAX_COUNT, Math.round(def.param("count_max", 6F)))), Math.max(0, Math.round(def.param("pass_ticks", 200F))),
			Math.max(1, Math.round(def.param("decay_ticks", 36000F))), Math.max(1, Math.round(def.param("cells", 8000F))),
			Math.max(1, Math.round(def.param("ramp_ticks", 20F))), Math.max(1, Math.round(def.param("spark_from", 5F))),
			Math.max(0.0, exact(def, "run_blocks", 1F)));
	}

	// The numbers of the power in the table now; the documented ones when the table has no file for it
	public static BeatenPathRules current() {
		return of(Powers.def(BeatenPath.POWER).orElseGet(() -> new PowerDef(BeatenPath.POWER, PowerKind.PASSIVE, Map.of())));
	}

	// The file's 0.05 is a float; as a double it would read 0.05000000074505806 and a count of 2 would pass +10%
	private static double exact(PowerDef def, String key, float fallback) {
		return Double.parseDouble(Float.toString(def.param(key, fallback)));
	}

	// The bonus a cell of this count gives: step per count, at most the cap
	public double bonus(int count) {
		return Math.min(cap, step * count);
	}
}
