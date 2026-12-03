package dev.veldar.rite;

import java.util.List;

/** Lang keys of the Ether rites (veldar.rite.*), the Зарубка of the first one and the names of the crystals of its pillar. */
public final class RiteTexts {
	// Chat, to the player who clicked the campfire: the plan of the structure (the refusals of the click are the REFUSE cue)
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
	// The hold: the countdown on the action bar (the start, the break and the end are sounds)
	public static final String COUNTDOWN = "veldar.rite.countdown";

	public static final List<String> KEYS = List.of(PLAN_HEADER, PLAN_CENTRE, PLAN_PILLARS, PLAN_TOPPERS, MISSING_CENTRE, MISSING_PILLAR,
		MISSING_TOPPER, CORNER_NE, CORNER_SE, CORNER_SW, CORNER_NW, CORNER_OTHER, COUNTDOWN);

	private RiteTexts() {
	}
}
