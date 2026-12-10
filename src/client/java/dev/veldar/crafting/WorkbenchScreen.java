package dev.veldar.crafting;

import java.util.List;

import org.jspecify.annotations.Nullable;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.ImageButton;
import net.minecraft.client.gui.components.Tooltip;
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
	private static final Identifier SELECTOR = Identifier.fromNamespaceAndPath("veldar", "textures/gui/container/magical_workbench_selector.png");
	private static final Identifier FLASK = Identifier.fromNamespaceAndPath("veldar", "textures/gui/container/magical_workbench_flask.png");
	private static final Component ORDINARY = Component.translatable("menu.veldar.workbench.ordinary_recipe");
	private static final Component MAGIC = Component.translatable("menu.veldar.workbench.magic_recipe");
	private static final Component NO_ETHER = Component.translatable("menu.veldar.workbench.no_ether");
	private static final Component MISSING_CRYSTALS = Component.translatable("menu.veldar.workbench.missing_crystals");
	private static final int PANEL_WIDTH = 226;
	private static final int PANEL_HEIGHT = 188;
	private static final int VANILLA_PANEL_WIDTH = 176;
	private static final int BOOK_SIDE_MARGIN = 60;
	private static final int LABEL_COLOR = 0xfff3dcc3;
	private static final int WARNING_COLOR = 0xffffb29f;
	private static final int MAGIC_COLOR = 0xffe6c6e8;
	private static final int FLASK_X = 82;
	private static final int FLASK_Y = 24;
	private static final int FLASK_WIDTH = 11;
	private static final int FLASK_HEIGHT = 17;
	private static final int SELECTOR_WIDTH = 88;
	private static final int SELECTOR_HEIGHT = 16;
	private static final int SELECTOR_SPLIT = 48;

	private final CraftingRecipeBookComponent recipeBook;
	private ImageButton bookButton;
	private RecipeSelector selector;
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
		bookButton = addRenderableWidget(new ImageButton(20, 18, RecipeBookComponent.RECIPE_BUTTON_SPRITES,
			button -> {
				recipeBook.toggleVisibility();
				positionControls();
			}, Component.translatable("menu.veldar.workbench.recipe_book")));
		bookButton.setTooltip(Tooltip.create(bookButton.getMessage()));
		selector = addRenderableWidget(new RecipeSelector());
		positionControls();
	}

	private void positionControls() {
		leftPos = recipeBook.isVisible() && !compactBook
			? recipeBook.updateScreenPosition(bookLayoutWidth, VANILLA_PANEL_WIDTH) : (width - imageWidth) / 2;
		bookButton.setPosition(leftPos + 40, topPos + 8);
		selector.setPosition(leftPos + 132, topPos + 72);
		bookButton.visible = !bookCoversPanel();
		selector.visible = !bookCoversPanel() && menu.hasCollision();
		selector.setMessage(menu.magicSelected() ? ORDINARY : MAGIC);
	}

	@Override
	protected void containerTick() {
		super.containerTick();
		recipeBook.tick();
		positionControls();
	}

	private String etherCost() {
		int price = menu.priceCenti();
		int remainder = price % 100;
		if (remainder == 0) return Integer.toString(price / 100);
		return price / 100 + "," + (remainder < 10 ? "0" : "") + remainder;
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
		if (menu.magicSelected() && blockedRecipeHint() != null) {
			Slot output = menu.getSlot(WorkbenchMenu.RESULT);
			graphics.outline(leftPos + output.x - 1, topPos + output.y - 1, 18, 18, 0xffc67464);
		}
		if (menu.magicSelected() && menu.status() == WorkbenchMenu.READY) {
			int x = leftPos + 176;
			int y = topPos + 59;
			graphics.fill(x - 2, y, x + 3, y + 1, MAGIC_COLOR);
			graphics.fill(x, y - 2, x + 1, y + 3, MAGIC_COLOR);
		}
	}

	private void drawFlask(GuiGraphicsExtractor graphics) {
		int x = leftPos + FLASK_X;
		int y = topPos + FLASK_Y;
		int frame = lackingEther() ? FLASK_WIDTH : 0;
		graphics.blit(RenderPipelines.GUI_TEXTURED, FLASK, x, y, frame, 0,
			FLASK_WIDTH, FLASK_HEIGHT, FLASK_WIDTH * 2, FLASK_HEIGHT * 2);
		int max = menu.maxEtherCenti();
		if (max <= 0 || menu.etherCenti() <= 0) return;
		int fillRows = Mth.clamp(Math.round(13 * (menu.etherCenti() / (float) max)), 1, 13);
		int firstRow = 15 - fillRows;
		graphics.blit(RenderPipelines.GUI_TEXTURED, FLASK, x, y + firstRow, frame, FLASK_HEIGHT + firstRow,
			FLASK_WIDTH, fillRows, FLASK_WIDTH * 2, FLASK_HEIGHT * 2);
	}

	private boolean lackingEther() {
		return menu.magicSelected() && menu.etherCenti() < menu.priceCenti();
	}

	@Override
	protected void extractLabels(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
		graphics.text(font, title, 64, 8, LABEL_COLOR, false);
		graphics.text(font, playerInventoryTitle, 33, 95, LABEL_COLOR, false);
		String balance = HudNumbers.ether(menu.etherCenti()) + "/" + HudNumbers.reserve(menu.maxEtherCenti());
		graphics.text(font, balance, 95, 29, lackingEther() ? WARNING_COLOR : 0xffbde6da, false);
		if (!menu.magicSelected()) return;
		Component cost = Component.translatable("menu.veldar.workbench.ether_cost", etherCost());
		graphics.text(font, cost, 106 - font.width(cost) / 2, 79, lackingEther() ? WARNING_COLOR : MAGIC_COLOR, false);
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
		if (!hoveredSlot.hasItem() && index >= WorkbenchMenu.CRYSTAL_START && index < WorkbenchMenu.PLAYER_START) {
			graphics.setTooltipForNextFrame(Component.translatable("menu.veldar.workbench.crystal_socket"), mouseX, mouseY);
		} else if (index == WorkbenchMenu.RESULT && menu.magicSelected()) {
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

	private final class RecipeSelector extends Button {
		RecipeSelector() {
			super(0, 0, SELECTOR_WIDTH, SELECTOR_HEIGHT, MAGIC,
				button -> {
					if (menu.hasCollision()) minecraft.gameMode.handleInventoryButtonClick(menu.containerId, WorkbenchMenu.SELECT_RECIPE_BUTTON);
				}, DEFAULT_NARRATION);
		}

		@Override
		public void onClick(MouseButtonEvent event, boolean doubleClick) {
			boolean requestedMagic = event.x() >= getX() + SELECTOR_SPLIT;
			if (requestedMagic != menu.magicSelected()) super.onClick(event, doubleClick);
		}

		@Override
		protected void extractContents(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
			int x = getX();
			int y = getY();
			boolean magic = menu.magicSelected();
			graphics.blit(RenderPipelines.GUI_TEXTURED, SELECTOR, x, y, magic ? SELECTOR_WIDTH : 0,
				isHoveredOrFocused() ? SELECTOR_HEIGHT : 0, SELECTOR_WIDTH, SELECTOR_HEIGHT,
				2 * SELECTOR_WIDTH, 2 * SELECTOR_HEIGHT);
			graphics.text(font, ORDINARY, x + SELECTOR_SPLIT / 2 - font.width(ORDINARY) / 2, y + 4, magic ? 0xffbeacb9 : LABEL_COLOR, false);
			graphics.text(font, MAGIC, x + (SELECTOR_WIDTH + SELECTOR_SPLIT) / 2 - font.width(MAGIC) / 2, y + 4, magic ? 0xfff6def9 : 0xffbeacb9, false);
		}
	}
}
