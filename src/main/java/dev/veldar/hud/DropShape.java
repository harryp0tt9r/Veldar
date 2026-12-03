package dev.veldar.hud;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BiPredicate;


/**
 * The glass of the flask as the client knows it: the interior mask of the sprite (textures/gui/sprites/mana/drop_mask.png,
 * opaque where there is glass) and, built from it, the one table that places the fill row and every mark. The level is by
 * AREA, not by height: half the Ether is half the glass, and the drop is narrow at the top, so it is not half the rows
 * (docs/MANA_CORE.md, «HUD: флакон»). Rows are counted from the bottom: row count r means the lowest r rows are full.
 * Immutable; the client builds one per resource reload from the mask sprite (DropShapeLoader) and keeps it in get(), or a test builds
 * one from a predicate. Pure: no game class in it.
 */
public final class DropShape {
	// The frame round the interior: one pixel of rim, one of outline
	public static final int BORDER = 2;

	private final int width;
	private final int height;
	// Per row from the TOP: the first glass column and one past the last (equal when the row has none)
	private final int[] left;
	private final int[] right;
	// area[r]: glass pixels in the lowest r rows, r = 0..height
	private final int[] area;
	private final List<int[]> outline;

	private static volatile DropShape loaded = fromMask(14, 22, (x, y) -> true);

	private DropShape(int width, int height, int[] left, int[] right) {
		this.width = width;
		this.height = height;
		this.left = left;
		this.right = right;
		this.area = new int[height + 1];
		for (int r = 1; r <= height; r++) {
			int row = height - r;
			area[r] = area[r - 1] + (right[row] - left[row]);
		}
		this.outline = outlinePixels();
	}

	/** The shape of a mask given as a predicate over (x, y) of the interior box. */
	public static DropShape fromMask(int width, int height, BiPredicate<Integer, Integer> glass) {
		int[] left = new int[height];
		int[] right = new int[height];
		for (int y = 0; y < height; y++) {
			int first = -1;
			int last = -1;
			for (int x = 0; x < width; x++) {
				if (glass.test(x, y)) {
					if (first < 0) first = x;
					last = x;
				}
			}
			left[y] = first < 0 ? 0 : first;
			right[y] = first < 0 ? 0 : last + 1;
		}
		return new DropShape(width, height, left, right);
	}

	public static DropShape get() {
		return loaded;
	}

	public static void set(DropShape shape) {
		loaded = shape;
	}

	public int width() {
		return width;
	}

	public int height() {
		return height;
	}

	// The glass of the row counted from the top: its first column and one past its last, in the interior box
	public int left(int rowFromTop) {
		return left[rowFromTop];
	}

	public int right(int rowFromTop) {
		return right[rowFromTop];
	}

	// Glass pixels of the whole drop
	public int total() {
		return area[height];
	}

	// Glass pixels in the lowest rows
	public int area(int rows) {
		return area[Math.max(0, Math.min(height, rows))];
	}

	/**
	 * How many rows from the bottom are full for this share of the glass (0 to 1): the fewest rows whose area reaches the share,
	 * so the flask never shows less than it holds. A share above 0 is at least one row and below 1 at most height - 1, so the
	 * flask never looks empty or full when it is not.
	 */
	public int rows(double share) {
		if (share <= 0.0) return 0;
		if (share >= 1.0) return height;
		double target = share * total() - 1.0E-9;
		int rows = 0;
		while (rows < height && area[rows] < target) rows++;
		return Math.max(1, Math.min(height - 1, rows));
	}

	// The row from the top that is the surface of a fill of this many rows
	public int surfaceRow(int rows) {
		return height - Math.max(1, rows);
	}

	/**
	 * The pixels of the outline of the frame (the ring round the rim), in frame coordinates, as {x, y}: the same shape the
	 * generator draws, so the red flash of a refusal can paint exactly the outline.
	 */
	public List<int[]> outline() {
		return outline;
	}

	private List<int[]> outlinePixels() {
		int fw = width + 2 * BORDER;
		int fh = height + 2 * BORDER;
		boolean[][] inner = new boolean[fh][fw];
		for (int y = 0; y < height; y++) {
			for (int x = left[y]; x < right[y]; x++) inner[y + BORDER][x + BORDER] = true;
		}
		boolean[][] rim = grow(inner, fw, fh, inner, null);
		boolean[][] outer = grow(inner, fw, fh, inner, rim);
		List<int[]> out = new ArrayList<>();
		for (int y = 0; y < fh; y++) {
			for (int x = 0; x < fw; x++) {
				if (outer[y][x]) out.add(new int[] {x, y});
			}
		}
		return List.copyOf(out);
	}

	// The pixels next to the shape (a, and b if given) that are not in it: one ring outward, eight neighbours
	private static boolean[][] grow(boolean[][] a, int fw, int fh, boolean[][] skipA, boolean[][] b) {
		boolean[][] shape = new boolean[fh][fw];
		for (int y = 0; y < fh; y++) {
			for (int x = 0; x < fw; x++) shape[y][x] = a[y][x] || (b != null && b[y][x]);
		}
		boolean[][] ring = new boolean[fh][fw];
		for (int y = 0; y < fh; y++) {
			for (int x = 0; x < fw; x++) {
				if (shape[y][x]) continue;
				for (int dy = -1; dy <= 1 && !ring[y][x]; dy++) {
					for (int dx = -1; dx <= 1; dx++) {
						int nx = x + dx;
						int ny = y + dy;
						if (nx >= 0 && ny >= 0 && nx < fw && ny < fh && shape[ny][nx]) {
							ring[y][x] = true;
							break;
						}
					}
				}
			}
		}
		return ring;
	}
}
