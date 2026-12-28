package dev.veldar.izbornik;

import java.util.ArrayList;
import java.util.List;

import org.joml.Matrix3x2f;
import org.jspecify.annotations.Nullable;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;

import dev.veldar.Veldar;

public final class BookScreen extends AbstractContainerScreen<BookMenu> {
	private static final int WIDTH = 390;
	private static final int HEIGHT = 240;
	private static final float MAX_SCALE = 1.15f;
	private static final float WIDE_MAX_SCALE = 1.35f;
	private static final int SIDE_MARGIN = 8;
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
	private static final double OVERVIEW_ZOOM = .33;
	private static final int MEMORY = Journal.MEMORY;
	private static final int LINES = 13;
	private static final int[] TAB_TOP = {69, 103, 40, 135, 166};
	private static final String[] BRANCH_NAMES = {"atlas.craft", "memory.heading", "atlas.crystals", "atlas.crucible", "atlas.sensitive"};
	private static final int VARIANT_PAGER_Y = 195;
	private static final Identifier ATLAS = texture("atlas");
	private static final Identifier ISLANDS = texture("atlas_islands");
	private static final Identifier SPREAD = texture("spread");
	private static final Identifier TABLE_PLATE = Veldar.id("izbornik/research_table");

	private final BookAnimation animation = new BookAnimation();
	private final BookFriend friend = new BookFriend();
	private ScreenRectangle friendFrame = ScreenRectangle.empty();
	private int subtitleWidth;
	private int selected;
	private int branch;
	private int variant;
	private int focus;
	private int page;
	private Spread current;
	private Spread previous;
	private @Nullable Component ingredientTooltip;
	private int ticks;
	private List<Integer> nodes = List.of();
	private boolean seenEncounter;
	private boolean article;
	private boolean dragging;
	private boolean closing;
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
		select(17);
	}

	public static void registerFriendPortrait() {
		BookFriend.register();
	}

	@Override
	protected void init() {
		super.init();
		float fit = Math.min((width - 4f) / WIDTH, (height - 4f) / HEIGHT);
		int wideBookSpace = width - BookFriend.WIDE_FRAME - BookFriend.GAP - 2 * SIDE_MARGIN;
		boolean compact = wideBookSpace < Math.round(WIDTH * Math.min(MAX_SCALE, fit))
			|| height < BookFriend.WIDE_FRAME + BookFriend.GAP + BookFriend.dialogueHeight(font, BookFriend.WIDE_FRAME) + 2 * SIDE_MARGIN;
		int size = compact ? BookFriend.COMPACT_FRAME : BookFriend.WIDE_FRAME;
		subtitleWidth = compact ? BookFriend.COMPACT_COLUMN : BookFriend.WIDE_FRAME;
		int dialogueHeight = BookFriend.dialogueHeight(font, subtitleWidth);
		size = Math.min(size, Math.max(12, height - dialogueHeight - BookFriend.GAP - 4));
		int column = subtitleWidth + BookFriend.GAP;
		int available = width - column - 2 * SIDE_MARGIN;
		scale = Math.min(compact ? MAX_SCALE : WIDE_MAX_SCALE, Math.min(fit, available / (float) WIDTH));
		int bookWidth = Math.round(WIDTH * scale);
		originX = Math.round((width - bookWidth - column) / 2f);
		originY = Math.round((height - HEIGHT * scale) / 2);
		int frameX = originX + bookWidth + BookFriend.GAP + (subtitleWidth - size) / 2;
		int frameY = Math.max(2, Math.min(originY, height - size - BookFriend.GAP - dialogueHeight - 2));
		friendFrame = new ScreenRectangle(frameX, frameY, size, size);
	}

	public float screenX(float x) {
		return originX + x * scale;
	}

	public float screenY(float y) {
		return originY + y * scale;
	}

	public ScreenRectangle friendPortrait() {
		return animation.readable() ? friendFrame : ScreenRectangle.empty();
	}

	public @Nullable Component friendSubtitle() {
		return friend.subtitle();
	}

	public ScreenRectangle friendDialogue() {
		return animation.readable() ? friend.dialogueBounds(font, friendFrame, subtitleWidth) : ScreenRectangle.empty();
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
		select(switch (tab) { case 0 -> 17; case 1 -> MEMORY; case 2 -> 25; case 3 -> 50; default -> 110; });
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
	}

	@Override
	protected void containerTick() {
		animation.tick();
		ticks++;
		friend.tick(minecraft, ticks, animation);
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
		friend.stop(minecraft);
		dragging = false;
		animation.close();
		if (minecraft.gameMode != null) minecraft.gameMode.handleInventoryButtonClick(menu.containerId, BookMenu.BEGIN_CLOSE);
	}

	@Override
	public void removed() {
		friend.stop(minecraft);
		super.removed();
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
		friend.draw(graphics, font, friendFrame, subtitleWidth, mouseX, mouseY, ticks + delta,
			animation.turnGlance(), animation.openingAge(), readyForInput());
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
		else graphics.item(icon(switch (tab) { case 0 -> 17; case 2 -> 11; case 3 -> 50; default -> 112; }), 20, top + 5);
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

	private record Leaf(Component title, @Nullable Diagram diagram, List<FormattedCharSequence> lines) {}
	private record Spread(int node, int variant, int page, int count, boolean known, Entry entry,
			List<Entry> choices, Leaf leaf) {}

	private Spread layout() {
		boolean known = unlocked(selected);
		Entry root = Journal.get(selected);
		var choices = known && selected != MEMORY ? Journal.variants(selected) : List.<Entry>of();
		Entry entry = choices.size() > 1 ? choices.get(variant) : root;
		var leaves = new ArrayList<Leaf>();
		if (known && !entry.diagrams().isEmpty()) {
			for (var diagram : entry.diagrams()) {
				var notes = new ArrayList<Component>();
				if (selected == 70) notes.add(root.lines().getFirst());
				if (selected == 50 && diagram instanceof Diagram.Grid) notes.add(entry.lines().getFirst());
				notes.addAll(diagram.notes());
				addLeaves(leaves, diagram.title(), diagram, notes);
			}
		} else {
			var heading = choices.size() > 1 ? entry.title() : label(BRANCH_NAMES[entry.branch()]);
			addLeaves(leaves, heading, null, known ? entry.lines() : Journal.hints(selected, menu.samples()));
		}
		int index = Math.min(page, leaves.size() - 1);
		return new Spread(selected, variant, index, leaves.size(), known, entry, choices, leaves.get(index));
	}

	private void addLeaves(List<Leaf> leaves, Component title, @Nullable Diagram diagram, List<Component> notes) {
		var lines = new ArrayList<FormattedCharSequence>();
		for (var note : notes) lines.addAll(font.split(note, 155));
		int start = 0;
		if (diagram != null) {
			start = diagram instanceof Diagram.Grid ? Math.min(4, lines.size()) : 0;
			leaves.add(new Leaf(title, diagram, lines.subList(0, start)));
			if (start == lines.size()) return;
		}
		do {
			int end = Math.min(start + LINES, lines.size());
			leaves.add(new Leaf(title, null, lines.subList(start, end)));
			start = end;
		} while (start < lines.size());
	}

	private static final int SPINE = WIDTH / 2;
	private static final int EDGE = 13, TOP = 14, BOTTOM = 215;

	private void drawArticle(GuiGraphicsExtractor g, int x, int y) {
		ingredientTooltip = null;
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
			if (node == MEMORY) drawMemoryIllustration(g, known);
			else drawPlate(g, spread, x, y);
			return;
		}
		g.text(font, fittedTitle(134), 211, 24, INK, false);
		g.fill(211, 43, 367, 44, BRASS);
		if (node != MEMORY) ribbon(g, 352, 22, menu.bookmark() == node);
		if (node == MEMORY) {
			paragraph(g, label(known ? "memory.story" : "memory.hint"), 211, 53, 155, INK);
		} else drawRecord(g, spread, x, y);
	}

	private void drawMemoryIllustration(GuiGraphicsExtractor graphics, boolean known) {
		drawIllustrationFrame(graphics, 164);
		drawIsland(graphics, MEMORY, 99, 110, 1.65f, !known);
		var pose = graphics.pose();
		pose.pushMatrix().translate(99, 103).scale(1.35f);
		guardSign(graphics, 0, 0, known ? INK : BRASS);
		pose.popMatrix();
		paragraph(graphics, label(known ? "memory.record" : "memory.empty"), 24, 174, 150, INK);
	}

	private void drawPlate(GuiGraphicsExtractor graphics, Spread spread, int x, int y) {
		boolean hasVariants = spread.choices.size() > 1;
		boolean showStatus = unstudied(spread.node) || studied(spread.node);
		int bottom = hasVariants || showStatus ? 163 : 174;
		drawIllustrationFrame(graphics, bottom);
		int center = (52 + bottom) / 2;
		boolean gray = unstudied(spread.node);
		var item = spread.entry.icon().getDefaultInstance();
		boolean desk = item.is(Izbornik.TABLE_ITEM) && !gray;
		drawIsland(graphics, spread.node, 99, center + 6, desk ? 2.35f : 1.6f, gray);
		if (desk) {
			// The oversized GUI model gets its own render target at the size of the illustration.
			item.set(DataComponents.ITEM_MODEL, TABLE_PLATE);
			graphics.item(item, 91, center - 23);
		} else {
			drawLargeItem(graphics, item, 81, center - 26, gray);
		}
		if (hasVariants) {
			var caption = !spread.entry.diagrams().isEmpty() && spread.entry.diagrams().getFirst() instanceof Diagram.Rite rite && rite.small()
				? rite.result().hint() : spread.entry.title();
			centered(graphics, fit(caption, 151), 99, 175, INK);
			pager(graphics, x, y, 99, VARIANT_PAGER_Y, spread.variant, spread.choices.size(), INK);
		} else if (showStatus) centered(graphics, status(spread.node), 99, 182, INK);
	}

	private static void drawIllustrationFrame(GuiGraphicsExtractor graphics, int bottom) {
		graphics.fill(23, 51, 175, bottom, 0xffb89a6b);
		graphics.fill(24, 52, 174, bottom - 1, 0xffdfc599);
	}

	private void drawRecord(GuiGraphicsExtractor g, Spread spread, int x, int y) {
		var leaf = spread.leaf;
		var heading = fit(leaf.title, 155);
		int top = 67;
		if (leaf.diagram != null) {
			centered(g, heading, 289, 51, SELECTED);
			ingredientTooltip = new RecipePage(g, font, x, y, ticks).draw(leaf.diagram);
			top = 159;
		} else {
			g.text(font, heading, 211, 52, SELECTED, false);
		}
		for (int i = 0; i < leaf.lines.size(); i++) {
			g.text(font, leaf.lines.get(i), 211, top + 10 * i, INK, false);
		}
		if (spread.count > 1) pager(g, x, y, 290, 209, spread.page, spread.count, INK);
	}

	private int choiceAt(int x, int y) {
		if (!article || !unlocked(selected)) return -1;
		int count = Journal.variants(selected).size();
		if (variant > 0 && inside(x, y, 55, VARIANT_PAGER_Y - 8, 20, 17)) return variant - 1;
		if (variant + 1 < count && inside(x, y, 123, VARIANT_PAGER_Y - 8, 20, 17)) return variant + 1;
		return -1;
	}

	public int selectedVariant() { return Journal.variants(selected).get(variant).id(); }

	public @Nullable Diagram displayedDiagram() {
		return article ? layout().leaf().diagram() : null;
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
		pose.pushMatrix().translate(x, y).scale(2.25f);
		if (gray) BookInk.draw(graphics, item, 0, 0, null);
		else graphics.item(item, 0, 0);
		pose.popMatrix();
	}

	private Component articleTooltip(int x, int y) {
		if (ingredientTooltip != null) return ingredientTooltip;
		if (backHit(x, y)) return label("atlas.back");
		if (current != null && current.choices.size() > 1 && inside(x, y, 23, 171, 152, 13)) return current.entry.title();
		if (choiceAt(x, y) >= 0) return Journal.variants(selected).get(choiceAt(x, y)).title();
		if (inside(x, y, 45, 18, 136, 21)) return nodeLabel(selected);
		if (!showingMemory() && bookmarkHit(x, y)) return label(menu.bookmark() == selected ? "unmark" : "mark");
		return null;
	}

	private Component nodeLabel(int node) {
		return Journal.get(node).title();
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
		if (friendFrame.containsPoint((int) Math.floor(event.x()), (int) Math.floor(event.y()))) {
			friend.invite(minecraft, ticks, animation);
			return true;
		}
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
			} else if (!showingMemory() && bookmarkHit(x, y)) toggleBookmark();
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
			zoom = OVERVIEW_ZOOM;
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
		double next = Math.clamp(zoom * Math.pow(1.2, scrollY), OVERVIEW_ZOOM, 2.25);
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
