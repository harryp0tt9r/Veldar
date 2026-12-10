package dev.veldar.crafting;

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
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.crafting.display.RecipeDisplay;

public final class WorkbenchScreen extends AbstractContainerScreen<WorkbenchMenu> implements RecipeUpdateListener {
	private static final Identifier PANEL = Identifier.fromNamespaceAndPath("veldar", "textures/gui/container/magical_workbench.png");
	private static final Identifier ACTION = Identifier.fromNamespaceAndPath("veldar", "textures/gui/container/magical_workbench_action.png");
	private static final int PANEL_WIDTH = 226;
	private static final int PANEL_HEIGHT = 188;
	private static final int VANILLA_PANEL_WIDTH = 176;
	private static final int BOOK_SIDE_MARGIN = 60;
	private static final int LABEL_COLOR = 0xfff3dcc3;
	private static final int ACTION_WIDTH = 30;
	private static final int ACTION_HEIGHT = 19;

	private final CraftingRecipeBookComponent recipeBook;
	private ImageButton bookButton;
	private MagicButton magicButton;
	private Component magicHint;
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
		magicButton = addRenderableWidget(new MagicButton());
		magicHint = null;
		positionControls();
		updateMagicButton();
	}

	private void positionControls() {
		leftPos = recipeBook.isVisible() && !compactBook
			? recipeBook.updateScreenPosition(bookLayoutWidth, VANILLA_PANEL_WIDTH) : (width - imageWidth) / 2;
		bookButton.setPosition(leftPos + 40, topPos + 8);
		magicButton.setPosition(leftPos + 145, topPos + 66);
		bookButton.visible = !bookCoversPanel();
		magicButton.visible = !bookCoversPanel();
	}

	@Override
	protected void containerTick() {
		super.containerTick();
		recipeBook.tick();
		positionControls();
		updateMagicButton();
	}

	private void updateMagicButton() {
		magicButton.active = menu.status() == WorkbenchMenu.READY;
		Component hint = switch (menu.status()) {
			case WorkbenchMenu.READY -> Component.translatable("menu.veldar.workbench.craft_ether", etherCost());
			case WorkbenchMenu.NO_ETHER -> Component.translatable("menu.veldar.workbench.no_ether", etherCost());
			case WorkbenchMenu.OUTPUT_BLOCKED -> Component.translatable("menu.veldar.workbench.output_blocked");
			default -> Component.translatable("menu.veldar.workbench.no_recipe");
		};
		if (!hint.equals(magicHint)) {
			magicHint = hint;
			magicButton.setTooltip(Tooltip.create(hint));
		}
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
	}

	@Override
	protected void extractLabels(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
		graphics.text(font, title, 64, 8, LABEL_COLOR, false);
		graphics.text(font, playerInventoryTitle, 33, 95, LABEL_COLOR, false);
		if (menu.status() == WorkbenchMenu.READY || menu.status() == WorkbenchMenu.NO_ETHER) {
			Component cost = Component.translatable("menu.veldar.workbench.ether", etherCost());
			int color = menu.status() == WorkbenchMenu.READY ? 0xffe6c6e8 : 0xffffb2a1;
			graphics.text(font, cost, 202 - font.width(cost), 95, color, false);
		}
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
		if (hoveredSlot != null && hoveredSlot.index == WorkbenchMenu.MAGIC_START
			&& !hoveredSlot.hasItem() && menu.getCarried().isEmpty()) {
			graphics.setTooltipForNextFrame(Component.translatable("menu.veldar.workbench.crystal_socket"), mouseX, mouseY);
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

	private final class MagicButton extends Button {
		MagicButton() {
			super(0, 0, ACTION_WIDTH, ACTION_HEIGHT, Component.translatable("menu.veldar.workbench.craft"),
				button -> minecraft.gameMode.handleInventoryButtonClick(menu.containerId, WorkbenchMenu.CRAFT_BUTTON),
				DEFAULT_NARRATION);
		}

		@Override
		protected void extractContents(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
			int frame = !active ? 0 : isHoveredOrFocused() ? 2 : 1;
			graphics.blit(RenderPipelines.GUI_TEXTURED, ACTION, getX(), getY(), frame * ACTION_WIDTH, 0,
				ACTION_WIDTH, ACTION_HEIGHT, 3 * ACTION_WIDTH, ACTION_HEIGHT);
		}
	}
}
