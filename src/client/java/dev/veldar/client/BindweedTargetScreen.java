package dev.veldar.client;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.mojang.blaze3d.platform.InputConstants;

import org.jspecify.annotations.Nullable;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;

import dev.veldar.net.BindweedTargetRequestPayload;
import dev.veldar.net.BindweedTargetViewPayload;
import dev.veldar.net.BindweedTargetViewPayload.Status;

/** Chooses the target for the next search. The marked choice always comes from the server. */
public final class BindweedTargetScreen extends Screen {
	private static final String TEXT = "veldar.bindweed_target.";
	private static final int OPTIONS_PER_PAGE = 10;
	private static final int TIMEOUT = 100;
	private static final Component ENTER = Component.translatable("key.keyboard.enter");
	private static final Component ESCAPE = Component.translatable("key.keyboard.escape");
	private static final int INK = 0xFFF0E8D5;
	private static final int SUBTLE = 0xFFB0BDB3;
	private static final int GOLD = 0xFFEAC977;
	private static final int GREEN = 0xFF8EE6AE;
	private static final int WARNING = 0xFFFFB27F;

	private record Option(Optional<String> ore, Component name, ItemStack icon) {
	}

	private record Point(int x, int y) {
		boolean within(double mouseX, double mouseY, int halfSize) {
			return Math.abs(mouseX - x) <= halfSize && Math.abs(mouseY - y) <= halfSize;
		}
	}

	private final AbilityScreen parent;
	private final UUID instance;
	private final List<Option> options = new ArrayList<>();
	private Optional<String> saved = Optional.empty();
	private @Nullable UUID requestId;
	private int pendingTicks;
	private int highlighted;
	private Status status = Status.OK;
	private boolean timedOut;
	private boolean loaded;

	private BindweedTargetScreen(AbilityScreen parent, UUID instance) {
		super(text("title"));
		this.parent = parent;
		this.instance = instance;
	}

	static void register() {
		ClientPlayNetworking.registerGlobalReceiver(BindweedTargetViewPayload.TYPE, (payload, context) -> {
			if (context.client().gui.screen() instanceof BindweedTargetScreen screen) screen.receive(payload);
		});
	}

	static boolean available() {
		return ClientPlayNetworking.canSend(BindweedTargetRequestPayload.TYPE);
	}

	static void open(AbilityScreen parent, UUID instance) {
		if (!available()) return;
		var screen = new BindweedTargetScreen(parent, instance);
		Minecraft.getInstance().gui.setScreen(screen);
		screen.request(false, Optional.empty());
	}

	private void request(boolean write, Optional<String> ore) {
		if (!available()) {
			timedOut = true;
			return;
		}
		requestId = UUID.randomUUID();
		pendingTicks = TIMEOUT;
		timedOut = false;
		status = Status.OK;
		ClientPlayNetworking.send(new BindweedTargetRequestPayload(requestId, instance, write, ore));
	}

	private void receive(BindweedTargetViewPayload view) {
		if (!view.requestId().equals(requestId)) return;
		requestId = null;
		pendingTicks = 0;
		timedOut = false;
		boolean firstView = !loaded;
		loaded = true;
		saved = view.saved();
		status = view.status();
		var previous = firstView || options.isEmpty() ? saved : options.get(highlighted).ore();
		options.clear();
		if (status != Status.ARTIFACT_UNAVAILABLE) {
			options.add(new Option(Optional.empty(), text("automatic"), new ItemStack(Items.COMPASS)));
			for (BindweedTargetViewPayload.Ore ore : view.ores()) {
				Component blockName = BuiltInRegistries.BLOCK.getOptional(ore.block())
					.map(Block::getName).orElseGet(() -> Component.literal(ore.id()));
				Component name = Component.translatableWithFallback(TEXT + "ore." + ore.id(), blockName.getString());
				ItemStack icon = ore.icon().flatMap(BuiltInRegistries.ITEM::getOptional)
					.orElse(Items.RAW_IRON).getDefaultInstance();
				options.add(new Option(Optional.of(ore.id()), name, icon));
			}
		}
		highlighted = Math.max(0, indexOf(previous));
	}

	private int indexOf(Optional<String> ore) {
		for (int index = 0; index < options.size(); index++) {
			if (options.get(index).ore().equals(ore)) return index;
		}
		return -1;
	}

	@Override
	public void tick() {
		if (pendingTicks > 0 && --pendingTicks == 0) {
			// The latest reply still applies until the player sends a new request or leaves the screen.
			timedOut = true;
		}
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

	@Override
	public boolean keyPressed(KeyEvent event) {
		switch (event.key()) {
			case InputConstants.KEY_LEFT, InputConstants.KEY_UP -> shift(-1);
			case InputConstants.KEY_RIGHT, InputConstants.KEY_DOWN -> shift(1);
			case InputConstants.KEY_RETURN, InputConstants.KEY_NUMPADENTER -> confirm();
			default -> {
				return super.keyPressed(event);
			}
		}
		return true;
	}

	private void shift(int delta) {
		if (!options.isEmpty()) highlighted = Math.floorMod(highlighted + delta, options.size());
	}

	private void confirm() {
		if (pendingTicks > 0) return;
		if (timedOut && options.isEmpty()) request(false, Optional.empty());
		else if (!options.isEmpty()) request(true, options.get(highlighted).ore());
	}

	@Override
	public void mouseMoved(double mouseX, double mouseY) {
		super.mouseMoved(mouseX, mouseY);
		int hit = hit(mouseX, mouseY);
		if (hit >= 0) highlighted = hit;
	}

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
		if (event.button() == InputConstants.MOUSE_BUTTON_LEFT) {
			int hit = hit(event.x(), event.y());
			if (hit >= 0) {
				highlighted = hit;
				confirm();
				return true;
			}
			if (pageCount() > 1) {
				if (pageArrow(-1).within(event.x(), event.y(), 9)) return movePage(-1);
				if (pageArrow(1).within(event.x(), event.y(), 9)) return movePage(1);
			}
		}
		return super.mouseClicked(event, doubleClick);
	}

