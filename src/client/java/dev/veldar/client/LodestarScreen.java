package dev.veldar.client;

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
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;

import dev.veldar.artifact.Artifacts;
import dev.veldar.channel.PersonalAnchor;
import dev.veldar.data.VeldarAttachments;
import dev.veldar.hearth.HearthNames;
import dev.veldar.item.VeldarComponents;
import dev.veldar.item.VeldarItems;
import dev.veldar.net.HearthNamePayload;
import dev.veldar.net.LodestarTravelPayload;

/** Both routes use the same Hearth block. Only the player sees their labels. */
public final class LodestarScreen extends Screen {
	private static final String TEXT = "veldar.lodestar.";
	private final UUID instance;
	private final ItemStack hearthIcon = new ItemStack(VeldarItems.LAST_HEARTH);
	private Button cancel;
	private Button renameHome;
	private Button renameSecond;
	private Button edit;
	private EditBox name;
	private @Nullable GlobalPos editing;
	private boolean editingSecond;
	private Button hearth;
	private Button anchor;
	private int left;
	private int top;
	private int panelWidth;

	private LodestarScreen(UUID instance) {
		super(Component.translatable(TEXT + "title"));
		this.instance = instance;
	}

	static void open(Minecraft client) {
		if (client.player == null || !ClientPlayNetworking.canSend(LodestarTravelPayload.TYPE)) return;
		ItemStack stack = client.player.getMainHandItem();
		var data = Artifacts.data(stack);
		if (stack.is(VeldarItems.LODESTAR) && data != null) client.gui.setScreen(new LodestarScreen(data.instance()));
	}

	@Override
	protected void init() {
		panelWidth = Math.min(354, width - 12);
		left = (width - panelWidth) / 2;
		top = (height - 162) / 2;
		hearth = routeButton("home", 34, false);
		anchor = routeButton("solo", 82, true);
		editButton(false, 54);
		editButton(true, 102);
		name = addRenderableWidget(new EditBox(font, left + 36, top + 40, panelWidth - 142, 18, text("rename")));
		name.setMaxLength(HearthNames.LIMIT);
		name.visible = false;
		editing = null;
		edit = addRenderableWidget(Button.builder(text("save"), button -> saveName())
			.bounds(width / 2 - 94, top + 132, 90, 20).build());
		edit.visible = false;
		name.setResponder(value -> edit.active = HearthNames.allowed(value));
		cancel = addRenderableWidget(Button.builder(text("cancel"), button -> onClose())
			.bounds(width / 2 - 45, top + 132, 90, 20).build());
		tick();
	}

	private static Component text(String key) {
		return Component.translatable(TEXT + key);
	}

	private Button routeButton(String key, int y, boolean personal) {
		return addRenderableWidget(Button.builder(text(key), button -> choose(personal))
			.bounds(left + panelWidth - 93, top + y, 80, 18).build());
	}

	private void editButton(boolean personal, int y) {
		Button button = addRenderableWidget(Button.builder(text("rename"), ignored -> beginEdit(personal))
			.bounds(left + panelWidth - 93, top + y, 80, 18).build());
		if (personal) renameSecond = button;
		else renameHome = button;
	}

	private String custom(boolean personal, GlobalPos point) {
		return minecraft.player.getAttachedOrElse(VeldarAttachments.HEARTH_NAMES, HearthNames.EMPTY).name(personal, point);
	}

