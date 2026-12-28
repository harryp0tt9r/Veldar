package dev.veldar.izbornik;

import org.joml.Matrix3x2f;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;

import static dev.veldar.izbornik.BookShape.*;

/** Orthographic projection of the item's hinged boxes. The desk animation uses ruled strips for its page curl. */
final class BookAnimation {
	private static final Identifier RUNES = Identifier.fromNamespaceAndPath("veldar", "textures/gui/izbornik/runes.png");
	private static final Identifier ATLAS = Identifier.fromNamespaceAndPath("veldar", "textures/item/izbornik.png");
	static final int OPEN = 23, CLOSE = 15;
	private static final int TURN = 16;
	private int ticks;
	private float opened = -1, closed = -1, turned = -1;
	private boolean backwards;
	private float closingFrom;

	void tick() {
		ticks++;
	}

	private float now() {
		return ticks + Minecraft.getInstance().getDeltaTracker().getGameTimeDeltaPartialTick(false);
	}

	void open() {
		opened = now();
		closed = turned = -1;
	}

	void turn(boolean backwards) {
		this.backwards = backwards;
		turned = Math.max(now(), opened + OPEN);
	}

	void cancelTurn() {
		turned = -1;
	}

	void close() {
		closed = now();
		closingFrom = opened < 0 ? 0 : fraction(closed - opened, OPEN);
	}

	boolean readable() {
		return opened >= 0 && closed < 0 && now() - opened >= OPEN;
	}

	float openingAge() {
		return Math.max(0, now() - opened - OPEN);
	}

	boolean turning() {
		return turned >= 0 && now() - turned < TURN;
	}

	float turnGlance() {
		if (!turning()) return 0;
		float lift = (float) Math.sin(Math.PI * fraction(now() - turned, TURN));
		return lift * lift;
	}

	boolean finished() {
		return closed >= 0 && now() - closed >= CLOSE;
	}

	float pose() {
		return closed < 0 ? fraction(now() - opened, OPEN) : closingFrom * (1-fraction(now() - closed, CLOSE));
	}

	boolean draw(GuiGraphicsExtractor graphics, int x, int y, int w, int h) {
		if (readable()) return false;
		// The camera sees the real book and the reader's skin during the transition.
		// Hidden HUD suppresses the vanilla hand pass, so keep a projected fallback there.
		var mc = Minecraft.getInstance();
		if (mc.gui.hud.isHidden()) render(graphics, x, y, w, h, false);
		return true;
	}

	void table(GuiGraphicsExtractor graphics, int x, int y, int w, int h) {
		render(graphics, x, y, w, h, true);
		if (turned < 0 || now() < turned) return;
		var pose = graphics.pose();
		pose.pushMatrix().translate(x+w*.5f, y+h*.5f).rotate(-.17f*.56f);
		float elapsed = now() - turned;
		pose.pushMatrix().scale(w / 145f, h / 86f);
		// Both motifs sit on the same paper. The compass settles first, then the ink runs down the page.
		int alpha = Math.round(255 * ease(fraction(elapsed - 8, 10)));
		if (alpha > 0) {
			graphics.blit(RenderPipelines.GUI_TEXTURED, RUNES, -61, -29, 0, 0, 52, 58, 112, 124, 224, 124, alpha << 24 | 0xffffff);
		}
		int rows = Math.round(58 * ease(fraction(elapsed - 11, 16)));
		if (rows > 0) {
			graphics.blit(RenderPipelines.GUI_TEXTURED, RUNES, 9, -29, 112, 0, 52, rows, 112, Math.round(rows*124f/58), 224, 124);
		}
		pose.popMatrix();
		deskPages(graphics, -w/2, -h/2, w, h);
		pose.popMatrix();
	}

	private static float fraction(float elapsed, int length) {
		return Math.clamp(elapsed / length, 0, 1);
	}

	private static float ease(float t) { return t*t*(3-2*t); }

	private void render(GuiGraphicsExtractor g, int x, int y, int w, int h, boolean table) {
		float t = pose();
		float a = ease(Math.clamp((t - .16f) / .84f, 0, 1));
		float tilt = table ? 1 - .44f*a : 1-a;
		float angle = (float) Math.PI*a;
		// The free corner rises above the footprint of the closed book. Ease the camera
		// back during the arc and follow the midpoint of the two covers.
		float swing = (float) Math.sin(angle);
		float lift = swing*tilt;
		float fit = .94f + .06f*a - .25f*lift - .04f*swing;
		float sx = w / 52f * fit;
		float sy = h / 32f * fit * (1-.22f*tilt);
		var pose = g.pose();
		pose.pushMatrix().translate(x+w*(.5f+.12f*a*a*swing), y+h*(.5f+.125f*lift)).rotate(-.17f*tilt).scale(sx, sy)
			.translate(-12*(1-a), -16);
		// The spine is behind both stacks of paper. Only the exterior of the closed cover shows its bands.
		float reveal = table ? 0 : a;
		drawPart(g, Part.SPINE, angle*.5f, tilt, table, reveal);
		drawPart(g, Part.BACK, 0, tilt, table, reveal);
		drawPart(g, Part.FRONT, angle, tilt, table, reveal);
		if (table && a > .65f) {
			int shadow = Math.round(110 * ease((a - .65f) / .35f));
			pose.pushMatrix().scale(.25f, 1);
			g.fill(-3, 1, 3, 31, (shadow / 3) << 24 | 0x734621);
			g.fill(-1, 1, 1, 31, shadow << 24 | 0x734621);
			pose.popMatrix();
		}
		pose.popMatrix();
	}

