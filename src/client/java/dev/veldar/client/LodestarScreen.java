package dev.veldar.client;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.mojang.blaze3d.platform.InputConstants;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.core.GlobalPos;
import net.minecraft.network.chat.Component;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;

import dev.veldar.artifact.Artifacts;
import dev.veldar.channel.PersonalAnchor;
import dev.veldar.hearth.HearthNames;
import dev.veldar.item.VeldarItems;
import dev.veldar.net.HearthNamePayload;
import dev.veldar.net.LodestarRoutesPayload;
import dev.veldar.net.LodestarRoutesPayload.Route;
import dev.veldar.net.LodestarRoutesRequestPayload;
import dev.veldar.net.LodestarTravelPayload;

public final class LodestarScreen extends Screen {
	private static final String TEXT = "veldar.lodestar.";
	private static final int PANEL_HEIGHT = 217;
	private static final int PERSONAL_TOP = 83;
	private static final int ROW_HEIGHT = 28;
	private static final int FOOTER = 191;
	private final UUID instance;
	private final List<Button> rows = new ArrayList<>();
	private Button home;
	private Button previous;
	private Button next;
	private Button travel;
	private Button cancel;
	private Button rename;
	private Button save;
	private EditBox name;
	private @Nullable GlobalPos selected;
	private boolean selectedPersonal;
	private boolean editing;
	private @Nullable LodestarRoutesPayload view;
	private int requestedPage;
	private int age;
	private int left;
	private int top;
	private int panelWidth;

	private LodestarScreen(UUID instance) {
		super(text("title"));
		this.instance = instance;
	}

	static void register() {
		ClientPlayNetworking.registerGlobalReceiver(LodestarRoutesPayload.TYPE, (payload, context) -> {
			if (context.client().gui.screen() instanceof LodestarScreen screen) screen.receive(payload);
		});
	}

	static boolean open(Minecraft client) {
		var player = client.player;
		if (player == null || !player.isAlive() || player.isSpectator()
			|| !ClientPlayNetworking.canSend(LodestarRoutesRequestPayload.TYPE)) return false;
		var stack = player.getMainHandItem();
		var data = Artifacts.data(stack);
		if (!stack.is(VeldarItems.LODESTAR) || data == null || ClientMasterView.refuses(player.getUUID(), stack)
			|| !ClientMasterView.isPoweredMaster(data, stack, ClientMasterView.status(data))) return false;
		client.gui.setScreen(new LodestarScreen(data.instance()));
		return true;
	}

	@Override
	protected void init() {
		panelWidth = Math.min(354, width - 12);
		left = (width - panelWidth) / 2;
		top = (height - PANEL_HEIGHT) / 2;
		rows.clear();
		home = button("hearth", 13, 30, panelWidth - 26, () -> select(false, 0));
		for (int index = 0; index < LodestarRoutesPayload.PAGE_SIZE; index++) {
			int row = index;
			rows.add(button("anchor", 13, PERSONAL_TOP + row * ROW_HEIGHT, panelWidth - 26, () -> select(true, row)));
		}
		previous = button("previous", panelWidth / 2 - 62, 169, 24, () -> page(requestedPage - 1));
		next = button("next", panelWidth / 2 + 38, 169, 24, () -> page(requestedPage + 1));
		int actionWidth = Math.min(91, (panelWidth - 32) / 3);
		int actions = (panelWidth - 3 * actionWidth - 8) / 2;
		travel = button("solo", actions, FOOTER, actionWidth, this::confirm);
		rename = button("rename", actions + actionWidth + 4, FOOTER, actionWidth, this::beginEdit);
		cancel = button("cancel", actions + 2 * (actionWidth + 4), FOOTER, actionWidth, this::onClose);
		name = addRenderableWidget(new EditBox(font, left + 13, top + FOOTER, actions + actionWidth - 17, 18, text("rename")));
		name.setMaxLength(HearthNames.LIMIT);
		save = button("save", actions + actionWidth + 4, FOOTER, actionWidth, this::saveName);
		name.setResponder(value -> save.active = HearthNames.allowed(value));
		if (editing) endEdit();
		update();
		request();
	}

