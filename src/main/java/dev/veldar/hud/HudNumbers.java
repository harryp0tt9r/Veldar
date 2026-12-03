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

	/**
	 * The Ether as it is written (docs/MANA_CORE.md «Шкала»): rounded down to a tenth, so the flask never promises more than there is
	 * (14.98 is «14.9»), a whole number without the fraction («15»), the point always a point; 5 hundredths are «0».
	 */
	public static String ether(int centi) {
		int tenths = Math.max(0, centi) / 10;
		return tenths % 10 == 0 ? Integer.toString(tenths / 10) : (tenths / 10) + "." + (tenths % 10);
	}

	/** The reserve: always whole, rounded down. */
	public static String reserve(int maxCenti) {
		return Integer.toString(Math.max(0, maxCenti) / 100);
	}

	// The number beside the flask in a mode: «36%», «14.6/49», «36/49», nothing for off
	public static String text(HudConfig.Text mode, int centi, int maxCenti) {
		return switch (mode) {
			case PERCENT -> percent(centi, maxCenti) + "%";
			case UNITS -> ether(centi) + "/" + reserve(maxCenti);
			case OFF -> "";
		};
	}
}
