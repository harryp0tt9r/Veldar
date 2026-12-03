package dev.veldar.hud;

/** The numbers the flask writes: the percent as it is written, and the text of a mode. Pure. */
public final class HudNumbers {
	private HudNumbers() {
	}

	/**
	 * The percent as it is written: the floor, but never 0 while there is Ether and never 100 before the flask is full. The
	 * flask's own rows are another thing (DropShape.rows).
	 */
	public static int percent(int centi, int maxCenti) {
		if (maxCenti <= 0 || centi <= 0) return 0;
		if (centi >= maxCenti) return 100;
		return Math.max(1, Math.min(99, (int) ((long) centi * 100L / maxCenti)));
	}

	// The number beside the flask in a mode: «36%», «36/49», nothing for off
	public static String text(HudConfig.Text mode, int centi, int maxCenti) {
		return switch (mode) {
			case PERCENT -> percent(centi, maxCenti) + "%";
			case UNITS -> (centi / 100) + "/" + (maxCenti / 100);
			case OFF -> "";
		};
	}
}
