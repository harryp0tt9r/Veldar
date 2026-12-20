package dev.veldar.izbornik;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

import org.joml.Matrix3x2f;

import com.mojang.blaze3d.platform.InputConstants;
import dev.veldar.crystal.CrystalKind;
import dev.veldar.item.VeldarItems;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

public final class BookScreen extends AbstractContainerScreen<BookMenu> {
	private static final int WIDTH = 390;
	private static final int HEIGHT = 240;
	private static final int INK = 0xff39271d;
	private static final int FADED_INK = 0xff755337;
	private static final int BRASS = 0xffab8050;
	private static final int SELECTED = 0xff2d6d84;
	private static final int STAR = 0xffb1e6e4;
	private static final int MAP_LEFT = 47;
	private static final int MAP_TOP = 40;
	private static final int MAP_RIGHT = 380;
	private static final int MAP_BOTTOM = 204;
	private static final int MAP_CENTER_X = 215;
	private static final int MAP_CENTER_Y = 119;
	private static final int MEMORY = Journal.MEMORY;
	private static final int LINKS = 12;
	private static final int LINES = 13;
	private static final int[] TAB_TOP = {69, 103, 40, 135, 166};
	private static final String[] BRANCH_NAMES = {"atlas.craft", "memory.heading", "atlas.crystals", "atlas.crucible", "atlas.sensitive"};
	private static final int VOICE_TOP = 144;
	private static final ItemStack[] SAMPLES = {
		new ItemStack(Items.OAK_LEAVES), new ItemStack(Items.OAK_LOG), new ItemStack(Items.OAK_PLANKS),
		new ItemStack(CrystalKind.ROCK_CRYSTAL.shard())
	};
	private static final ItemStack SAND = new ItemStack(Items.SAND);
	private static final ItemStack POWDER = new ItemStack(VeldarItems.CRYSTAL_POWDER, 2);
	private static final Identifier ATLAS = texture("atlas");
	private static final Identifier ISLANDS = texture("atlas_islands");
	private static final Identifier SPREAD = texture("spread");
	private static final Identifier PORTRAITS = texture("portraits");

	private final BookAnimation animation = new BookAnimation();
	private int selected;
	private int branch;
	private int variant;
	private int focus;
	private int page;
	private Spread current;
	private Spread previous;
	private List<Integer> nodes = List.of();
	private boolean seenEncounter;
	private boolean article;
	private boolean dragging;
	private boolean closing;
	private boolean spoke;
	private boolean restoredBookmark;
	private boolean navigated;
	private float scale;
	private int originX;
	private int originY;
	private double zoom = 1;
	private double panX;
	private double panY;

	public BookScreen(BookMenu menu, Inventory inventory, Component title) {
		super(menu, inventory, title, WIDTH, HEIGHT);
		animation.open();
		select(0);
	}

	@Override
	protected void init() {
		super.init();
		scale = Math.min(1, Math.min((width - 4f) / WIDTH, (height - 4f) / HEIGHT));
		originX = Math.round((width - WIDTH * scale) / 2);
		originY = Math.round((height - HEIGHT * scale) / 2);
	}

	public int selectedNode() {
		return selected;
	}

	public boolean showingMemory() {
		return branch == 1;
	}

	public boolean showingArticle() {
		return article;
	}

	public double mapZoom() {
		return zoom;
	}

	public double mapPanX() {
		return panX;
	}

	public double mapPanY() {
		return panY;
	}

	float readingPose() {
		return animation.pose();
	}

	public boolean readyForInput() {
		return !closing && animation.readable() && !animation.turning();
	}

	private boolean visible(int node) {
		return node != Journal.ENCOUNTER || menu.sensitive();
	}

	private void select(int id) {
		if (selected != id) variant = 0;
		selected = id;
		branch = Journal.get(id).branch();
		nodes = Journal.entries().stream().map(Entry::id).filter(this::visible).toList();
	}

	private void chart(int tab) {
		navigated = true;
		dragging = false;
		select(switch (tab) { case 0 -> 0; case 1 -> MEMORY; case 2 -> 25; case 3 -> 50; default -> 110; });
		resetMap();
	}

	private void locate(int id) {
		select(id);
		resetMap();
		if (!inside(nodeX(id), nodeY(id), MAP_LEFT + 16, MAP_TOP + 15, 300, 122)) {
			panX = MAP_CENTER_X - nodeX(id);
			panY = MAP_CENTER_Y - nodeY(id);
		}
	}

	private void openEntry(int node) {
		if (!visible(node) || article && node == selected) return;
		navigated = true;
		stopVoice();
		previous = article ? layout() : null;
		animation.turn(article && node < selected);
		if (article || !inMap(nodeX(node), nodeY(node))) locate(node);
		else select(node);
		variant = 0;
		page = 0;
		article = true;
	}

	private void backToMap() {
		article = false;
		previous = null;
		animation.cancelTurn();
		stopVoice();
	}

