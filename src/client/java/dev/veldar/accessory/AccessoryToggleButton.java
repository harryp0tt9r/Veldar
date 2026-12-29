package dev.veldar.accessory;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;

public final class AccessoryToggleButton extends Button {
	public static final int X = 64;
	public static final int Y = 10;
	private static final int SIZE = 9;
	private static final Component LABEL = Component.translatable("menu.veldar.accessories");

	private boolean expanded;

	public AccessoryToggleButton(int left, int top, OnPress press) {
		super(left + X, top + Y, SIZE, SIZE, LABEL, press, DEFAULT_NARRATION);
		setTooltip(Tooltip.create(LABEL));
	}

	public void setExpanded(boolean expanded) {
		this.expanded = expanded;
		setMessage(Component.translatable(expanded ? "menu.veldar.accessories.collapse" : "menu.veldar.accessories.expand"));
		setTooltip(Tooltip.create(getMessage()));
	}

	@Override
	public void extractContents(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
		int x = getX();
		int y = getY();
		int rim = isHoveredOrFocused() ? 0xffeeeeee : 0xffa0a0a0;
		graphics.fill(x + 2, y, x + 7, y + 9, rim);
		graphics.fill(x + 1, y + 1, x + 8, y + 8, rim);
		graphics.fill(x, y + 2, x + 9, y + 7, rim);
		graphics.fill(x + 2, y + 2, x + 7, y + 7, 0xff282828);
		graphics.fill(x + 3, y + 4, x + 6, y + 5, rim);
		if (!expanded) graphics.fill(x + 4, y + 3, x + 5, y + 6, rim);
	}
}
