package dev.veldar.crafting;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;

public final class FoundryScreen extends StationScreen<FoundryMenu> {
	private static final int EMPTY = 0xff625958;
	private static final int MOLTEN = 0xffdf8d3c;

	public FoundryScreen(FoundryMenu menu, Inventory inventory, Component title) {
		super(menu, inventory, title);
	}

	@Override
	protected void drawStation(GuiGraphicsExtractor graphics) {
		int progress = Math.round(30 * menu.progressFraction());
		for (int row = 0; row < 11; row++) {
			int lead = Math.min(row, 10 - row);
			int start = row >= 3 && row <= 7 ? 98 : 118;
			int width = 25 + lead - (start - 98);
			rect(graphics, start, 39 + row, width, 1, EMPTY);
			int fill = Math.min(width, progress + 98 - start);
			if (fill > 0) rect(graphics, start, 39 + row, fill, 1, MOLTEN);
		}
		int heat = Math.round(12 * menu.heatFraction());
		rect(graphics, 69, 60, 4, 12, EMPTY);
		if (heat > 0) rect(graphics, 69, 72 - heat, 4, heat, MOLTEN);
	}
}
