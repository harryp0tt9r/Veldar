package dev.veldar.rite;

import java.util.List;

/** Lang keys of the Ether rites (veldar.rite.*), the Зарубка of the first one and the names of the crystals of its pillar. */
public final class RiteTexts {
	// Chat, to the player who clicked the campfire
	public static final String DONE_ALREADY = "veldar.rite.done_already";
	public static final String BUSY = "veldar.rite.busy";
	public static final String OUTSIDE = "veldar.rite.outside";
	public static final String PLAN_HEADER = "veldar.rite.plan.header";
	public static final String PLAN_CENTRE = "veldar.rite.plan.centre";
	public static final String PLAN_PILLARS = "veldar.rite.plan.pillars";
	public static final String PLAN_TOPPERS = "veldar.rite.plan.toppers";
	public static final String MISSING_CENTRE = "veldar.rite.missing.centre";
	public static final String MISSING_PILLAR = "veldar.rite.missing.pillar";
	public static final String MISSING_TOPPER = "veldar.rite.missing.topper";
	public static final String CORNER_NE = "veldar.rite.corner.ne";
	public static final String CORNER_SE = "veldar.rite.corner.se";
	public static final String CORNER_SW = "veldar.rite.corner.sw";
	public static final String CORNER_NW = "veldar.rite.corner.nw";
	public static final String CORNER_OTHER = "veldar.rite.corner.other";
	// The hold: the start line, the countdown on the action bar, the end by a break (with the reason) and by success
	public static final String START = "veldar.rite.start";
	public static final String COUNTDOWN = "veldar.rite.countdown";
	public static final String BROKEN = "veldar.rite.broken";
	public static final String BROKEN_MOVED = "veldar.rite.broken.moved";
	public static final String BROKEN_DAMAGE = "veldar.rite.broken.damage";
	public static final String BROKEN_STRUCTURE = "veldar.rite.broken.structure";
	public static final String BROKEN_WORLD = "veldar.rite.broken.world";
	public static final String DONE = "veldar.rite.done";

	public static final List<String> KEYS = List.of(DONE_ALREADY, BUSY, OUTSIDE, PLAN_HEADER, PLAN_CENTRE, PLAN_PILLARS, PLAN_TOPPERS, MISSING_CENTRE,
		MISSING_PILLAR, MISSING_TOPPER, CORNER_NE, CORNER_SE, CORNER_SW, CORNER_NW, CORNER_OTHER, START, COUNTDOWN, BROKEN, BROKEN_MOVED,
		BROKEN_DAMAGE, BROKEN_STRUCTURE, BROKEN_WORLD, DONE);

	private RiteTexts() {
	}
}
