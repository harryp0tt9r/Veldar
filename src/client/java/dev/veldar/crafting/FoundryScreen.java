package dev.veldar.crafting;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.Inventory;

public final class FoundryScreen extends AbstractContainerScreen<FoundryMenu> {
	private static final Identifier PANEL = Identifier.fromNamespaceAndPath("veldar", "textures/gui/container/small_foundry.png");
	private static final Identifier HEAT = Identifier.fromNamespaceAndPath("veldar", "textures/gui/container/small_foundry_heat.png");
	private static final int LABEL_COLOR = 0xfff3dcc3;
	private static final int FLAME_FRAMES = 3;
	private static final int FLAME_WIDTH = 25;
	private static final int RUNNER_LENGTH = 40;
	private int flameTicks;

	public FoundryScreen(FoundryMenu menu, Inventory inventory, Component title) {
		super(menu, inventory, title, 176, 174);
	}

	@Override
	protected void containerTick() {
		if (menu.heatFraction() > 0) flameTicks = (flameTicks + 1) % (4 * FLAME_FRAMES);
		else flameTicks = 0;
	}

	@Override
	public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
		super.extractBackground(graphics, mouseX, mouseY, delta);
		graphics.blit(RenderPipelines.GUI_TEXTURED, PANEL, leftPos, topPos, 0, 0,
			imageWidth, imageHeight, imageWidth, imageHeight);

		int heat = Math.round(14 * menu.heatFraction());
		if (heat > 0) {
			drawHeat(graphics, 84, 36, flameTicks / 4 * FLAME_WIDTH, 0, FLAME_WIDTH, 30);
			drawHeat(graphics, 70, 73 - heat, 117, 15 - heat, 3, heat);
		}
		int progress = Math.round(RUNNER_LENGTH * menu.progressFraction());
		if (progress > 0) drawHeat(graphics, 95, 49, 75, 0, progress, 17);
	}

	private void drawHeat(GuiGraphicsExtractor graphics, int x, int y, int u, int v, int width, int height) {
		graphics.blit(RenderPipelines.GUI_TEXTURED, HEAT, leftPos + x, topPos + y, u, v, width, height, 128, 34);
	}

	@Override
	protected void extractLabels(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
		graphics.text(font, title, (imageWidth - font.width(title)) / 2, 8, LABEL_COLOR, false);
		graphics.text(font, playerInventoryTitle, 8, 82, LABEL_COLOR, false);
	}

	@Override
	protected void extractTooltip(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
		super.extractTooltip(graphics, mouseX, mouseY);
		if (hoveredSlot == null && menu.getCarried().isEmpty() && isHovering(77, 41, 52, 26, mouseX, mouseY)) {
			graphics.setTooltipForNextFrame(Component.translatable("menu.veldar.foundry.progress",
				Math.round(100 * menu.progressFraction())), mouseX, mouseY);
		}
	}
}
