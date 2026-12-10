package dev.veldar.crafting;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.Slot;

abstract class StationScreen<T extends StationMenu> extends AbstractContainerScreen<T> {
	StationScreen(T menu, Inventory inventory, Component title) {
		super(menu, inventory, title, 176, 174);
	}

	@Override
	public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
		super.extractBackground(graphics, mouseX, mouseY, delta);
		rect(graphics, 0, 0, imageWidth, imageHeight, 0xff29272c);
		rect(graphics, 1, 1, imageWidth - 2, imageHeight - 2, 0xff7c7370);
		rect(graphics, 2, 2, imageWidth - 4, imageHeight - 4, 0xffd0c6b7);
		rect(graphics, 5, 20, imageWidth - 10, 59, 0xffb3a799);

		for (Slot slot : menu.slots) drawSlot(graphics, slot.x, slot.y);
		drawStation(graphics);
	}

	private void drawSlot(GuiGraphicsExtractor graphics, int x, int y) {
		rect(graphics, x - 1, y - 1, 18, 18, 0xffe6d9c4);
		rect(graphics, x - 1, y - 1, 17, 17, 0xff5d5552);
		rect(graphics, x, y, 16, 16, 0xff8e8581);
	}

	protected abstract void drawStation(GuiGraphicsExtractor graphics);

	final void rect(GuiGraphicsExtractor graphics, int x, int y, int width, int height, int color) {
		graphics.fill(leftPos + x, topPos + y, leftPos + x + width, topPos + y + height, color);
	}
}
