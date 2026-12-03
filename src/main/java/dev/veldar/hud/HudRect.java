package dev.veldar.hud;

import java.util.List;

/** An axis-aligned rectangle of GUI pixels: x and y of the top left corner, width and height. */
public record HudRect(int x, int y, int w, int h) {
	public int right() {
		return x + w;
	}

	public int bottom() {
		return y + h;
	}

	public boolean intersects(HudRect other) {
		return x < other.right() && other.x < right() && y < other.bottom() && other.y < bottom();
	}

	public boolean intersects(int ox, int oy, int ow, int oh) {
		return x < ox + ow && ox < right() && y < oy + oh && oy < bottom();
	}

	// Whether the rectangle at (ox, oy) of this size meets any of the rectangles
	public static boolean meetsAny(List<HudRect> rects, int ox, int oy, int ow, int oh) {
		for (HudRect rect : rects) {
			if (rect.intersects(ox, oy, ow, oh)) return true;
		}
		return false;
	}

	// The smallest rectangle that holds both
	public HudRect union(HudRect other) {
		int left = Math.min(x, other.x);
		int top = Math.min(y, other.y);
		return new HudRect(left, top, Math.max(right(), other.right()) - left, Math.max(bottom(), other.bottom()) - top);
	}
}
