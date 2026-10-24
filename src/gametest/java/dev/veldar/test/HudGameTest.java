package dev.veldar.test;

import net.minecraft.gametest.framework.GameTestHelper;

import net.fabricmc.fabric.api.gametest.v1.GameTest;

/**
 * The rules of the flask that need no picture (0.2.5; HudPureChecks, which the client test runs again beside the real ones): the
 * table of the glass by area, the percent, the settings, the places of the flask, the armor icons and the signs, and the numbers of
 * the design for them. One test for each rule, so a failure names it.
 */
public class HudGameTest {
	private static void run(GameTestHelper helper, Runnable body) {
		try {
			body.run();
		} catch (AssertionError e) {
			helper.fail(e.getMessage());
		}
		helper.succeed();
	}

	/** The glass of the shipped sprite: the area table is monotonic, the level is by area, the marks of the design are on their rows. */
	@GameTest
	public void theGlassTableIsMonotonicAndByArea(GameTestHelper helper) {
		run(helper, () -> HudPureChecks.table(HudPureChecks.shippedShape()));
	}

	/** The number: the floor, never 0% above zero and never 100% before full; the units and off modes. */
	@GameTest
	public void thePercentIsFlooredAndNeverLies(GameTestHelper helper) {
		run(helper, HudPureChecks::percent);
	}

	/** The settings parse key by key, a bad value is the default of its key, a missing or broken file is all defaults and never throws. */
	@GameTest
	public void settingsParseAndFallBack(GameTestHelper helper) {
		run(helper, HudPureChecks::config);
	}

	/** In every corner at every width the flask meets no vanilla widget, no armor icon and no sign; neither do the rows meet each other. */
	@GameTest
	public void nothingMeetsTheFlaskInAnyCorner(GameTestHelper helper) {
		run(helper, HudPureChecks::layouts);
	}

	/** The numbers of the design: the drop at W-20 and H-28, 2 icons at 427 and 3 at 480, the lift to H-55 at 320, the signs at the centre - 148. */
	@GameTest
	public void theRowsKeepTheNumbersOfTheDesign(GameTestHelper helper) {
		run(helper, HudPureChecks::numbers);
	}
}