	private Button button(String key, int x, int y, int buttonWidth, Runnable action) {
		return addRenderableWidget(Button.builder(text(key), ignored -> action.run())
			.bounds(left + x, top + y, buttonWidth, 18).build());
	}

	private static Component text(String key) {
		return Component.translatable(TEXT + key);
	}

	private void request() {
		if (ClientPlayNetworking.canSend(LodestarRoutesRequestPayload.TYPE)) {
			ClientPlayNetworking.send(new LodestarRoutesRequestPayload(instance, requestedPage));
		}
	}

	private void receive(LodestarRoutesPayload payload) {
		if (!instance.equals(payload.instance()) || requestedPage != payload.requestedPage()) return;
		view = payload;
		requestedPage = payload.page();
		if (selection() == null) {
			selected = null;
			if (editing) endEdit();
		}
		update();
	}

	private void page(int page) {
		if (editing || view == null || page < 0 || page >= view.pageCount()) return;
		requestedPage = page;
		view = null;
		selected = null;
		update();
		request();
	}

	@Override
	public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
		if (!editing && vertical != 0 && x >= left && x <= left + panelWidth
			&& y >= top + PERSONAL_TOP && y <= top + FOOTER) {
			page(requestedPage + (vertical < 0 ? 1 : -1));
			return true;
		}
		return super.mouseScrolled(x, y, horizontal, vertical);
	}

	private @Nullable Route selection() {
		if (view == null || selected == null) return null;
		return (selectedPersonal ? view.personal().stream() : view.home().stream())
			.filter(route -> route.point().equals(selected)).findFirst().orElse(null);
	}

	private void select(boolean personal, int index) {
		if (view == null || editing) return;
		Route route = personal ? view.personal().get(index) : view.home().orElseThrow();
		selectedPersonal = personal;
		selected = route.point();
		update();
	}

	private boolean inDimension(GlobalPos point) {
		return minecraft.level != null && point.dimension().equals(minecraft.level.dimension());
	}

	private void update() {
		Route homeRoute = view == null ? null : view.home().orElse(null);
		updateRow(home, homeRoute, false);
		List<Route> personal = view == null ? List.of() : view.personal();
		for (int i = 0; i < rows.size(); i++) updateRow(rows.get(i), i < personal.size() ? personal.get(i) : null, true);
		previous.active = !editing && view != null && view.page() > 0;
		next.active = !editing && view != null && view.page() + 1 < view.pageCount();
		Route selection = selection();
		travel.active = !editing && selection != null && inDimension(selection.point())
			&& (!selectedPersonal || view.personalTravel());
		rename.active = !editing && selection != null;
		travel.visible = rename.visible = !editing;
		name.visible = save.visible = editing;
	}

	private void updateRow(Button button, @Nullable Route route, boolean personal) {
		button.visible = !personal || route != null;
		button.active = !editing && route != null;
		Component label = route == null || route.name().isEmpty() ? text(personal ? "anchor" : "hearth") : Component.literal(route.name());
		boolean chosen = route != null && route.point().equals(selected) && selectedPersonal == personal;
		button.setMessage(chosen ? Component.literal("✓ ").append(label) : label);
	}

	private void confirm() {
		Route route = selection();
		if (!current() || !travel.active || route == null || !ClientPlayNetworking.canSend(LodestarTravelPayload.TYPE)) return;
		ClientPlayNetworking.send(new LodestarTravelPayload(instance, selectedPersonal ? Optional.of(route.point()) : Optional.empty()));
		onClose();
	}

	private void beginEdit() {
		Route route = selection();
		if (route == null) return;
		editing = true;
		name.setHint(text("rename"));
		name.setValue(route.name());
		name.setHighlightPos(0);
		update();
		setFocused(name);
	}

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
		boolean wasEditing = editing;
		boolean handled = super.mouseClicked(event, doubleClick);
		if (!wasEditing && editing) setFocused(name);
		return handled;
	}

	@Override
	public boolean keyPressed(KeyEvent event) {
		if (editing && name.isFocused() && (event.key() == InputConstants.KEY_RETURN || event.key() == InputConstants.KEY_NUMPADENTER)) {
			if (save.active) saveName();
			return true;
		}
		return super.keyPressed(event);
	}

	private void saveName() {
		Route route = selection();
		if (route != null && current() && ClientPlayNetworking.canSend(HearthNamePayload.TYPE)) {
			ClientPlayNetworking.send(new HearthNamePayload(instance, selectedPersonal, route.point(), name.getValue().strip()));
			request();
		}
		endEdit();
	}

	private void endEdit() {
		editing = false;
		setFocused(null);
		update();
	}

	@Override
	public void onClose() {
		if (editing && current()) endEdit();
		else super.onClose();
	}

	private boolean current() {
		var player = minecraft.player;
		if (player == null || !player.isAlive() || player.isSpectator()) return false;
		var stack = player.getMainHandItem();
		var data = Artifacts.data(stack);
		return stack.is(VeldarItems.LODESTAR) && data != null && instance.equals(data.instance())
			&& !ClientMasterView.refuses(player.getUUID(), stack);
	}

	@Override
	public void tick() {
		if (!current()) {
			super.onClose();
			return;
		}
		if (++age % 20 == 0) request();
	}

	@Override
	public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
		super.extractBackground(graphics, mouseX, mouseY, delta);
		int right = left + panelWidth;
		graphics.fill(left - 2, top - 2, right + 2, top + PANEL_HEIGHT + 2, 0xFF17151B);
		graphics.fill(left, top, right, top + PANEL_HEIGHT, 0xFF766552);
		graphics.fill(left + 1, top + 1, right - 1, top + PANEL_HEIGHT - 1, 0xFF26242C);
		graphics.fill(left + 8, top + 24, right - 8, top + 25, 0xFFAD956E);
		graphics.fill(left + 8, top + 66, right - 8, top + 67, 0xFFAD956E);
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
		super.extractRenderState(graphics, mouseX, mouseY, delta);
		graphics.centeredText(font, title, width / 2, top + 10, 0xFFFFDF9E);
		Component heading = text("personal");
		if (view != null && !view.personalTravel() && !view.personal().isEmpty()) {
			heading = Component.translatable(TEXT + "refinement");
		}
		graphics.centeredText(font, heading, width / 2, top + 71, 0xFFFFCE80);
		Route homeRoute = view == null ? null : view.home().orElse(null);
		drawDetail(graphics, homeRoute, home.getY() + 19, text(view == null ? "loading" : "unlit"));
		if (view == null || view.personal().isEmpty()) {
			graphics.centeredText(font, text(view == null ? "loading" : "unbound"), width / 2, top + PERSONAL_TOP + 10, 0xFFCFC5BB);
		} else {
			for (int i = 0; i < view.personal().size(); i++) {
				drawDetail(graphics, view.personal().get(i), rows.get(i).getY() + 19, Component.empty());
			}
		}
		if (view != null) {
			graphics.centeredText(font, Component.literal((view.page() + 1) + " / " + view.pageCount()), width / 2, top + 174, 0xFFFFDF9E);
		}
	}

	private void drawDetail(GuiGraphicsExtractor graphics, @Nullable Route route, int y, Component empty) {
		Component detail = route == null ? empty : PersonalAnchor.label(route.point());
		graphics.centeredText(font, detail, width / 2, y, route != null && inDimension(route.point()) ? 0xFFE1E4E8 : 0xFFB2ADAD);
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}
}
