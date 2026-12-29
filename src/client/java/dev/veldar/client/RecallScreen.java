package dev.veldar.client;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;

import dev.veldar.master.Masters;
import dev.veldar.net.RecallMenuActionPayload;
import dev.veldar.net.RecallMenuRequestPayload;
import dev.veldar.net.RecallMenuViewPayload;
import dev.veldar.recall.RecallSelection;

final class RecallScreen extends Screen {
	private RecallMenuViewPayload view = new RecallMenuViewPayload(UUID.randomUUID(), 0, 0, List.of());
	private @Nullable UUID request;
	private int waiting;
	private RecallSelection.@Nullable Key selected;
	private @Nullable String editing;
	private @Nullable EditBox nameEditor;
	private int top;
	private int left;
	private int panelWidth;

	private RecallScreen() {
		super(text("title"));
	}

	static void register() {
		ClientPlayNetworking.registerGlobalReceiver(RecallMenuViewPayload.TYPE, (payload, context) -> {
			if (context.client().gui.screen() instanceof RecallScreen screen) screen.receive(payload);
		});
	}

	static void open(Minecraft client) {
		if (!ClientPlayNetworking.canSend(RecallMenuRequestPayload.TYPE) || !ClientPlayNetworking.canSend(RecallMenuActionPayload.TYPE)) return;
		var screen = new RecallScreen();
		client.gui.setScreen(screen);
		screen.page(0);
	}

	private static Component text(String key) {
		return Component.translatable("veldar.recall.menu." + key);
	}

	private void receive(RecallMenuViewPayload payload) {
		if (!payload.requestId().equals(request)) return;
		request = null;
		view = payload;
		if (view.entries().stream().noneMatch(entry -> entry.key().equals(selected))) selected = null;
		rebuildWidgets();
	}

	private UUID startRequest() {
		UUID id = UUID.randomUUID();
		request = id;
		waiting = 40;
		rebuildWidgets();
		return id;
	}

	private void page(int page) {
		ClientPlayNetworking.send(new RecallMenuRequestPayload(startRequest(), page));
	}

	private void act(RecallSelection.Key key, boolean primary, Optional<String> name) {
		editing = null;
		ClientPlayNetworking.send(new RecallMenuActionPayload(startRequest(), view.page(), key, primary, name));
	}

	private RecallMenuViewPayload.@Nullable Entry selection() {
		for (var entry : view.entries()) {
			if (entry.key().equals(selected)) return entry;
		}
		return null;
	}

	private static Component label(RecallMenuViewPayload.Entry entry) {
		return entry.name().<Component>map(Component::literal).orElseGet(() -> Masters.byId(entry.key().master())
			.<Component>map(def -> Component.translatable(def.nameKey()))
			.orElseGet(() -> Component.literal(entry.key().master().toString())));
	}

	private Component fitted(Component name, int maxWidth) {
		if (font.width(name) <= maxWidth) return name;
		return Component.literal(font.plainSubstrByWidth(name.getString(), maxWidth - font.width("…")) + "…");
	}

	private Button button(Component label, int x, int y, int width, Button.OnPress action) {
		return addRenderableWidget(Button.builder(label, action).bounds(x, y, width, 20).build());
	}

	@Override
	protected void init() {
		panelWidth = Math.min(350, width - 12);
		left = (width - panelWidth) / 2;
		top = (height - 180) / 2;
		var selection = selection();
		nameEditor = null;
		if (editing != null && selection != null) {
			var name = addRenderableWidget(new EditBox(font, left + 10, top + 44, panelWidth - 20, 20, text("rename")));
			nameEditor = name;
			name.setMaxLength(RecallMenuViewPayload.NAME_LIMIT);
			name.setValue(editing);
			name.setResponder(value -> editing = value);
			setInitialFocus(name);
			button(text("save"), left + 10, top + 74, (panelWidth - 24) / 2,
				btn -> act(selection.key(), false, Optional.of(name.getValue())));
			button(text("cancel"), width / 2 + 2, top + 74, (panelWidth - 24) / 2, btn -> {
				editing = null;
				rebuildWidgets();
			});
			return;
		}

		int index = 0;
		for (var entry : view.entries()) {
			Component name = label(entry);
			if (entry.primary()) name = Component.translatable("veldar.recall.menu.primary", name);
			if (entry.key().equals(selected)) name = Component.literal("› ").append(name);
			String id = entry.key().instance().toString();
			String suffix = " · " + id.substring(0, 8);
			Component rowName = Component.empty().append(fitted(name, panelWidth - 30 - font.width(suffix))).append(suffix);
			Button row = button(rowName, left + 10, top + 24 + index * 21, panelWidth - 20, btn -> {
				selected = entry.key();
				rebuildWidgets();
			});
			row.setTooltip(Tooltip.create(Component.empty().append(name).append("\n").append(id)));
			row.active = request == null;
			index++;
		}
		int actionWidth = (panelWidth - 28) / 3;
		boolean active = selection != null && request == null;
		button(text("recall"), left + 10, top + 125, actionWidth,
			btn -> act(selection.key(), false, Optional.empty())).active = active;
		button(text("set_primary"), left + 14 + actionWidth, top + 125, actionWidth,
			btn -> act(selection.key(), true, Optional.empty())).active = active && !selection.primary();
		button(text("rename"), left + 18 + 2 * actionWidth, top + 125, actionWidth, btn -> {
			editing = selection.name().orElse("");
			rebuildWidgets();
		}).active = active;
		button(Component.literal("‹"), left + 10, top + 151, 28, btn -> page(view.page() - 1)).active = request == null && view.page() > 0;
		button(Component.literal("›"), left + panelWidth - 38, top + 151, 28, btn -> page(view.page() + 1)).active = request == null && view.page() < view.lastPage();
	}

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
		boolean openingEditor = nameEditor == null;
		boolean handled = super.mouseClicked(event, doubleClick);
		// The click handler focuses the clicked button after its callback opens the editor.
		if (openingEditor && nameEditor != null) setFocused(nameEditor);
		return handled;
	}

	@Override
	public void tick() {
		if (minecraft.player == null || !minecraft.player.isAlive() || minecraft.player.isSpectator()) {
			onClose();
			return;
		}
		if (request != null && --waiting == 0) {
			request = null;
			rebuildWidgets();
		}
	}

	@Override
	public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
		super.extractBackground(graphics, mouseX, mouseY, delta);
		graphics.fill(left, top, left + panelWidth, top + 180, 0xFF766552);
		graphics.fill(left + 1, top + 1, left + panelWidth - 1, top + 179, 0xFF26242C);
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
		super.extractRenderState(graphics, mouseX, mouseY, delta);
		graphics.centeredText(font, editing == null ? title : text("rename"), width / 2, top + 9, 0xFFFFDF9E);
		if (editing != null) return;
		if (view.entries().isEmpty()) {
			graphics.centeredText(font, text(request == null ? "empty" : "loading"), width / 2, top + 50, 0xFFE7E0D3);
		}
		if (selected != null) {
			graphics.centeredText(font, fitted(Component.literal(selected.instance().toString()), panelWidth - 20),
				width / 2, top + 113, 0xFFE7E0D3);
		}
		graphics.centeredText(font, Component.literal((view.page() + 1) + " / " + (view.lastPage() + 1)),
			width / 2, top + 157, 0xFFE7E0D3);
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}
}
