package dev.veldar.hud;

import java.util.List;

/**
 * Where the flask and its number go on a screen, as pure functions of the GUI size, the settings, the scale and the player's
 * main hand (docs/dev/MANA_CORE.md, «HUD: drop gauge», Geometry). Nothing here touches the game, so the tests can walk every
 * corner at every width.
 * <p>
 * The drop is 18x26 (glass 14x22) times the scale, 2 px from the corner's two edges. The number goes beside it, on the screen's
 * inner side: left of the drop in the right corners, right of it in the left ones, its top level with the drop's. It keeps a
 * gap from the drop of 4 px, or less (down to 1) when the vanilla widgets would otherwise be touched; when even that does not
 * clear them (a narrow screen, a left-hander's off-hand slot) it goes above the drop, below it in the top corners. The footprint
 * is the drop with the number's zone for the longest number of the mode, so the other rows (armor cooldowns, the signs) go
 * round it whatever the Ether is.
 * <p>
 * The vanilla widgets are the hotbar, the off-hand slot and the attack indicator of the hotbar mode, on the side of the
 * main hand (checked against the Hud bytecode in the design: the hotbar at the centre - 91 and H - 22, 182x22; the slot at the
 * centre - 120 (+ 91 for a left-hander) and H - 23; the indicator at the centre + 97 (- 113) and H - 20, 18x18).
 */
public final class ManaHudLayout {
	public static final int DROP_W = 18;
	public static final int DROP_H = 26;
	public static final int EDGE = 2;
	public static final int GAP = 4;
	// The line of text: 9 px (digits 7 rows with the outline round them)
	public static final int TEXT_H = 9;
	// The widest number of each mode in GUI pixels: the font's own width of «100%» and «99.9/100» (the reserve is 100 at most, the Ether has a tenth) (checked against the font in the
	// client test); the outline on the open side is inside it, the one after the last glyph hangs into the gap
	public static final int TEXT_PERCENT_W = 24;
	public static final int TEXT_UNITS_W = 44;

	/**
	 * Where the drop and the zone of its number are, the rectangles the other rows keep clear of (blocked) and the scale. Beside the
	 * drop the number's zone and the drop are one rectangle, the footprint of the design (46x26 for a percent in a right corner);
	 * above or below the drop they are two, so the empty corner of the L is free.
	 */
	public record Layout(HudRect drop, HudRect text, boolean rightAligned, int scale, List<HudRect> blocked) {
		public Layout {
			blocked = List.copyOf(blocked);
		}

		// The smallest rectangle that holds everything blocked
		public HudRect footprint() {
			HudRect all = blocked.getFirst();
			for (HudRect part : blocked) all = all.union(part);
			return all;
		}
	}

	private ManaHudLayout() {
	}

	/** The widest number of the mode, in GUI pixels at scale 1; 0 when there is no number. */
	public static int textWidth(HudConfig.Text mode) {
		return switch (mode) {
			case PERCENT -> TEXT_PERCENT_W;
			case UNITS -> TEXT_UNITS_W;
			case OFF -> 0;
		};
	}

	/** The vanilla widgets of the bottom of the screen that the flask keeps clear of, on the side of the main hand. */
	public static List<HudRect> vanilla(int guiWidth, int guiHeight, boolean leftHanded) {
		int cx = guiWidth / 2;
		HudRect hotbar = new HudRect(cx - 91, guiHeight - 22, 182, 22);
		HudRect offhand = leftHanded ? new HudRect(cx + 91, guiHeight - 23, 29, 24) : new HudRect(cx - 120, guiHeight - 23, 29, 24);
		HudRect attack = leftHanded ? new HudRect(cx - 113, guiHeight - 20, 18, 18) : new HudRect(cx + 97, guiHeight - 20, 18, 18);
		return List.of(hotbar, offhand, attack);
	}

	/**
	 * The layout for the longest number of the mode. effectsOffset is how far the top right corner is moved down under the
	 * effect icons (TOP_RIGHT only; see effectsOffset).
	 */
	public static Layout layout(int guiWidth, int guiHeight, HudConfig config, int scale, boolean leftHanded, int effectsOffset) {
		return layout(guiWidth, guiHeight, config, scale, leftHanded, effectsOffset, textWidth(config.text()));
	}