	@Override
	protected void containerTick() {
		animation.tick();
		if (seenEncounter != menu.sensitive()) {
			seenEncounter = menu.sensitive();
			select(visible(selected) ? selected : 110);
		}
		if (!restoredBookmark && Journal.bookmarkable(menu.bookmark()) && visible(menu.bookmark())) {
			restoredBookmark = true;
			if (!navigated) locate(menu.bookmark());
		}
		if (animation.finished()) super.onClose();
	}

	@Override
	public void onClose() {
		if (closing) return;
		closing = true;
		dragging = false;
		stopVoice();
		animation.close();
		if (minecraft.gameMode != null) minecraft.gameMode.handleInventoryButtonClick(menu.containerId, BookMenu.BEGIN_CLOSE);
	}

	@Override
	public void removed() {
		stopVoice();
		super.removed();
	}

	private void stopVoice() {
		if (spoke) {
			minecraft.getNarrator().clear();
			spoke = false;
		}
	}

	@Override
	public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
		if (animation.readable()) super.extractBackground(graphics, mouseX, mouseY, delta);
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
		int drawWidth = Math.round(WIDTH * scale);
		int drawHeight = Math.round(HEIGHT * scale);
		if (animation.draw(graphics, originX, originY, drawWidth, drawHeight)) return;
		int x = localX(mouseX);
		int y = localY(mouseY);
		var pose = graphics.pose();
		pose.pushMatrix().translate(originX, originY).scale(scale);
		if (article) drawArticle(graphics, x, y);
		else drawAtlas(graphics, x, y, 0, WIDTH);
		pose.popMatrix();
		if (readyForInput()) {
			Component tooltip = article ? articleTooltip(x, y) : atlasTooltip(x, y);
			if (tooltip != null) graphics.setTooltipForNextFrame(tooltip, mouseX, mouseY);
		}
	}

	private Component fittedTitle(int width) {
		return fit(title, width);
	}

	private Component fit(Component title, int width) {
		if (font.width(title) <= width) return title;
		String ellipsis = "…";
		return Component.literal(font.plainSubstrByWidth(title.getString(), width - font.width(ellipsis)) + ellipsis);
	}

	private void drawAtlas(GuiGraphicsExtractor graphics, int x, int y, int left, int right) {
		graphics.blit(RenderPipelines.GUI_TEXTURED, ATLAS, 0, 0, 0, 0, WIDTH, HEIGHT, WIDTH, HEIGHT);
		Component branch = label(zoom < .65 ? "atlas.all" : BRANCH_NAMES[this.branch]);
		int branchX = 369 - font.width(branch);
		graphics.text(font, fittedTitle(branchX - 33), 21, 21, 0xffeee2ba, true);
		graphics.text(font, branch, branchX, 21, STAR, true);
		graphics.fill(18, 34, 370, 35, 0xff4a636a);
		graphics.fill(44, 46, 45, 199, 0xff394e62);
		for (int tab = 0; tab < TAB_TOP.length; tab++) drawBranchButton(graphics, x, y, tab);
		graphics.enableScissor(MAP_LEFT, MAP_TOP, MAP_RIGHT, MAP_BOTTOM);
		int hover = inMap(x, y) ? hitNode(x, y) : -1;
		for (int n : nodes) {
			for (int parent : Journal.parents(n)) {
				if (nodes.contains(parent)) drawLink(graphics, parent, n, hover, false);
			}
		}
		// Field observations and craft references are leads, not additional research gates.
		drawLink(graphics, 11, 113, hover, true);
		drawLink(graphics, 112, MEMORY, hover, true);
		// Monochrome items are submitted directly, so include the page clip as well.
		int start = Math.max(left, MAP_LEFT);
		var clip = new ScreenRectangle(start, MAP_TOP, Math.min(right, MAP_RIGHT) - start, MAP_BOTTOM - MAP_TOP)
			.transformAxisAligned(graphics.pose());
		for (int n : nodes) drawMapNode(graphics, n, hover, clip);
		if (zoom < .50) {
			regionName(graphics, 4, -103, 53);
			regionName(graphics, 2, 199, -169);
			regionName(graphics, 0, 195, 240);
			regionName(graphics, 3, 546, 252);
		}
		graphics.disableScissor();
		graphics.fill(18, 206, 370, 207, 0xff4a636a);
		graphics.fill(21, 212, 73, 229, overviewHit(x, y) ? SELECTED : 0xff263750);
		graphics.centeredText(font, label("atlas.all"), 47, 217, STAR);
		if (hover >= 0) centered(graphics, fit(nodeLabel(hover), 256), 209, 216, 0xffffeec3);
		int resetColor = resetHit(x, y) ? STAR : 0xff93a6ae;
		graphics.fill(346, 212, 369, 229, 0xff263750);
		graphics.fill(353, 216, 361, 217, resetColor);
		graphics.fill(360, 217, 362, 223, resetColor);
		graphics.fill(355, 223, 361, 224, resetColor);
		graphics.fill(352, 215, 354, 219, resetColor);
		graphics.fill(351, 216, 352, 218, resetColor);
	}

	private int projectX(int x) {
		return (int) Math.round(MAP_CENTER_X + (x - Atlas.focus(focus).x()) * zoom + panX);
	}

	private int projectY(int y) {
		return (int) Math.round(MAP_CENTER_Y + (y - Atlas.focus(focus).y()) * zoom + panY);
	}

	private void regionName(GuiGraphicsExtractor g, int tab, int x, int y) {
		g.centeredText(font, label(BRANCH_NAMES[tab]), projectX(x), projectY(y), STAR);
	}

	private Component atlasTooltip(int x, int y) {
		for (int tab = 0; tab < TAB_TOP.length; tab++) {
			if (inside(x, y, 15, TAB_TOP[tab], 26, 26)) return label(BRANCH_NAMES[tab]);
		}
		return null;
	}

	private void drawBranchButton(GuiGraphicsExtractor graphics, int mouseX, int mouseY, int tab) {
		int top = TAB_TOP[tab];
		boolean active = branch == tab;
		boolean hover = inside(mouseX, mouseY, 15, top, 26, 26);
		graphics.fill(15, top, 41, top + 26, active ? 0xff9dbdba : hover ? 0xff9d8565 : 0xff4c657d);
		graphics.fill(16, top + 1, 40, top + 25, active ? 0xff274961 : 0xff131d32);
		if (tab == 1) guardSign(graphics, 28, top + 13, active ? STAR : 0xffc5b2ce);
		else graphics.item(icon(switch (tab) { case 0 -> 2; case 2 -> 11; case 3 -> 50; default -> 112; }), 20, top + 5);
	}

	private static ItemStack icon(int node) {
		return Journal.get(node).icon().getDefaultInstance();
	}

	private static boolean overviewHit(int x, int y) {
		return inside(x, y, 21, 212, 52, 17);
	}

	private boolean studied(int id) {
		if (id >= 11 && id <= 15) return (menu.samples() & (Knowledge.CRYSTAL << (id - 11))) != 0;
		return unlocked(id) && (Journal.requirements(id) != 0 || id == MEMORY
			|| id == Journal.SIGN_TRACE || id == Journal.ENCOUNTER);
	}

	private boolean unstudied(int id) {
		return !unlocked(id) || (id >= 11 && id <= 15 && !studied(id));
	}

	private String progress(int id) {
		int mask = Journal.requirements(id);
		return Integer.bitCount(mask & menu.samples()) + "/" + Integer.bitCount(mask);
	}

	private Component status(int id) {
		var text = label(studied(id) ? "known" : unlocked(id) ? "atlas.available" : "atlas.locked").copy();
		if (Integer.bitCount(Journal.requirements(id)) > 1) text.append("  " + progress(id));
		return text;
	}

	private void drawMapNode(GuiGraphicsExtractor g, int node, int hovered, ScreenRectangle clip) {
		int x = nodeX(node), y = nodeY(node);
		if (x < MAP_LEFT - 26 || x > MAP_RIGHT + 26 || y < MAP_TOP - 28 || y > MAP_BOTTOM + 24) return;
		boolean hover = hovered == node;
		boolean active = node == selected;
		boolean open = unlocked(node);
		boolean gray = unstudied(node);
		boolean bookmark = node != MEMORY && menu.bookmark() == node;
		float size = (float) Math.min(1, zoom * 1.3);
		var pose = g.pose();
		pose.pushMatrix().translate(x, y).scale(size);
		if (zoom >= .65) drawIsland(g, node, 0, 2, .91f, gray);
		int frame = gray ? 0xff919191 : studied(node) ? 0xff83e5ca : 0xffe7bd77;
		if (hover || active) {
			int border = gray ? 0xffeeeeee : hover ? 0xffffedb8 : STAR;
			g.fill(-15, -10, 16, 11, border);
			g.fill(-10, -15, 11, 16, border);
		}
		g.fill(-13, -11, 14, 12, frame);
		g.fill(-11, -13, 12, 14, frame);
		int rim = gray ? 0xff202020 : 0xff122237;
		g.fill(-12, -10, 13, 11, rim);
		g.fill(-10, -12, 11, 13, rim);
		g.fill(-10, -10, 11, 11, gray ? 0xff303030 : studied(node) ? 0xff235059 : 0xff373548);
		if (node == MEMORY) guardSign(g, 0, 0, frame);
		else if (gray) BookInk.draw(g, icon(node), -8, -8, clip);
		else g.item(icon(node), -8, -8);
		if (!open) {
			g.fill(5, 5, 14, 13, 0xff191919);
			g.text(font, "?", 7, 5, 0xffeeeeee, false);
		} else if (studied(node)) {
			g.fill(6, 5, 14, 13, 0xff16383e);
			g.fill(8, 9, 10, 11, frame);
			g.fill(10, 8, 12, 10, frame);
			g.fill(12, 6, 14, 8, frame);
		}
		if (bookmark) ribbon(g, 8, -16, true);
		pose.popMatrix();
		if (node == 25 && zoom >= .65) {
			int count = Integer.bitCount(menu.samples() & Knowledge.CUTTING);
			g.fill(x - 13, y + 15, x + 13, y + 20, 0xff10131b);
			for (int i = 0; i < 5; i++) {
				int left = x - 12 + 5 * i;
				g.fill(left, y + 16, left + 4, y + 19, i < count ? (gray ? 0xffdddddd : STAR) : 0xff555555);
			}
		}
	}

	private void drawIsland(GuiGraphicsExtractor graphics, int node, int x, int y, float size, boolean gray) {
		var pose = graphics.pose();
		pose.pushMatrix().translate(x, y).scale(size);
		graphics.blit(gray ? BookInk.ISLAND : RenderPipelines.GUI_TEXTURED, ISLANDS, -26, -24, (node % 5) * 52, 0, 52, 48, 260, 48);
		pose.popMatrix();
	}

	private void drawLink(GuiGraphicsExtractor g, int from, int to, int hover, boolean lead) {
		int x = nodeX(from), y = nodeY(from);
		int dx = nodeX(to) - x, dy = nodeY(to) - y;
		double length = Math.hypot(dx, dy);
		if (length < 1) return;
		boolean lit = hover == from || hover == to;
		int ink = unstudied(from) || unstudied(to) ? (lit ? 0xffeeeeee : 0xff858585) : lit ? 0xffffedae : lead ? 0xff9384a8 : to == 70 ? 0xffc79de5 : studied(from) ? 0xff69cbbc
			: 0xffc49d66;
		double ux = dx / length, uy = dy / length;
		for (int i = 0; i <= length; i += lead ? 4 : 1) {
			int px = (int)Math.round(x + ux * i), py = (int)Math.round(y + uy * i);
			if (!inMap(px, py)) continue;
			int width = i % 8 == 0 ? 2 : 1;
			g.fill(px, py, px + width, py + width, ink);
		}
		if (lead || length < 28) return;
		double tip = length - Math.min(to == 25 && uy < -.5 ? 25 : 21, 27 * zoom);
		for (int i = 0; i < 5; i++) {
			for (int side = -1; side <= 1; side += 2) {
				int px = (int)Math.round(x + ux * (tip - i) + side * uy * i * .75);
				int py = (int)Math.round(y + uy * (tip - i) - side * ux * i * .75);
				g.fill(px, py, px + 2, py + 2, ink);
			}
		}
	}

	private void centered(GuiGraphicsExtractor g, Component text, int cx, int y, int color) {
		g.text(font, text, cx - font.width(text) / 2, y, color, false);
	}

	private record Spread(int node, int variant, int page, int count, boolean known, Entry entry,
			List<Entry> choices, List<Integer> links, List<FormattedCharSequence> lines) {
		int linkStart() {
			return Math.min(page, Math.max(0, (links.size() - 1) / LINKS)) * LINKS;
		}

		int linkY() {
			return node <= MEMORY ? 119 : 145;
		}

		int linkAt(int x, int y) {
			int start = linkStart();
			for (int i = 0; i < LINKS && start + i < links.size(); i++) {
				if (inside(x, y, 29 + i % 6 * 24, linkY() + i / 6 * 24, 21, 21)) return links.get(start + i);
			}
			return -1;
		}
	}

	private Spread layout() {
		boolean known = unlocked(selected);
		Entry entry = Journal.get(selected);
		var links = new LinkedHashSet<>(entry.links());
		links.addAll(Journal.parents(selected));
		var related = links.stream().filter(this::visible).toList();
		var choices = known && selected > MEMORY ? Journal.variants(selected) : List.<Entry>of();
		var lines = new ArrayList<FormattedCharSequence>();
		if (selected > MEMORY) {
			if (choices.size() > 1) {
				if (selected == 70) lines.addAll(font.split(entry.lines().getFirst(), 155));
				entry = choices.get(variant);
			}
			for (var paragraph : known ? entry.lines() : Journal.hints(selected, menu.samples())) {
				lines.addAll(font.split(paragraph, 155));
			}
		}
		int count = Math.max(1, Math.max(Math.ceilDiv(lines.size(), LINES), Math.ceilDiv(related.size(), LINKS)));
		return new Spread(selected, variant, Math.min(page, count - 1), count, known, entry, choices, related, lines);
	}

	private static final int SPINE = WIDTH / 2;
	private static final int EDGE = 13, TOP = 14, BOTTOM = 215;

	private void drawArticle(GuiGraphicsExtractor g, int x, int y) {
		current = layout();
		page = current.page;
		g.blit(RenderPipelines.GUI_TEXTURED, SPREAD, 0, 0, 0, 0, WIDTH, HEIGHT, WIDTH, HEIGHT);
		boolean turning = animation.turning();
		float angle = turning ? animation.turnAngle() : (float) Math.PI;
		if (angle >= (float) Math.PI) {
			previous = null;
			if (turning) x = y = -1;
			drawSide(g, current, true, x, y);
			drawSide(g, current, false, x, y);
			return;
		}

		// The old page stays under the incoming leaf. Its other half lifts to reveal the new text.
		boolean back = animation.backwards();
		drawSide(g, previous, !back, -1, -1);
		drawSide(g, current, back, -1, -1);
		float width = (float) Math.cos(angle);
		boolean landing = width < 0;
		boolean left = landing != back;
		width = Math.abs(width);
		if (width * (SPINE - EDGE) < 1) return;
		float lift = 1 - width * width;
		int start = left ? EDGE : SPINE;
		int end = left ? SPINE : WIDTH - EDGE;
		int shadow = Math.round(65 * lift);
		int edge = Math.round(SPINE + (left ? -1 : 1) * (SPINE - EDGE) * width);
		g.fill(Math.min(edge, SPINE) - (left ? 3 : 0), TOP, Math.max(edge, SPINE) + (left ? 0 : 3), BOTTOM,
			shadow << 24 | 0x39271d);

		// One projection for paper, ink and item models. At rest this is exactly the identity.
		var pose = g.pose();
		pose.pushMatrix().translate(SPINE, 0)
			.mul(new Matrix3x2f(width, (left ? 1 : -1) * .05f * lift, 0, 1, 0, 0)).translate(-SPINE, 0);
		g.blit(RenderPipelines.GUI_TEXTURED, SPREAD, start, TOP, start, TOP, end - start, BOTTOM - TOP, WIDTH, HEIGHT);
		drawSide(g, landing ? current : previous, left, -1, -1);
		g.fill(start, TOP, end, BOTTOM, Math.round(34 * lift) << 24 | 0x39271d);
		pose.popMatrix();
	}

	private void drawSide(GuiGraphicsExtractor g, Spread spread, boolean left, int x, int y) {
		if (spread == null) {
			// The atlas is the front of the first leaf.
			int start = left ? EDGE : SPINE, end = left ? SPINE + 1 : WIDTH - EDGE;
			g.enableScissor(start, TOP, end, BOTTOM);
			drawAtlas(g, x, y, start, end);
			g.disableScissor();
			return;
		}
		int node = spread.node;
		boolean known = spread.known;
		if (left) {
			g.fill(19, 18, 39, 38, backHit(x, y) ? SELECTED : FADED_INK);
			g.centeredText(font, Component.literal("←"), 29, 24, 0xfff5e6bf);
			g.text(font, fit(nodeLabel(node), 132), 47, 24, INK, false);
			g.fill(20, 43, 178, 44, BRASS);
			if (node > MEMORY) drawPlate(g, spread, x, y);
			else drawIllustration(g, node, known);
			drawLinks(g, spread, x, y);
			return;
		}
		g.text(font, fittedTitle(134), 211, 24, INK, false);
		g.fill(211, 43, 367, 44, BRASS);
		if (node != MEMORY) ribbon(g, 352, 22, menu.bookmark() == node);
		if (node > MEMORY) {
			drawRecord(g, spread, x, y);
			return;
		}
		if (node == MEMORY) {
			paragraph(g, label(known ? "memory.story" : "memory.hint"), 211, 53, 155, INK);
		} else {
			int next = paragraph(g, label(known ? "known" : "unknown"), 211, 53, 155, known ? SELECTED : FADED_INK);
			paragraph(g, label((known ? "entry." : "hint.") + node), 211, next + 5, 155, INK);
		}
		drawCompanion(g, x, y, node == MEMORY);
	}

	private void drawIllustration(GuiGraphicsExtractor graphics, int node, boolean known) {
		graphics.fill(24, 52, 174, 149, 0xffb89a6b);
		graphics.fill(25, 53, 173, 148, 0xffdfc599);
		drawIsland(graphics, node, 99, 90, 1.5f, !known);
		if (node == MEMORY) {
			guardSign(graphics, 99, 84, known ? INK : BRASS);
			paragraph(graphics, label(known ? "memory.record" : "memory.empty"), 24, 160, 150, INK);
		} else {
			drawLargeItem(graphics, SAMPLES[node], 83, 64, !known);
			if (node == 3 && unlocked(16)) drawRecipe(graphics);
			else paragraph(graphics, label("plate." + (known ? node : "unknown")), 24, 160, 150, FADED_INK);
		}
	}

	private void drawPlate(GuiGraphicsExtractor g, Spread spread, int x, int y) {
		var choices = spread.choices;
		g.fill(24, 52, 174, 116, 0xffb89a6b);
		g.fill(25, 53, 173, 115, 0xffdfc599);
		boolean gray = unstudied(spread.node);
		drawIsland(g, spread.node, 99, 87, 1.35f, gray);
		drawLargeItem(g, spread.entry.icon().getDefaultInstance(), 83, 61, gray);
		if (choices.size() > 1) {
			for (int i = 0; i < choices.size(); i++) {
				int left = choiceX(i, choices.size());
				int top = 94 + 22 * (i / 5);
				g.fill(left, top, left + 21, top + 21, i == spread.variant || choiceAt(x, y) == i ? SELECTED : BRASS);
				g.fill(left + 1, top + 1, left + 20, top + 20, i == spread.variant ? 0xffb9d4c4 : 0xfff0d8aa);
				g.item(choices.get(i).icon().getDefaultInstance(), left + 2, top + 2);
			}
		} else centered(g, status(spread.node), 99, 125, INK);
	}

	private void drawRecord(GuiGraphicsExtractor g, Spread spread, int x, int y) {
		var lines = spread.lines;
		int lineStart = Math.min(spread.page, Math.max(0, (lines.size() - 1) / LINES)) * LINES;
		var heading = spread.choices.size() > 1 ? fit(spread.entry.title(), 155) : label(BRANCH_NAMES[spread.entry.branch()]);
		g.text(font, heading, 211, 52, SELECTED, false);
		for (int i = 0; i < LINES && i + lineStart < lines.size(); i++) {
			g.text(font, lines.get(i + lineStart), 211, 67 + 10 * i, INK, false);
		}
		if (spread.count > 1) pager(g, x, y, 290, 209, spread.page, spread.count, INK);
	}

	private static int choiceX(int index, int count) {
		return 100 - 13 * Math.min(5, count) + index % 5 * 26;
	}

	private int choiceAt(int x, int y) {
		if (!article || !unlocked(selected)) return -1;
		int count = Journal.variants(selected).size();
		if (count > 1) for (int i = 0; i < count; i++) {
			if (inside(x, y, choiceX(i, count), 94 + 22 * (i / 5), 21, 21)) return i;
		}
		return -1;
	}

	public int selectedVariant() { return Journal.variants(selected).get(variant).id(); }

	private int linkAt(int x, int y) {
		return current == null ? -1 : current.linkAt(x, y);
	}

	private void drawLinks(GuiGraphicsExtractor g, Spread spread, int x, int y) {
		int hover = spread.linkAt(x, y);
		int start = spread.linkStart();
		for (int i = 0; i < LINKS && start + i < spread.links.size(); i++) {
			int id = spread.links.get(start + i);
			int left = 29 + i % 6 * 24;
			int top = spread.linkY() + i / 6 * 24;
			g.fill(left, top, left + 21, top + 21, id == hover ? SELECTED : BRASS);
			g.fill(left + 1, top + 1, left + 20, top + 20, id == hover ? 0xfff6eac9 : 0xffe8d2a4);
			if (unstudied(id)) BookInk.draw(g, icon(id), left + 2, top + 2, null);
			else g.item(icon(id), left + 2, top + 2);
			if (!unlocked(id)) g.text(font, "?", left + 14, top + 12, INK, false);
		}
	}

	private void pager(GuiGraphicsExtractor g, int x, int y, int cx, int cy, int index, int count, int ink) {
		centered(g, Component.literal((index + 1) + " / " + count), cx, cy - 4, ink);
		for (int dir : new int[]{-1, 1}) {
			if (index + dir < 0 || index + dir >= count) continue;
			int arrow = cx + dir * 34;
			g.fill(arrow - 10, cy - 8, arrow + 10, cy + 9, inside(x, y, arrow - 10, cy - 8, 20, 17) ? SELECTED : 0xff533f34);
			g.centeredText(font, Component.literal(dir < 0 ? "←" : "→"), arrow, cy - 4, 0xfff5e6bf);
		}
	}

	private boolean flip(int direction) {
		int next = page + direction;
		if (!article || next < 0 || current == null || next >= current.count) return false;
		previous = layout();
		page = next;
		animation.turn(direction < 0);
		return true;
	}

	private void drawLargeItem(GuiGraphicsExtractor graphics, ItemStack item, int x, int y, boolean gray) {
		var pose = graphics.pose();
		pose.pushMatrix().translate(x, y).scale(2);
		if (gray) BookInk.draw(graphics, item, 0, 0, null);
		else graphics.item(item, 0, 0);
		pose.popMatrix();
	}

	private void drawRecipe(GuiGraphicsExtractor graphics) {
		Component station = label("recipe.station");
		graphics.text(font, station, 99 - font.width(station) / 2, 156, INK, false);
		graphics.fill(33, 170, 165, 200, 0xffbc9c70);
		graphics.fill(34, 171, 164, 199, 0xffe8d2a4);
		graphics.item(SAND, 47, 177);
		graphics.text(font, "+", 69, 182, FADED_INK, false);
		graphics.item(SAMPLES[3], 84, 177);
		graphics.text(font, "→", 108, 182, FADED_INK, false);
		graphics.item(POWDER, 129, 177);
		graphics.text(font, "2", 143, 187, INK, false);
		Component ether = label("recipe.ether");
		graphics.text(font, ether, 99 - font.width(ether) / 2, 205, FADED_INK, false);
	}

	private void drawCompanion(GuiGraphicsExtractor graphics, int x, int y, boolean memory) {
		graphics.fill(211, VOICE_TOP - 8, 367, VOICE_TOP - 7, BRASS);
		int personality = Math.clamp(menu.personality(), 0, 4);
		graphics.blit(RenderPipelines.GUI_TEXTURED, PORTRAITS, 211, VOICE_TOP, personality * 24, 0, 24, 24, 120, 24);
		graphics.text(font, label("voice.name." + personality), 240, VOICE_TOP + 5, SELECTED, false);
		int speaker = !voiceAvailable() ? BRASS : voiceHit(x, y) ? SELECTED : FADED_INK;
		graphics.fill(345, VOICE_TOP + 6, 349, VOICE_TOP + 11, speaker);
		graphics.fill(349, VOICE_TOP + 5, 350, VOICE_TOP + 12, speaker);
		graphics.fill(350, VOICE_TOP + 4, 352, VOICE_TOP + 13, speaker);
		graphics.fill(354, VOICE_TOP + 6, 355, VOICE_TOP + 11, speaker);
		graphics.fill(357, VOICE_TOP + 5, 358, VOICE_TOP + 12, speaker);
		paragraph(graphics, dialogue(memory), 211, VOICE_TOP + 29, 154, INK);
	}

	private Component articleTooltip(int x, int y) {
		if (backHit(x, y)) return label("atlas.back");
		if (choiceAt(x, y) >= 0) return Journal.variants(selected).get(choiceAt(x, y)).title();
		int target = linkAt(x, y);
		if (target >= 0) return nodeLabel(target);
		if (inside(x, y, 45, 18, 136, 21)) return nodeLabel(selected);
		if (!showingMemory() && bookmarkHit(x, y)) return label(menu.bookmark() == selected ? "unmark" : "mark");
		if (selected <= MEMORY && voiceHit(x, y)) return label(voiceAvailable() ? "voice" : "voice.disabled");
		return null;
	}

	private Component nodeLabel(int node) {
		return Journal.get(node).title();
	}

	private Component dialogue(boolean memory) {
		return label("voice." + (memory && menu.memory() ? "memory." : "intro.") + Math.clamp(menu.personality(), 0, 4));
	}

	private boolean voiceAvailable() {
		return minecraft.getNarrator().isActive() && minecraft.options.narrator().get().shouldNarrateSystem();
	}

	private void speak() {
		if (!voiceAvailable()) return;
		minecraft.getNarrator().saySystemNow(dialogue(showingMemory()));
		spoke = true;
	}

	private int paragraph(GuiGraphicsExtractor graphics, Component component, int x, int y, int maxWidth, int color) {
		for (var line : font.split(component, maxWidth)) {
			graphics.text(font, line, x, y, color, false);
			y += 10;
		}
		return y;
	}

	private static void guardSign(GuiGraphicsExtractor graphics, int x, int y, int color) {
		graphics.fill(x - 1, y - 8, x + 2, y + 9, color);
		graphics.fill(x - 7, y - 2, x + 8, y, color);
		graphics.fill(x - 8, y - 4, x - 6, y + 3, color);
		graphics.fill(x + 7, y - 4, x + 9, y + 3, color);
	}

	private static void ribbon(GuiGraphicsExtractor graphics, int x, int y, boolean active) {
		int color = active ? 0xff85402f : 0xffbfa27b;
		graphics.fill(x, y, x + 8, y + 11, color);
		graphics.fill(x, y + 11, x + 2, y + 13, color);
		graphics.fill(x + 6, y + 11, x + 8, y + 13, color);
	}

	private boolean unlocked(int node) {
		return Journal.unlocked(node, menu.samples(), menu.memory(), menu.sensitive());
	}

	public int nodeX(int node) {
		return projectX(Atlas.at(node).x());
	}

	public int nodeY(int node) {
		return projectY(Atlas.at(node).y());
	}

	private double hitRadius() { return Math.min(14, 18 * zoom); }

	private int hitNode(int x, int y) {
		for (int n : nodes) {
			if (Math.abs(x - nodeX(n)) <= hitRadius() && Math.abs(y - nodeY(n)) <= hitRadius()) return n;
		}
		return -1;
	}

	private void toggleBookmark() {
		if (minecraft.gameMode != null) {
			minecraft.gameMode.handleInventoryButtonClick(menu.containerId, menu.bookmark() == selected ? 4 : selected);
		}
	}

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
		if (!readyForInput()) return true;
		if (event.button() != InputConstants.MOUSE_BUTTON_LEFT) return false;
		int x = localX(event.x());
		int y = localY(event.y());
		int cx = 290;
		int cy = 209;
		if (article && inside(x, y, cx - 44, cy - 8, 20, 17)) return flip(-1);
		if (article && inside(x, y, cx + 24, cy - 8, 20, 17)) return flip(1);
		if (article) {
			if (backHit(x, y)) backToMap();
			else if (choiceAt(x, y) >= 0) {
				variant = choiceAt(x, y);
				page = 0;
			} else if (linkAt(x, y) >= 0) openEntry(linkAt(x, y));
			else if (selected <= MEMORY && voiceHit(x, y)) speak();
			else if (!showingMemory() && bookmarkHit(x, y)) toggleBookmark();
			else return false;
			return true;
		}
		for (int tab = 0; tab < TAB_TOP.length; tab++) {
			if (inside(x, y, 15, TAB_TOP[tab], 26, 26)) {
				chart(tab);
				return true;
			}
		}
		if (resetHit(x, y)) locate(selected);
		else if (overviewHit(x, y)) {
			zoom = .35;
			panX = (Atlas.focus(focus).x() - 220) * zoom;
			panY = (Atlas.focus(focus).y() - 42) * zoom;
			navigated = true;
		} else if (inMap(x, y)) {
			int node = hitNode(x, y);
			if (node >= 0 && zoom < .65) {
				navigated = true;
				locate(node);
			} else if (node >= 0) openEntry(node);
			else dragging = true;
		} else return false;
		return true;
	}

	@Override
	public boolean mouseDragged(MouseButtonEvent event, double deltaX, double deltaY) {
		if (!readyForInput()) return true;
		if (!dragging || event.button() != InputConstants.MOUSE_BUTTON_LEFT) return false;
		panX += deltaX / scale;
		panY += deltaY / scale;
		clampPan();
		return true;
	}

	@Override
	public boolean mouseReleased(MouseButtonEvent event) {
		if (event.button() != InputConstants.MOUSE_BUTTON_LEFT || !dragging) return !readyForInput();
		dragging = false;
		return true;
	}

	@Override
	public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
		if (!readyForInput()) return true;
		int x = localX(mouseX);
		int y = localY(mouseY);
		if (scrollY == 0) return false;
		if (article) return flip(scrollY > 0 ? -1 : 1);
		if (!inMap(x, y)) return false;
		double next = Math.clamp(zoom * Math.pow(1.2, scrollY), .35, 2.25);
		panX = x - MAP_CENTER_X - (x - MAP_CENTER_X - panX) * next / zoom;
		panY = y - MAP_CENTER_Y - (y - MAP_CENTER_Y - panY) * next / zoom;
		zoom = next;
		clampPan();
		return true;
	}

	private void clampPan() {
		var center = Atlas.focus(focus);
		panX = Math.clamp(panX, (center.x() - 650) * zoom, (center.x() + 210) * zoom);
		panY = Math.clamp(panY, (center.y() - 205) * zoom, (center.y() + 145) * zoom);
	}

	private void resetMap() {
		focus = branch;
		panX = panY = 0;
		zoom = 1;
	}

	@Override
	public boolean keyPressed(KeyEvent event) {
		if (event.key() == InputConstants.KEY_ESCAPE) {
			if (article && !closing) backToMap();
			else onClose();
			return true;
		}
		if (!readyForInput()) return true;
		if (event.key() == InputConstants.KEY_LEFT) return flip(-1);
		if (event.key() == InputConstants.KEY_RIGHT) return flip(1);
		if (event.key() >= InputConstants.KEY_1 && event.key() <= InputConstants.KEY_4) {
			openEntry(event.key() - InputConstants.KEY_1);
			return true;
		}
		if (!article && event.key() == InputConstants.KEY_RETURN) {
			openEntry(selectedNode());
			return true;
		}
		return super.keyPressed(event);
	}

	private int localX(double x) {
		return (int) Math.floor((x - originX) / scale);
	}

	private int localY(double y) {
		return (int) Math.floor((y - originY) / scale);
	}

	private static boolean inMap(int x, int y) {
		return inside(x, y, MAP_LEFT, MAP_TOP, MAP_RIGHT - MAP_LEFT, MAP_BOTTOM - MAP_TOP);
	}

	private static boolean resetHit(int x, int y) {
		return inside(x, y, 346, 212, 23, 17);
	}

	private static boolean backHit(int x, int y) {
		return inside(x, y, 19, 18, 20, 20);
	}

	private static boolean bookmarkHit(int x, int y) {
		return inside(x, y, 344, 18, 23, 22);
	}

	private static boolean voiceHit(int x, int y) {
		return inside(x, y, 339, VOICE_TOP, 28, 19);
	}

	private static boolean inside(int x, int y, int left, int top, int width, int height) {
		return x >= left && x < left + width && y >= top && y < top + height;
	}

	private static Component label(String key) {
		return Component.translatable("menu.veldar.izbornik." + key);
	}

	private static Identifier texture(String name) {
		return Identifier.fromNamespaceAndPath("veldar", "textures/gui/izbornik/" + name + ".png");
	}
}
