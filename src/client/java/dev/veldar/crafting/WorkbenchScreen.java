package dev.veldar.crafting;

import java.util.List;

import org.jspecify.annotations.Nullable;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.ImageButton;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.components.WidgetSprites;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.recipebook.CraftingRecipeBookComponent;
import net.minecraft.client.gui.screens.recipebook.RecipeBookComponent;
import net.minecraft.client.gui.screens.recipebook.RecipeUpdateListener;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.crafting.display.RecipeDisplay;

import dev.veldar.hud.HudNumbers;

public final class WorkbenchScreen extends AbstractContainerScreen<WorkbenchMenu> implements RecipeUpdateListener {
	private static final Identifier PANEL = Identifier.fromNamespaceAndPath("veldar", "textures/gui/container/magical_workbench.png");
	private static final WidgetSprites BOOK_SPRITES = new WidgetSprites(
		Identifier.fromNamespaceAndPath("veldar", "workbench/book"),
		Identifier.fromNamespaceAndPath("veldar", "workbench/book_highlighted"));
	private static final Identifier FLASK = Identifier.fromNamespaceAndPath("veldar", "textures/gui/container/magical_workbench_flask.png");
	private static final Component NO_ETHER = Component.translatable("menu.veldar.workbench.no_ether");
	private static final Component MISSING_CRYSTALS = Component.translatable("menu.veldar.workbench.missing_crystals");
	private static final int PANEL_WIDTH = 226;
	private static final int PANEL_HEIGHT = 188;
	private static final int VANILLA_PANEL_WIDTH = 176;
	private static final int BOOK_SIDE_MARGIN = 60;
	private static final int LABEL_COLOR = 0xfff3dcc3;
	private static final int WARNING_COLOR = 0xffffb29f;
	private static final int FLASK_X = 82;
	private static final int FLASK_Y = 24;
	private static final int FLASK_WIDTH = 11;
	private static final int FLASK_HEIGHT = 17;
	private static final int LIQUID_ROWS = 13;
	private static final int LIQUID_BOTTOM = 15;
	private static final int SPEND_TINT = 0xffffb4be;

	private final CraftingRecipeBookComponent recipeBook;
	private ImageButton bookButton;
	private boolean compactBook;
	private int bookLayoutWidth;

	public WorkbenchScreen(WorkbenchMenu menu, Inventory inventory, Component title) {
		super(menu, inventory, title, PANEL_WIDTH, PANEL_HEIGHT);
		recipeBook = new CraftingRecipeBookComponent(menu);
	}

	@Override
	protected void init() {
		super.init();
		compactBook = width < PANEL_WIDTH + RecipeBookComponent.IMAGE_WIDTH + BOOK_SIDE_MARGIN;
		// Use the vanilla side layout with the combined panel centered around the wider workbench.
		bookLayoutWidth = compactBook ? width : width - (PANEL_WIDTH - VANILLA_PANEL_WIDTH);
		recipeBook.init(bookLayoutWidth, height, minecraft, compactBook);
		addWidget(recipeBook);
		bookButton = addRenderableWidget(new ImageButton(20, 18, BOOK_SPRITES,
			button -> {
				recipeBook.toggleVisibility();
				positionControls();
			}, Component.translatable("menu.veldar.workbench.recipe_book")));
		bookButton.setTooltip(Tooltip.create(bookButton.getMessage()));
		positionControls();
	}

	private void positionControls() {
		leftPos = recipeBook.isVisible() && !compactBook
			? recipeBook.updateScreenPosition(bookLayoutWidth, VANILLA_PANEL_WIDTH) : (width - imageWidth) / 2;
		bookButton.setPosition(leftPos + 15, topPos + 3);
		bookButton.visible = !bookCoversPanel();
	}

	@Override
	protected void containerTick() {
		super.containerTick();
		recipeBook.tick();
		positionControls();
	}

	private boolean bookCoversPanel() {
		return compactBook && recipeBook.isVisible();
	}

