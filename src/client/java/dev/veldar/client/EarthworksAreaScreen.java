package dev.veldar.client;

import java.util.EnumMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;

import dev.veldar.net.EarthworksAreaRequestPayload;
import dev.veldar.net.EarthworksAreaViewPayload;
import dev.veldar.rumble.EarthworksArea;

/** Selects the next Earth Rumble footprint without activating the shovel. */
public final class EarthworksAreaScreen extends Screen {
	private static final String TEXT = "veldar.abilities.area.";
	private final AbilityScreen parent;
	private final UUID instance;
	private final Map<EarthworksArea, Button> buttons = new EnumMap<>(EarthworksArea.class);
	private @Nullable EarthworksArea selected;
	private @Nullable UUID requestId;
	private int pendingTicks;
	private boolean unavailable;
	private boolean timedOut;
	private int top;
	private int cellSize;

	private EarthworksAreaScreen(AbilityScreen parent, UUID instance) {
		super(text("title"));
		this.parent = parent;
		this.instance = instance;
	}

	static void register() {
		ClientPlayNetworking.registerGlobalReceiver(EarthworksAreaViewPayload.TYPE, (payload, context) -> {
			if (context.client().gui.screen() instanceof EarthworksAreaScreen screen) screen.receive(payload);
		});
	}

	static boolean available() {
		return ClientPlayNetworking.canSend(EarthworksAreaRequestPayload.TYPE);
	}

	static void open(AbilityScreen parent, UUID instance) {
		if (!available()) return;
		var screen = new EarthworksAreaScreen(parent, instance);
		Minecraft.getInstance().gui.setScreen(screen);
		screen.request(Optional.empty());
	}

	private void request(Optional<String> area) {
		if (!available()) return;
		requestId = UUID.randomUUID();
		pendingTicks = 100;
		timedOut = false;
		refreshButtons();
		ClientPlayNetworking.send(new EarthworksAreaRequestPayload(requestId, instance, area));
	}

	private void receive(EarthworksAreaViewPayload view) {
		if (!view.requestId().equals(requestId)) return;
		requestId = null;
		pendingTicks = 0;
		timedOut = false;
		selected = view.accepted() ? EarthworksArea.CODEC.byName(view.area()) : null;
		unavailable = selected == null;
		refreshButtons();
	}

	@Override
	protected void init() {
		buttons.clear();
		EarthworksArea[] areas = EarthworksArea.values();
		int columns = width >= 205 ? 3 : 2;
		int rows = Math.ceilDiv(areas.length, columns);
		int buttonWidth = Math.min(80, (width - 30 - (columns - 1) * 8) / columns);
		int step = Math.clamp((height - 70) / rows, 32, 54);
		top = Math.max(32, (height - 12 - rows * step) / 2);
		cellSize = Math.min(8, (step - 22) / 3);
		for (int index = 0; index < areas.length; index++) {
			EarthworksArea area = areas[index];
			int row = index / columns;
			int count = Math.min(columns, areas.length - row * columns);
			int left = (width - count * buttonWidth - (count - 1) * 8) / 2;
			int x = left + index % columns * (buttonWidth + 8);
			int y = top + (row + 1) * step - 20;
			Button button = Button.builder(label(area, false), ignored -> request(Optional.of(area.getSerializedName())))
				.bounds(x, y, buttonWidth, 20).build();
			buttons.put(area, addRenderableWidget(button));
		}
		addRenderableWidget(Button.builder(Component.translatable("gui.back"), button -> onClose())
			.bounds(width / 2 - 40, height - 26, 80, 20).build());
		refreshButtons();
	}

	private void refreshButtons() {
		buttons.forEach((area, button) -> {
			button.active = selected != null && pendingTicks == 0 && area != selected;
			button.setMessage(label(area, area == selected));
		});
	}

	@Override
	public void tick() {
		if (pendingTicks > 0 && --pendingTicks == 0) {
			timedOut = true;
			refreshButtons();
		}
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
		super.extractRenderState(graphics, mouseX, mouseY, delta);
		graphics.centeredText(font, title, width / 2, top - 28, 0xFFFFFFFF);
		String status = pendingTicks > 0 ? (selected == null ? "loading" : "saving")
			: timedOut ? "timeout" : unavailable ? "unavailable" : "dimensions";
		graphics.centeredText(font, text(status), width / 2, top - 14, timedOut || unavailable ? 0xFFFFC46B : 0xFFCCD4DE);
		buttons.forEach((area, button) -> drawArea(graphics, area, button));
	}

	private void drawArea(GuiGraphicsExtractor graphics, EarthworksArea area, Button button) {
		int left = button.getX() + (button.getWidth() - 3 * cellSize) / 2;
		for (int row = 0; row < 3; row++) {
			for (int column = 0; column < 3; column++) {
				int x = left + column * cellSize;
				int y = button.getY() - 2 - (row + 1) * cellSize;
				boolean filled = row < area.length() && Math.abs(column - 1) <= area.width() / 2;
				int color = filled ? (area == selected ? 0xFFFFC46B : 0xFFB8C6D9) : 0xFF37424B;
				graphics.fill(x, y, x + cellSize - 1, y + cellSize - 1, color);
			}
		}
	}

	private static Component label(EarthworksArea area, boolean selected) {
		String dimensions = area.width() + "×" + area.length();
		return Component.literal(selected ? "✓ " + dimensions : dimensions);
	}

	private static Component text(String key) {
		return Component.translatable(TEXT + key);
	}

	@Override
	public void onClose() {
		minecraft.gui.setScreen(parent);
		parent.refresh();
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}
}