	private static void drawPart(GuiGraphicsExtractor g, Part part, float angle, float tilt, boolean table, float reveal) {
		float c = (float) Math.cos(angle), s = (float) Math.sin(angle);
		// Project the rotated x and z axes onto the screen. Y remains parallel to the hinge.
		float dx = c + .26f*tilt*s, dy = -.5f*tilt*s;
		float zx = -s + .26f*tilt*c, zy = -.5f*tilt*c;
		boolean reverse = dx < 0;
		for (int i = 0; i < PARTS.size(); i++) {
			Box b = PARTS.get(reverse ? PARTS.size()-1-i : i);
			if (b.part() != part) continue;
			if (b.x() < 0 && b.material() == Material.STEEL && (table || part == Part.BACK || reverse)) continue;
			float x = b.x()*dx + (b.z()-4)*zx, y = b.y() + b.x()*dy + (b.z()-4)*zy;
			float side = zx < 0 ? b.w() : 0;
			float top = reverse ? 0 : b.d();
			Material m = b.material();
			Material edge = m == Material.PAPER ? Material.CUT : m;
			// The inner seam is leather-bound. Only the outer edge exposes cut paper.
			Material sideMaterial = m == Material.PAPER && side == 0 ? Material.LEATHER : edge;
			face(g, sideMaterial, x+side*dx, y+side*dy, zx, zy, 0, 1, b.d(), b.h(), 0xffa6a9b4);
			face(g, edge, x, y+b.h(), dx, dy, zx, zy, b.w(), b.d(), 0xffd8cfcb);
			int shade = Math.round(255 - 84*(1-Math.abs(c)));
			float faceX = x + top*zx;
			float faceY = y + top*zy;
			boolean skyPage = !table && m == Material.PAPER && (part == Part.BACK || reverse);
			face(g, skyPage ? Material.LEATHER : m, faceX, faceY, dx, dy, 0, 1, b.w(), b.h(), 0xff000000 | shade*0x010101);
			if (skyPage && reveal > 0) drawSky(g, b, faceX, faceY, dx, dy, reverse, reveal);
		}
	}

	private static void drawSky(GuiGraphicsExtractor g, Box page, float x, float y, float dx, float dy,
			boolean reverse, float reveal) {
		int half = Math.round(128 * SKY_RADIUS);
		float width = page.w() - PAGE_MARGIN;
		float height = page.h() - 2 * PAGE_MARGIN;
		var pose = g.pose();
		if (reverse) {
			x += width * dx;
			y += width * dy;
			dx = -dx;
			dy = -dy;
		}
		pose.pushMatrix().mul(new Matrix3x2f(dx, dy, 0, 1, x, y + PAGE_MARGIN));
		pose.scale(width / half, height / (2 * half));
		for (int i = 0; i < half; i++) {
			int alpha = skyAlpha(reveal, (i + .5f) / half);
			if (alpha == 0) break;
			int column = reverse ? half - 1 - i : i;
			g.blit(RenderPipelines.GUI_TEXTURED, SKY, column, 0, (reverse ? 64 - half : 64) + column,
				64 - half, 1, 2 * half, 128, 128, alpha << 24 | 0xffffff);
		}
		pose.popMatrix();
	}

	private static void face(GuiGraphicsExtractor g, Material m, float x, float y, float xx, float xy,
			float yx, float yy, int w, int h, int tint) {
		face(g, m, x, y, xx, xy, yx, yy, w, h, tint, 0);
	}

	private static void face(GuiGraphicsExtractor g, Material m, float x, float y, float xx, float xy,
			float yx, float yy, int w, int h, int tint, int uOffset) {
		float determinant = xx*yy - xy*yx;
		if (Math.abs(determinant) < .001f) return;
		if (determinant < 0) {
			x += w*xx;
			y += w*xy;
			xx = -xx;
			xy = -xy;
		}
		var pose = g.pose();
		pose.pushMatrix().mul(new Matrix3x2f(xx, xy, yx, yy, x, y));
		g.blit(RenderPipelines.GUI_TEXTURED, ATLAS, 0, 0, m.u + uOffset, m.v, w, h, 64, 64, tint);
		pose.popMatrix();
	}

	boolean backwards() {
		return backwards;
	}

	float turnAngle() {
		// Leave the final tick at rest before the controls become active.
		return (float) Math.PI * ease(fraction(now() - turned - 1, TURN - 2));
	}

	private void deskPages(GuiGraphicsExtractor g, int x, int y, int w, int h) {
		float elapsed = now() - turned;
		if (turned < 0 || elapsed < 0 || elapsed >= TURN || closed >= 0) return;
		float t = fraction(elapsed, TURN);
		t = (1 - (float) Math.cos(Math.PI*t)) * .5f;
		float lift = (float) Math.sin(Math.PI*t);
		float dir = backwards ? -1 : 1;
		var pose = g.pose();
		pose.pushMatrix().translate(x+w*.5f, y+h*.06f).scale(w/54f, h*.88f/30);
		// Integrate a varying tangent along the sheet. The free edge lags behind the spine.
		float px = 0, py = 0;
		for (int i = 0; i < 48; i++) {
			float angle = (float) Math.PI*t + (.72f - i/34f)*lift;
			float dx = .5f*dir*(float) Math.cos(angle), dy = -.078f*(float) Math.sin(angle);
			int shade = Math.round(255 - 56*Math.abs((float) Math.sin(angle)));
			face(g, Material.PAPER, px, py, dx, dy, 0, 1, 1, 30, 0xff000000 | shade*0x010101, i/2);
			px += dx;
			py += dy;
		}
		pose.popMatrix();
	}
}
