package dev.veldar.izbornik;

import java.util.ArrayList;
import java.util.List;

import dev.veldar.Veldar;
import net.minecraft.resources.Identifier;

/** The same solid parts drive the baked item and the articulated reader. Units are half a model pixel.
 *  X goes from hinge to fore-edge, Y down the page and Z up through the closed book. */
final class BookShape {
	enum Part { BACK, SPINE, FRONT }
	enum Material {
		LEATHER(0, 0), EDGE(32, 0), STEEL(40, 0), CAP(48, 0), OPAL(56, 0), CUT(0, 32), PAPER(32, 32);
		final int u, v;
		Material(int u, int v) { this.u = u; this.v = v; }
	}

	static final Identifier SKY = Veldar.id("textures/item/izbornik_sky.png");
	static final float PAGE_MARGIN = 1.25f;
	static final float SKY_RADIUS = .29f;

	// Fade outwards without stretching the stars or snapping the leading edge to texels.
	static int skyAlpha(float open, float distance) {
		float t = Math.clamp((open - .12f - .35f * distance) / .53f, 0, 1);
		return Math.round(255 * t * t * (3 - 2 * t));
	}

	record Box(Part part, Material material, int x, int y, int z, int w, int h, int d) {}
	static final List<Box> PARTS = make();

	private static List<Box> make() {
		var parts = new ArrayList<Box>();
		parts.add(new Box(Part.BACK, Material.LEATHER, 0, 0, 0, 26, 32, 1));
		parts.add(new Box(Part.BACK, Material.PAPER, 0, 1, 1, 25, 30, 3));
		parts.add(new Box(Part.SPINE, Material.LEATHER, -2, 0, 0, 2, 32, 8));
		for (int y : new int[]{4, 15, 26}) {
			parts.add(new Box(Part.SPINE, Material.STEEL, -3, y, 0, 1, 2, 8));
			parts.add(new Box(Part.BACK, Material.STEEL, -3, y, -1, 4, 2, 1));
			parts.add(new Box(Part.FRONT, Material.STEEL, -3, y, 8, 4, 2, 1));
		}
		parts.add(new Box(Part.FRONT, Material.PAPER, 0, 1, 4, 25, 30, 3));
		parts.add(new Box(Part.FRONT, Material.LEATHER, 0, 0, 7, 26, 32, 1));
		for (int x : new int[]{2, 23}) parts.add(new Box(Part.FRONT, Material.STEEL, x, 4, 8, 2, 24, 1));
		for (int y : new int[]{1, 29}) {
			for (int x : new int[]{5, 11, 17}) parts.add(new Box(Part.FRONT, Material.STEEL, x, y, 8, Math.min(6, 22-x), 2, 1));
		}
		for (int x : new int[]{1, 22}) for (int y : new int[]{0, 28}) {
			parts.add(new Box(Part.FRONT, Material.CAP, x, y, 8, 4, 4, 2));
		}
		// Stepped diamond bezel with a raised prong at each cardinal point.
		parts.add(new Box(Part.FRONT, Material.EDGE, 10, 13, 8, 7, 6, 1));
		for (int sign : new int[]{-1, 1}) {
			parts.add(new Box(Part.FRONT, Material.STEEL, 13 + sign * 3, 14, 9, 1, 4, 1));
			parts.add(new Box(Part.FRONT, Material.STEEL, 12, sign < 0 ? 12 : 19, 9, 3, 1, 1));
			for (int y : new int[]{13, 18}) parts.add(new Box(Part.FRONT, Material.CAP, 13 + sign * 2, y, 9, 1, 1, 1));
			parts.add(new Box(Part.FRONT, Material.CAP, sign < 0 ? 8 : 17, 15, 8, 2, 2, 1));
			parts.add(new Box(Part.FRONT, Material.CAP, 13, sign < 0 ? 10 : 20, 8, 1, 2, 1));
		}
		parts.add(new Box(Part.FRONT, Material.OPAL, 11, 14, 9, 5, 4, 1));
		return List.copyOf(parts);
	}
}
