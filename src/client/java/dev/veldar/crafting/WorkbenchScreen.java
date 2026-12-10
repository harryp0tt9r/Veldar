package dev.veldar.crafting;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;

public final class WorkbenchScreen extends StationScreen<WorkbenchMenu> {
	private Button craft;

	public WorkbenchScreen(WorkbenchMenu menu, Inventory inventory, Component title) {
		super(menu, inventory, title);
	}

	@Override
	protected void init() {
		super.init();
		craft = addRenderableWidget(Button.builder(Component.translatable("menu.veldar.workbench.craft"),
			button -> minecraft.gameMode.handleInventoryButtonClick(menu.containerId, WorkbenchMenu.CRAFT_BUTTON))
			.bounds(leftPos + 49, topPos + 62, 78, 16).build());
		craft.active = menu.status() == WorkbenchMenu.READY;
	}

	@Override
	protected void containerTick() {
		super.containerTick();
		craft.active = menu.status() == WorkbenchMenu.READY;
	}

	@Override
	protected void drawStation(GuiGraphicsExtractor graphics) {
		int status = menu.status();
		int price = menu.priceCenti();
		String ether = price % 100 == 0 ? Integer.toString(price / 100)
			: price / 100 + "." + (price % 100 < 10 ? "0" : "") + price % 100;

		Component label = switch (status) {
			case WorkbenchMenu.READY -> Component.translatable("menu.veldar.workbench.ether", ether);
			case WorkbenchMenu.NO_ETHER -> Component.translatable("menu.veldar.workbench.no_ether", ether);
			case WorkbenchMenu.OUTPUT_BLOCKED -> Component.translatable("menu.veldar.workbench.output_blocked");
			default -> Component.translatable("menu.veldar.workbench.no_recipe");
		};
		graphics.text(font, label, leftPos + (imageWidth - font.width(label)) / 2, topPos + 51, 0xff383130, false);
	}
}