	private void beginEdit(boolean personal) {
		GlobalPos pos = point(personal);
		if (pos == null) return;
		editing = pos;
		editingSecond = personal;
		name.setY(top + (personal ? 84 : 36));
		name.setHint(text(personal ? "anchor" : "hearth"));
		name.setValue(custom(personal, pos));
		name.visible = edit.visible = true;
		cancel.setX(width / 2 + 4);
		setFocused(name);
		name.setHighlightPos(0);
		tick();
	}

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
		boolean starting = editing == null;
		boolean handled = super.mouseClicked(event, doubleClick);
		// The clicked button normally takes focus after its callback has opened the field.
		if (starting && editing != null) setFocused(name);
		return handled;
	}

	@Override
	public boolean keyPressed(KeyEvent event) {
		if (editing != null && name.isFocused() && (event.key() == InputConstants.KEY_RETURN || event.key() == InputConstants.KEY_NUMPADENTER)) {
			if (edit.active) saveName();
			return true;
		}
		return super.keyPressed(event);
	}

	private void saveName() {
		if (editing != null && current() && editing.equals(point(editingSecond))) {
			ClientPlayNetworking.send(new HearthNamePayload(instance, editingSecond, editing, name.getValue().strip()));
		}
		finishEdit();
	}

	private void finishEdit() {
		editing = null;
		name.visible = edit.visible = false;
		cancel.setX(width / 2 - 45);
		setFocused(null);
	}

	@Override
	public void onClose() {
		if (editing != null && current()) finishEdit();
		else super.onClose();
	}

	private boolean current() {
		var player = minecraft.player;
		if (player == null || !player.isAlive() || player.isSpectator()) return false;
		var stack = player.getMainHandItem();
		var data = Artifacts.data(stack);
		return stack.is(VeldarItems.LODESTAR) && data != null && instance.equals(data.instance());
	}

	private @Nullable GlobalPos point(boolean personal) {
		var player = minecraft.player;
		if (player == null) return null;
		ItemStack stack = player.getMainHandItem();
		if (personal) {
			var binding = stack.get(VeldarComponents.PERSONAL_ANCHOR);
			return binding != null && binding.owner().equals(player.getUUID()) ? binding.point() : null;
		}
		var tracker = stack.get(DataComponents.LODESTONE_TRACKER);
		return tracker == null ? null : tracker.target().orElse(null);
	}

	private boolean available(@Nullable GlobalPos point) {
		return point != null && minecraft.level != null && point.dimension().equals(minecraft.level.dimension());
	}

	@Override
	public void tick() {
		if (!current()) {
			onClose();
			return;
		}
		if (editing != null && !editing.equals(point(editingSecond))) finishEdit();
		hearth.active = editing == null && available(point(false));
		anchor.active = editing == null && available(point(true));
		renameHome.active = editing == null && point(false) != null;
		renameSecond.active = editing == null && point(true) != null;
	}

	private void choose(boolean personal) {
		if (current() && available(point(personal)) && ClientPlayNetworking.canSend(LodestarTravelPayload.TYPE)) {
			ClientPlayNetworking.send(new LodestarTravelPayload(instance, personal));
		}
		onClose();
	}

	@Override
	public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
		super.extractBackground(graphics, mouseX, mouseY, delta);
		int right = left + panelWidth;
		graphics.fill(left - 2, top - 2, right + 2, top + 164, 0xFF17151B);
		graphics.fill(left, top, right, top + 162, 0xFF766552);
		graphics.fill(left + 1, top + 1, right - 1, top + 161, 0xFF26242C);
		graphics.fill(left + 8, top + 32, right - 8, top + 72, 0xFF383131);
		graphics.fill(left + 8, top + 80, right - 8, top + 120, 0xFF352D2E);
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
		super.extractRenderState(graphics, mouseX, mouseY, delta);
		int right = left + panelWidth;
		graphics.centeredText(font, title, width / 2, top + 10, 0xFFFFDF9E);
		graphics.fill(left + 8, top + 25, right - 8, top + 26, 0xFFAD956E);
		drawRoute(graphics, top + 32, false, hearthIcon, 0xFFFFCE80);
		drawRoute(graphics, top + 80, true, hearthIcon, 0xFFFFB693);
	}

	private void drawRoute(GuiGraphicsExtractor graphics, int y, boolean personal, ItemStack icon, int accent) {
		GlobalPos point = point(personal);
		graphics.fill(left + 8, y, left + 10, y + 40, accent);
		graphics.item(icon, left + 15, y + 12);
		var key = VeldarKeys.keyLabel(VeldarKeys.ABILITY);
		Component shortcut = personal ? Component.literal("").append(VeldarKeys.keyLabel(minecraft.options.keyShift)).append("+").append(key) : key;
		String saved = point == null ? "" : custom(personal, point);
		Component label = saved.isEmpty() ? text(personal ? "anchor" : "hearth") : Component.literal(saved);
		var detail = point == null ? Component.translatable(TEXT + (personal ? "unbound" : "unlit"))
			: PersonalAnchor.label(point);
		int space = panelWidth - 134;
		if (editing == null || editingSecond != personal) {
			int keyWidth = font.width(shortcut);
			graphics.text(font, font.split(label, Math.max(10, space - keyWidth - 6)).getFirst(), left + 36, y + 8, accent);
			if (keyWidth < space / 2) graphics.text(font, shortcut, left + 36 + space - keyWidth, y + 8, 0xFFCFBAA1);
		}
		graphics.text(font, font.split(detail, space).getFirst(), left + 36, y + 23, available(point) ? 0xFFE1E4E8 : 0xFFB2ADAD);
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}
}
