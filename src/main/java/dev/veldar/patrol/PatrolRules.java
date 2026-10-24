package dev.veldar.patrol;

import dev.veldar.net.PatrolMarksPayload;
import dev.veldar.power.PowerDef;

/**
 * The numbers of the Обход and of the Право караула (docs/powers/night_hag.md), read from the params of the power's file
 * (patrol.json) at every use, so a /reload changes them; the defaults are the documented ones. Times are ticks, distances
 * blocks.
 * <ul>
 * <li>ticks: how long a session shows its marks (120 = 6 s); radius and vertical: the reach round the presser, horizontally
 * and up and down (24 and 12); maxMarks: the most enemy marks (12; held under the payload's cap so the Warden still has its place,
 * whatever the file says); friendRadius: how far from the presser a player becomes a
 * viewer at the press (16); refreshTicks: how often the marks are looked for again (5);</li>
 * <li>guardRadius: how far from the sleeper a guard of the Право караула may stand (24).</li>
 * </ul>
 */
record PatrolRules(int ticks, double radius, double vertical, int maxMarks, double friendRadius, int refreshTicks, double guardRadius) {
	static PatrolRules of(PowerDef def) {
		return new PatrolRules(Math.max(1, Math.round(def.param("ticks", 120F))), def.param("radius", 24F), def.param("vertical", 12F),
			Math.clamp(Math.round(def.param("max_marks", 12F)), 0, PatrolMarksPayload.MAX_MARKS - 1), def.param("friend_radius", 16F), Math.max(1, Math.round(def.param("refresh_ticks", 5F))),
			def.param("guard_radius", 24F));
	}
}
