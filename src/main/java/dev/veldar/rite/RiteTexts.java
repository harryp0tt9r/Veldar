package dev.veldar.rite;

import java.util.List;

import net.minecraft.network.chat.Component;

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

	public static final String SPIRE_NAME = "veldar.rite.spire.name";
	public static final String SPIRE_PLAN = "veldar.rite.spire.plan";
	public static final String SPIRE_CANDLE = "veldar.rite.spire.candle";
	public static final String SPIRE_OFFERING = "veldar.rite.spire.offering";

	public static final String WELL_PLAN = "veldar.rite.well.plan";
	public static final String PIT_PLAN = "veldar.rite.pit.plan";
	public static final String WELL_TOPS = "veldar.rite.well.tops";
	public static final String OPEN_SKY = "veldar.rite.open_sky";
	public static final String BELOW_Y = "veldar.rite.below_y";
	public static final String MAX_LIGHT = "veldar.rite.max_light";
	public static final String WATER_REQUIRED = "veldar.rite.well.source";
	public static final String CATALYST_REQUIRED = "veldar.rite.pit.catalyst";
	public static final String RING_REQUIRED = "veldar.rite.ring.required";
	public static final String WELL_OFFERING = "veldar.rite.well.offering";
	public static final String PIT_OFFERING = "veldar.rite.pit.offering";
	public static final String NAMED_COUNTDOWN = "veldar.rite.named_countdown";
	public static final String COMPLETED = "veldar.rite.completed";
	public static final String WELL_NAME = "veldar.rite.well.name";
	public static final String PIT_NAME = "veldar.rite.pit.name";

	public static final List<String> KEYS = List.of(PLAN_HEADER, PLAN_CENTRE, PLAN_PILLARS, PLAN_TOPPERS, MISSING_CENTRE, MISSING_PILLAR,
		MISSING_TOPPER, CORNER_NE, CORNER_SE, CORNER_SW, CORNER_NW, CORNER_OTHER, COUNTDOWN,
		WELL_PLAN, PIT_PLAN, WELL_TOPS, OPEN_SKY, BELOW_Y, MAX_LIGHT, WATER_REQUIRED, CATALYST_REQUIRED, RING_REQUIRED,
		WELL_OFFERING, PIT_OFFERING, NAMED_COUNTDOWN, COMPLETED, WELL_NAME, PIT_NAME, SPIRE_NAME, SPIRE_PLAN, SPIRE_CANDLE, SPIRE_OFFERING);

	public static Component name(EtherRite rite) {
		return Component.translatable(rite.pattern().spire().isPresent() ? SPIRE_NAME : rite.pattern().waterSource() ? WELL_NAME : PIT_NAME);
	}

	private RiteTexts() {
	}
}
