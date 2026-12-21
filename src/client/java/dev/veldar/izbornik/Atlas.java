package dev.veldar.izbornik;

/** Hand-set coordinates in a single plane. Tabs are camera positions, never page boundaries. */
final class Atlas {
	record Point(int x, int y) {}
	private static final Point[] FOCUS = {
		new Point(215, 119), new Point(-206, -137), new Point(215, -46),
		new Point(527, 164), new Point(-95, -57)
	};

	static Point focus(int tab) { return FOCUS[tab]; }

	static Point at(int id) {
		return switch (id) {
			case 17 -> new Point(77, 61);
			case 18 -> new Point(80, 120);
			case 0 -> new Point(145, 61);
			case 1 -> new Point(147, 115);
			case 2 -> new Point(126, 168);
			case 3 -> new Point(204, 168);
			case 16 -> new Point(217, 108);
			case 6 -> new Point(306, 0);
			case 7 -> new Point(282, 62);
			case 8 -> new Point(283, 166);
			case 9 -> new Point(346, 112);
			case 10 -> new Point(419, 162);
			case 21 -> new Point(355, 174);
			case 37 -> new Point(410, 114);

			case 19 -> new Point(77, -105);
			case 20 -> new Point(77, -1);
			case 11 -> new Point(152, -105);
			case 12 -> new Point(123, -55);
			case 13 -> new Point(152, -1);
			case 14 -> new Point(228, -105);
			case 15 -> new Point(226, -1);
			case 25 -> new Point(255, -55);
			case 35 -> new Point(339, -105);
			case 36 -> new Point(339, -53);
			case 30 -> new Point(350, 61);

			case 50 -> new Point(489, 147);
			case 51 -> new Point(562, 158);
			case 52 -> new Point(555, 41);
			case 53 -> new Point(493, 4);
			case 54 -> new Point(431, 57);
			case 55 -> new Point(445, -18);
			case 56 -> new Point(634, 8);
			case 57 -> new Point(645, 71);
			case 58 -> new Point(513, -52);
			case 60 -> new Point(638, 115);
			case 70 -> new Point(630, 215);
			case 74 -> new Point(534, 216);
			case 76 -> new Point(700, 157);

			case 110 -> new Point(-185, -57);
			case 111 -> new Point(-106, -108);
			case 112 -> new Point(-24, -96);
			case 113 -> new Point(-95, -9);
			case 114 -> new Point(-8, -14);
			case Journal.MEMORY -> new Point(-206, -137);
			default -> throw new IllegalArgumentException("Unmapped knowledge " + id);
		};
	}

	private Atlas() {}
}