	private boolean movePage(int delta) {
		int current = pageStart() / OPTIONS_PER_PAGE;
		highlighted = Math.floorMod(current + delta, pageCount()) * OPTIONS_PER_PAGE;
		return true;
	}

	private int pageCount() {
		return Math.ceilDiv(options.size(), OPTIONS_PER_PAGE);
	}

	private int pageStart() {
		return highlighted / OPTIONS_PER_PAGE * OPTIONS_PER_PAGE;
	}

	private int pageSize() {
		return Math.min(OPTIONS_PER_PAGE, options.size() - pageStart());
	}

	private int centerX() {
		return width / 2;
	}

	private int centerY() {
		return (height - 16) / 2;
	}

	private int radius() {
		return Math.clamp(Math.min((height - 94) / 2, (width - 48) / 2), 39, 93);
	}

	private int tileHalf() {
		return radius() < 55 ? 11 : 14;
	}

	private Point position(int slot) {
		double angle = 2 * Math.PI * slot / pageSize();
		return new Point(centerX() + (int) Math.round(Math.sin(angle) * radius()),
			centerY() - (int) Math.round(Math.cos(angle) * radius()));
	}

	private Point pageArrow(int direction) {
		return new Point(centerX() + 42 * direction, height - 33);
	}

	private int hit(double x, double y) {
		for (int slot = 0; slot < pageSize(); slot++) {
			if (position(slot).within(x, y, tileHalf())) return pageStart() + slot;
		}
		return -1;
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
		super.extractRenderState(graphics, mouseX, mouseY, delta);
		graphics.centeredText(font, title, centerX(), 12, INK);
		if (options.isEmpty()) {
			drawStatus(graphics);
			return;
		}

		for (int slot = 0; slot < pageSize(); slot++) {
			int index = pageStart() + slot;
			drawOption(graphics, position(slot), options.get(index), index == highlighted);
		}
		Component name = options.get(highlighted).name();
		List<FormattedCharSequence> lines = font.split(name, Math.max(56, radius() * 2 - 42));
		int top = centerY() - (lines.size() == 1 ? 4 : 9);
		for (int line = 0; line < Math.min(2, lines.size()); line++) {
			FormattedCharSequence text = lines.get(line);
			graphics.text(font, text, centerX() - font.width(text) / 2, top + line * 10, INK);
		}

		if (pageCount() > 1) {
			graphics.centeredText(font, Component.literal("◀"), pageArrow(-1).x(), height - 37, INK);
			graphics.centeredText(font, Component.literal("▶"), pageArrow(1).x(), height - 37, INK);
			graphics.centeredText(font, Component.literal((pageStart() / OPTIONS_PER_PAGE + 1) + " / " + pageCount()),
				centerX(), height - 37, SUBTLE);
		}
		drawStatus(graphics);
		graphics.centeredText(font, text("controls", ENTER, ESCAPE), centerX(), height - 12, SUBTLE);
	}

	private void drawOption(GuiGraphicsExtractor graphics, Point at, Option option, boolean focused) {
		int half = tileHalf();
		int x = at.x() - half;
		int y = at.y() - half;
		int size = half * 2;
		graphics.fill(x, y, x + size, y + size, focused ? 0xFF374736 : 0xFF1E2B27);
		graphics.outline(x, y, size, size, focused ? GOLD : 0xFF596C5D);
		graphics.item(option.icon(), at.x() - 8, at.y() - 8);
		if (saved.equals(option.ore())) {
			graphics.fill(x + size - 7, y + 2, x + size - 2, y + 7, GREEN);
		}
	}

	private void drawStatus(GuiGraphicsExtractor graphics) {
		Component status;
		int color = SUBTLE;
		if (pendingTicks > 0) status = text(loaded ? "saving" : "loading");
		else if (timedOut) {
			status = options.isEmpty() ? text("retry", ENTER) : text("timeout");
			color = WARNING;
		} else if (this.status != Status.OK) {
			status = text(this.status == Status.ORE_UNAVAILABLE ? "ore_rejected" : "artifact_rejected");
			color = WARNING;
		} else {
			int index = indexOf(saved);
			if (index >= 0) {
				status = text("saved", options.get(index).name());
				color = GREEN;
			} else {
				String previous = saved.orElse("");
				status = text("unavailable", Component.translatableWithFallback(TEXT + "ore." + previous, previous));
				color = WARNING;
			}
		}
		graphics.centeredText(font, font.split(status, width - 18).getFirst(), centerX(),
			options.isEmpty() ? centerY() : height - 23, color);
	}

	private static Component text(String key, Object... args) {
		return Component.translatable(TEXT + key, args);
	}
}
