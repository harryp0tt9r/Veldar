package dev.veldar.izbornik;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.Inventory;
import dev.veldar.Veldar;

public final class ResearchTableScreen extends AbstractContainerScreen<ResearchTableMenu> {
	public static final int WIDTH = 300;
	public static final int HEIGHT = 232;
	public static final int BOOK_X = 132;
	public static final int BOOK_Y = 28;
	public static final int BOOK_WIDTH = 145;
	public static final int BOOK_HEIGHT = 86;
	public static final int STUDY_X = 241;
	public static final int STUDY_Y = 170;
	public static final int STUDY_WIDTH = 50;
	public static final int STUDY_HEIGHT = 20;
	private static final Identifier PANEL = Veldar.id("textures/gui/izbornik/research_table.png");

	private static final int INK = 0xfff4e5cd;
	private static final int FAINT_INK = 0xffc0b199;
	private final BookAnimation animation = new BookAnimation();
	private Button study;
	private boolean bookPresent;
	private int studyRevision;

	public ResearchTableScreen(ResearchTableMenu menu, Inventory inventory, Component title) {
		super(menu, inventory, title, WIDTH, HEIGHT);
	}

	@Override
	protected void init() {
		super.init();
		study = addRenderableWidget(new StudyButton());
		study.active = menu.hasBook() && menu.preview() != 0;
	}

	@Override
	protected void containerTick() {
		animation.tick();
		boolean hasBook = menu.hasBook();
		if (hasBook && !bookPresent) animation.open();
		if (hasBook && studyRevision != menu.studyRevision()) animation.turn(false);
		bookPresent = hasBook;
		studyRevision = menu.studyRevision();
		study.active = hasBook && menu.preview() != 0;
	}

	@Override
	public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
		super.extractBackground(graphics, mouseX, mouseY, delta);
		graphics.blit(RenderPipelines.GUI_TEXTURED, PANEL, leftPos, topPos, 0, 0, WIDTH, HEIGHT, WIDTH, HEIGHT);
		if (menu.hasBook()) {
			animation.table(graphics, leftPos + BOOK_X, topPos + BOOK_Y, BOOK_WIDTH, BOOK_HEIGHT);
		}
	}

	@Override
	protected void extractLabels(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
		graphics.text(font, title, 18, 10, INK, false);
		graphics.text(font, text("book"), 45, 32, INK, false);
		graphics.text(font, text("samples"), 21, 52, INK, false);
		graphics.text(font, playerInventoryTitle, 69, 138, 0xff38291c, false);
		if (!menu.hasBook()) {
			Component prompt = text("insert_book");
			int x = BOOK_X + (BOOK_WIDTH - font.width(prompt)) / 2;
			graphics.text(font, prompt, x, BOOK_Y + 56, FAINT_INK, false);
			return;
		}
		int mask = menu.preview();
		if (mask == 0) {
			graphics.text(font, text("no_new_samples"), 17, 125, FAINT_INK, false);
			return;
		}
		int x = 17;
		if ((mask & ~15) == 0) {
			for (int bits = mask; bits != 0; bits &= bits - 1) {
				var name = Journal.get(Integer.numberOfTrailingZeros(bits)).title();
				graphics.text(font, name, x, 125, 0xffa8dbeb, false);
				x += font.width(name) + 9;
			}
			return;
		}
		for (int bits = mask; bits != 0; bits &= bits - 1) {
			int index = Integer.numberOfTrailingZeros(bits);
			var icon = Journal.sample(index).getDefaultInstance();
			graphics.item(icon, x, 120);
			if (mouseX >= leftPos + x && mouseX < leftPos + x + 16 && mouseY >= topPos + 120 && mouseY < topPos + 136) {
				graphics.setTooltipForNextFrame(index < 4 ? Journal.get(index).title() : icon.getHoverName(), mouseX, mouseY);
			}
			x += 23;
		}
	}

	private final class StudyButton extends Button {
		StudyButton() {
			super(leftPos + STUDY_X, topPos + STUDY_Y, STUDY_WIDTH, STUDY_HEIGHT, text("study"),
				button -> minecraft.gameMode.handleInventoryButtonClick(menu.containerId, ResearchTableMenu.STUDY_BUTTON),
				DEFAULT_NARRATION);
		}

		@Override
		protected void extractContents(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
			int x = getX();
			int y = getY();
			int right = x + getWidth();
			int bottom = y + getHeight();
			boolean highlighted = active && (isHovered() || isFocused());
			graphics.fill(x, y, right, bottom, 0xff302018);
			graphics.fill(x + 1, y + 1, right - 1, bottom - 1, active ? 0xffc09862 : 0xff89694b);
			int surface = active ? (highlighted ? 0xff2d6668 : 0xff23494e) : 0xff45342b;
			graphics.fill(x + 2, y + 2, right - 2, bottom - 2, surface);
			graphics.fill(x + 2, bottom - 4, right - 2, bottom - 2, active ? 0xff1a3439 : 0xff352820);
			int labelX = x + (getWidth() - font.width(getMessage())) / 2;
			graphics.text(font, getMessage(), labelX, y + 6, active ? INK : FAINT_INK, false);
		}
	}

	private static Component text(String suffix) {
		return Component.translatable("menu.veldar.research_table." + suffix);
	}
}
