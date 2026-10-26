package dev.veldar.hud;

import java.util.ArrayList;
import java.util.List;

import org.jspecify.annotations.Nullable;

/**
 * Where the rows of 16 px icons round the hotbar go, as pure functions of the GUI size and of what the flask covers (0.2.5): the
 * armor cooldown row on the right, the signs row on the left. Positions as {x, y}; the icons that draw them are the client's.
 */
public final class HudRows {
	public static final int SIZE = 16;
	public static final int STEP = 18;
	public static final int MARGIN = 2;
	public static final int BOTTOM = 19;
	// The armor row starts this far right of the centre, the signs row this far left of it
	public static final int ARMOR_START = 124;
	public static final int SIGN_START = 148;
	public static final int SIGN_MAX = 6;

	private HudRows() {
	}

	/**
	 * The places of count armor icons: from the centre + 124 on the hotbar's item line, 18 px apart to the right. An icon that would
	 * pass the right edge or touch what the flask covers starts the next row, 18 px higher; a first icon that touches it lifts the
	 * row until it is clear: with the flask in its corner 2 icons to a row at a GUI 427 wide, 3 at 480, and at 320 the row lifts to
	 * H - 55.
	 */
	public static List<int[]> armor(int count, int guiWidth, int guiHeight, @Nullable List<HudRect> blocked) {
		int startX = guiWidth / 2 + ARMOR_START;
		int x = startX;
		int y = guiHeight - BOTTOM;
		List<int[]> out = new ArrayList<>(count);
		for (int i = 0; i < count; i++) {
			while (true) {
				boolean first = x == startX;
				if (!first && x + SIZE > guiWidth - MARGIN) {
					x = startX;
					y -= STEP;
				} else if (blocked != null && HudRect.meetsAny(blocked, x, y, SIZE, SIZE)) {
					if (!first) x = startX;
					y -= STEP;
				} else {
					break;
				}
			}
			out.add(new int[] {x, y});
			x += STEP;
		}
		return out;
	}

	/**
	 * The places of the first six signs. The row runs left from the centre - 148 on the hotbar's item line, 18 px apart; a sign whose
	 * place would be left of the edge (2 px) or on what the flask covers starts the next row, 18 px up, at the first place again, so a
	 * flask in the bottom left corner pushes the row up rather than being covered.
	 */
	public static List<int[]> signs(int count, int guiWidth, int guiHeight, @Nullable List<HudRect> blocked) {
		int startX = guiWidth / 2 - SIGN_START;
		int x = startX;
		int y = guiHeight - BOTTOM;
		List<int[]> out = new ArrayList<>();
		for (int i = 0; i < Math.min(SIGN_MAX, count); i++) {
			while (true) {
				if (x < MARGIN || (blocked != null && HudRect.meetsAny(blocked, x, y, SIZE, SIZE))) {
					x = startX;
					y -= STEP;
					if (y < -SIZE) break;
				} else {
					break;
				}
			}
			out.add(new int[] {x, y});
			x -= STEP;
		}
		return out;
	}

	// The pixels of the border of a 16x16 sign: the ring of its time
	public static int perimeter() {
		return 4 * (SIZE - 1);
	}

	/**
	 * The i-th pixel of the ring, clockwise from the top middle: along the top edge to the right corner, down the right edge,
	 * back along the bottom edge, up the left edge and along the top edge to the middle again.
	 */
	public static int[] ringPixel(int i) {
		int side = SIZE - 1;
		int half = SIZE / 2;
		int n = Math.floorMod(i + half, 4 * side);
		if (n < side) return new int[] {n, 0};
		if (n < 2 * side) return new int[] {side, n - side};
		if (n < 3 * side) return new int[] {side - (n - 2 * side), side};
		return new int[] {0, side - (n - 3 * side)};
	}
}
