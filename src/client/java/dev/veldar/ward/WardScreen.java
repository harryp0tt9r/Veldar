package dev.veldar.ward;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.input.InputWithModifiers;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.world.entity.player.Inventory;

public final class WardScreen extends AbstractContainerScreen<WardMenu> {
	private static final int PAPER = 0xffe6d6aa;
	private static final int BRASS = 0xff9a754e;
	private static final int CASE = 0xff282527;
	private static final int SOCKET = 0xff171619;
	private static final int LINE = 0xff695445;

	public WardScreen(WardMenu menu, Inventory inventory, Component title) {
		super(menu, inventory, title, 176, 236);
	}

	@Override
	protected void init() {
		super.init();
		addRenderableWidget(new Switch("spawn", WardMenu.SPAWN, 74));
		addRenderableWidget(new Switch("hostile", WardMenu.HOSTILE, 88));
		addRenderableWidget(new Switch("neutral", WardMenu.NEUTRAL, 102));
		addRenderableWidget(new Switch("scope_all", WardMenu.BY_ANY_PLAYER, 116));
		addRenderableWidget(Button.builder(text("preview"), button -> click(WardMenu.PREVIEW))
			.bounds(leftPos + 8, topPos + 131, imageWidth - 16, 14).build());
	}

	private void click(int id) {
		if (minecraft.gameMode != null) minecraft.gameMode.handleInventoryButtonClick(menu.containerId, id);
	}

	private static Component text(String key) {
		return Component.translatable("menu.veldar.ward." + key);
	}

	@Override
	protected void extractLabels(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
		graphics.text(font, title, (imageWidth - font.width(title)) / 2, 8, PAPER, false);
		graphics.text(font, playerInventoryTitle, 8, WardMenu.INVENTORY_TOP - 10, PAPER, false);
	}

	@Override
	public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
		super.extractBackground(graphics, mouseX, mouseY, delta);
		graphics.fill(leftPos, topPos, leftPos + imageWidth, topPos + imageHeight, BRASS);
		graphics.fill(leftPos + 2, topPos + 2, leftPos + imageWidth - 2, topPos + imageHeight - 2, CASE);
		graphics.fill(leftPos + 8, topPos + 20, leftPos + imageWidth - 8, topPos + 72, SOCKET);
		extractFlow(graphics);
		for (var slot : menu.slots) {
			int x = leftPos + slot.x;
			int y = topPos + slot.y;
			graphics.fill(x - 1, y - 1, x + 17, y + 17, BRASS);
			graphics.fill(x, y, x + 16, y + 16, CASE);
		}
	}

	private void extractFlow(GuiGraphicsExtractor graphics) {
		int start = leftPos + WardMenu.INPUT_SLOT_X + 17;
		int end = leftPos + WardMenu.OUTPUT_SLOT_X - 4;
		int join = (start + end) / 2 - 8;
		int primary = topPos + WardMenu.PRIMARY_SLOT_Y + 8;
		int reserve = topPos + WardMenu.RESERVE_SLOT_Y + 8;
		int output = topPos + WardMenu.OUTPUT_SLOT_Y + 8;
		graphics.fill(start, primary, join + 1, primary + 1, LINE);
		graphics.fill(start, reserve, join + 1, reserve + 1, LINE);
		graphics.fill(join, primary, join + 1, reserve + 1, LINE);
		graphics.fill(join, output, end, output + 1, BRASS);
		for (int step = 0; step < 3; step++) {
			int x = end - 3 + step;
			graphics.fill(x, output - 3 + step, x + 1, output - 2 + step, BRASS);
			graphics.fill(x, output + 3 - step, x + 1, output + 4 - step, BRASS);
		}
	}

	private final class Switch extends AbstractButton {
		private final int id;

		Switch(String label, int id, int y) {
			super(leftPos + 8, topPos + y, imageWidth - 16, 13, text(label));
			this.id = id;
		}

		@Override
		public void onPress(InputWithModifiers input) {
			click(id);
		}

		@Override
		protected MutableComponent createNarrationMessage() {
			return wrapDefaultNarrationMessage(getMessage().copy().append(" ")
				.append(text(menu.enabled(id) ? "on" : "off")));
		}

		@Override
		protected void updateWidgetNarration(NarrationElementOutput output) {
			defaultButtonNarrationText(output);
		}

		@Override
		protected void extractContents(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
			int x = getX();
			int y = getY();
			int track = x + getWidth() - 28;
			boolean enabled = menu.enabled(id);
			if (isHoveredOrFocused()) graphics.fill(x, y, x + getWidth(), y + getHeight(), 0xff413635);
			graphics.text(font, getMessage(), x + 3, y + 3, PAPER, false);
			graphics.fill(track, y + 1, track + 25, y + 12, BRASS);
			graphics.fill(track + 1, y + 2, track + 24, y + 11, enabled ? 0xff407969 : SOCKET);
			int thumb = track + (enabled ? 15 : 2);
			graphics.fill(thumb, y + 3, thumb + 8, y + 10, enabled ? 0xffe1f3ca : 0xff8a817f);
		}
	}
}