	/** The same for a number of this width in GUI pixels at scale 1 (the outline included). */
	public static Layout layout(int guiWidth, int guiHeight, HudConfig config, int scale, boolean leftHanded, int effectsOffset, int textWidth) {
		int s = Math.max(1, scale);
		HudConfig.Corner corner = config.corner();
		int dropW = DROP_W * s;
		int dropH = DROP_H * s;
		int x = corner.right() ? guiWidth - EDGE - dropW : EDGE;
		int y = corner.bottom() ? guiHeight - EDGE - dropH : (corner == HudConfig.Corner.TOP_RIGHT ? 3 + effectsOffset : 3);
		x = clamp(x + config.offsetX(), 0, Math.max(0, guiWidth - dropW));
		y = clamp(y + config.offsetY(), 0, Math.max(0, guiHeight - dropH));
		HudRect drop = new HudRect(x, y, dropW, dropH);
		if (textWidth <= 0) return new Layout(drop, new HudRect(x, y, 0, 0), corner.right(), s, List.of(drop));

		int zoneW = textWidth * s;
		int zoneH = TEXT_H * s;
		List<HudRect> vanilla = vanilla(guiWidth, guiHeight, leftHanded);
		// Beside the drop: the gap from 4 down to 1 (scaled), the first that clears the vanilla widgets
		for (int gap = GAP; gap >= 1; gap--) {
			int zoneX = corner.right() ? x - gap * s - zoneW : x + dropW + gap * s;
			HudRect zone = new HudRect(zoneX, y + dropH - zoneH, zoneW, zoneH);
			if (zone.x() >= 0 && zone.right() <= guiWidth && clear(zone, vanilla)) return new Layout(drop, zone, corner.right(), s, List.of(drop.union(zone)));
		}
		// Above the drop (below it in the top corners), aligned to its outer edge
		int zoneY = corner.bottom() ? y - zoneH : y + dropH;
		int zoneX = corner.right() ? x + dropW - zoneW : x;
		HudRect zone = new HudRect(clamp(zoneX, 0, Math.max(0, guiWidth - zoneW)), Math.max(0, zoneY), zoneW, zoneH);
		return new Layout(drop, zone, corner.right(), s, List.of(drop, zone));
	}

	private static boolean clear(HudRect zone, List<HudRect> rects) {
		for (HudRect rect : rects) {
			if (zone.intersects(rect)) return false;
		}
		return true;
	}

	private static int clamp(int value, int min, int max) {
		return Math.max(min, Math.min(max, value));
	}

	/** What the other rows keep clear of for the longest number of the mode. */
	public static List<HudRect> blocked(int guiWidth, int guiHeight, HudConfig config, int scale, boolean leftHanded, int effectsOffset) {
		return layout(guiWidth, guiHeight, config, scale, leftHanded, effectsOffset).blocked();
	}

	/** What is blocked at scale 1 with no effects and a right-hander: ManaHud.blocked(W, H, config). */
	public static List<HudRect> blocked(int guiWidth, int guiHeight, HudConfig config) {
		return blocked(guiWidth, guiHeight, config, 1, false, 0);
	}

	/** The footprint of the flask, the smallest rectangle that holds all of it: ManaHud.rect(W, H, config) of the design. */
	public static HudRect rect(int guiWidth, int guiHeight, HudConfig config) {
		return layout(guiWidth, guiHeight, config, 1, false, 0).footprint();
	}

	/**
	 * TOP_RIGHT sits under the effect icons: 25 px for the row of the good ones; vanilla draws the harmful ones in a row of their own
	 * at y = 27 whether or not good effects exist, so they take 51 either way.
	 */
	public static int effectsOffset(boolean beneficial, boolean harmful) {
		return harmful ? 51 : beneficial ? 25 : 0;
	}

	/**
	 * The scale of the drawing: the setting, or for auto 2 when the player's GUI scale is 1 and the window is at least 720
	 * pixels high (a tiny flask on a big screen), 1 otherwise.
	 */
	public static int resolveScale(HudConfig.Scale setting, int guiScale, int windowHeight) {
		return switch (setting) {
			case ONE -> 1;
			case TWO -> 2;
			case AUTO -> guiScale == 1 && windowHeight >= 720 ? 2 : 1;
		};
	}
}