	@Override
	public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
		super.extractBackground(graphics, mouseX, mouseY, delta);
		if (bookCoversPanel()) return;
		graphics.blit(RenderPipelines.GUI_TEXTURED, PANEL, leftPos, topPos, 0, 0,
			imageWidth, imageHeight, imageWidth, imageHeight);
		drawFlask(graphics);
		if (menu.hasMagicPreview() && blockedRecipeHint() != null) {
			Slot output = menu.getSlot(WorkbenchMenu.MAGIC_RESULT);
			graphics.outline(leftPos + output.x - 1, topPos + output.y - 1, 18, 18, 0xffa75950);
		}
	}

	private void drawFlask(GuiGraphicsExtractor graphics) {
		int x = leftPos + FLASK_X;
		int y = topPos + FLASK_Y;
		int frame = lackingEther() ? FLASK_WIDTH : 0;
		graphics.blit(RenderPipelines.GUI_TEXTURED, FLASK, x, y, frame, 0,
			FLASK_WIDTH, FLASK_HEIGHT, FLASK_WIDTH * 2, FLASK_HEIGHT * 2);
		int max = menu.maxEtherCenti();
		int current = menu.etherCenti();
		if (max <= 0 || current <= 0) return;
		int filled = liquidRows(current, max);
		int firstRow = LIQUID_BOTTOM - filled;
		graphics.blit(RenderPipelines.GUI_TEXTURED, FLASK, x, y + firstRow, frame, FLASK_HEIGHT + firstRow,
			FLASK_WIDTH, filled, FLASK_WIDTH * 2, FLASK_HEIGHT * 2);

		int cost = menu.priceCenti();
		if (!menu.hasMagicPreview() || menu.status() != WorkbenchMenu.READY || cost <= 0) return;
		int spendRows = Math.max(1, filled - liquidRows(current - cost, max));
		graphics.blit(RenderPipelines.GUI_TEXTURED, FLASK, x, y + firstRow, FLASK_WIDTH, FLASK_HEIGHT + firstRow,
			FLASK_WIDTH, spendRows, FLASK_WIDTH * 2, FLASK_HEIGHT * 2, SPEND_TINT);
	}

	private static int liquidRows(int ether, int max) {
		return ether <= 0 ? 0 : Mth.clamp(Math.round(LIQUID_ROWS * (ether / (float) max)), 1, LIQUID_ROWS);
	}

	private boolean lackingEther() {
		return menu.hasMagicPreview() && menu.etherCenti() < menu.priceCenti();
	}

	@Override
	protected void extractLabels(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
		graphics.text(font, title, 42, 8, LABEL_COLOR, false);
		graphics.text(font, playerInventoryTitle, 33, 95, LABEL_COLOR, false);
		String balance = HudNumbers.ether(menu.etherCenti()) + "/" + HudNumbers.reserve(menu.maxEtherCenti());
		graphics.text(font, balance, 95, 29, lackingEther() ? WARNING_COLOR : 0xffbde6da, false);
		if (!menu.hasMagicPreview()) return;
		Component hint = blockedRecipeHint();
		if (hint != null) graphics.text(font, hint, 202 - font.width(hint), 95, WARNING_COLOR, false);
	}

	private @Nullable Component blockedRecipeHint() {
		return switch (menu.status()) {
			case WorkbenchMenu.NO_ETHER -> NO_ETHER;
			case WorkbenchMenu.MISSING_CRYSTALS -> MISSING_CRYSTALS;
			default -> null;
		};
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
		if (!bookCoversPanel()) extractContents(graphics, mouseX, mouseY, delta);
		graphics.nextStratum();
		recipeBook.extractRenderState(graphics, mouseX, mouseY, delta);
		graphics.nextStratum();
		extractCarriedItem(graphics, mouseX, mouseY);
		if (!bookCoversPanel()) extractTooltip(graphics, mouseX, mouseY);
		recipeBook.extractTooltip(graphics, mouseX, mouseY, bookCoversPanel() ? null : hoveredSlot);
	}

	@Override
	protected void extractTooltip(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
		super.extractTooltip(graphics, mouseX, mouseY);
		if (hoveredSlot == null || !menu.getCarried().isEmpty()) return;
		int index = hoveredSlot.index;
		if (!hoveredSlot.hasItem() && index >= WorkbenchMenu.CRYSTAL_START && index < WorkbenchMenu.MAGIC_RESULT) {
			graphics.setTooltipForNextFrame(Component.translatable("menu.veldar.workbench.crystal_socket"), mouseX, mouseY);
		} else if (index == WorkbenchMenu.MAGIC_RESULT && menu.hasMagicPreview()) {
			Component hint = blockedRecipeHint();
			if (hint != null) {
				List<Component> lines = hoveredSlot.hasItem() ? List.of(hoveredSlot.getItem().getHoverName(), hint) : List.of(hint);
				graphics.setComponentTooltipForNextFrame(font, lines, mouseX, mouseY);
			}
		}
	}

	@Override
	protected void extractSlots(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
		super.extractSlots(graphics, mouseX, mouseY);
		recipeBook.extractGhostRecipe(graphics, true);
	}

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
		if (recipeBook.mouseClicked(event, doubleClick)) {
			setFocused(recipeBook);
			positionControls();
			return true;
		}
		return bookCoversPanel() || super.mouseClicked(event, doubleClick);
	}

	@Override
	public boolean mouseDragged(MouseButtonEvent event, double deltaX, double deltaY) {
		return recipeBook.mouseDragged(event, deltaX, deltaY)
			|| bookCoversPanel() || super.mouseDragged(event, deltaX, deltaY);
	}

	@Override
	public boolean charTyped(CharacterEvent event) {
		return recipeBook.charTyped(event) || super.charTyped(event);
	}

	@Override
	public boolean keyPressed(KeyEvent event) {
		if (recipeBook.keyPressed(event)) {
			positionControls();
			return true;
		}
		return super.keyPressed(event);
	}

	@Override
	public boolean isInputCaptured() {
		return super.isInputCaptured() || recipeBook.capturesInput();
	}

	@Override
	protected boolean isHovering(int x, int y, int w, int h, double mouseX, double mouseY) {
		return !bookCoversPanel() && super.isHovering(x, y, w, h, mouseX, mouseY);
	}

	@Override
	protected boolean hasClickedOutside(double mouseX, double mouseY, int left, int top) {
		return super.hasClickedOutside(mouseX, mouseY, left, top)
			&& recipeBook.hasClickedOutside(mouseX, mouseY, left, top, imageWidth, imageHeight);
	}

	@Override
	protected void slotClicked(Slot slot, int slotId, int button, ContainerInput input) {
		super.slotClicked(slot, slotId, button, input);
		recipeBook.slotClicked(slot);
	}

	@Override
	public void recipesUpdated() {
		recipeBook.recipesUpdated();
	}

	@Override
	public void fillGhostRecipe(RecipeDisplay display) {
		recipeBook.fillGhostRecipe(display);
	}

}
