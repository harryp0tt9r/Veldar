package dev.veldar.client;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import com.mojang.brigadier.context.CommandContext;

import org.jspecify.annotations.Nullable;

import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.EquipmentSlot;

import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.loader.api.FabricLoader;

import dev.veldar.net.AbilityRequestPayload;
import dev.veldar.net.AbilityViewPayload;
import dev.veldar.net.AbilityViewPayload.Action;
import dev.veldar.power.PowerKey;
import dev.veldar.power.PowerPreferences.Choice;
import dev.veldar.rumble.Earthworks;
import dev.veldar.serpent.Bindweed;

/** A player-only snapshot of equipment and power preferences. Opening and editing require the optional play channel. */
public final class AbilityScreen extends Screen {
	private static final String TEXT = "veldar.abilities.";
	private static final List<PowerKey> KEYS = List.of(PowerKey.X, PowerKey.Z, PowerKey.H);
	private static final int ROW_HEIGHT = 22;
	private final List<Line> lines = new ArrayList<>();
	private @Nullable AbilityViewPayload view;
	private int start;
	private int panelWidth;
	private int left;
	private int rows;

	private enum Settings {
		ORE, AREA
	}

	private record Line(Component name, @Nullable Component slot, @Nullable Action action, @Nullable Choice choice, @Nullable Settings settings) {
	}

	private AbilityScreen() {
		super(text("title"));
	}

	public static void register() {
		ClientPlayNetworking.registerGlobalReceiver(AbilityViewPayload.TYPE, (payload, context) -> {
			if (context.client().gui.screen() instanceof AbilityScreen screen) screen.receive(payload);
		});
		BindweedTargetScreen.register();
		EarthworksAreaScreen.register();
		ClientCommandRegistrationCallback.EVENT.register((dispatcher, access) -> {
			dispatcher.register(ClientCommands.literal("veldar-abilities").executes(AbilityScreen::openAfterChat));
			if (FabricLoader.getInstance().isDevelopmentEnvironment()) {
				dispatcher.register(ClientCommands.literal("veldar-abilities-dev").executes(AbilityScreen::openAfterChat));
			}
		});
	}

	private static int openAfterChat(CommandContext<FabricClientCommandSource> context) {
		// Open after the chat screen has handled Enter and closed itself.
		context.getSource().getClient().schedule(AbilityScreen::open);
		return 1;
	}

	public static boolean open() {
		Minecraft client = Minecraft.getInstance();
		if (client.player == null || !ClientPlayNetworking.canSend(AbilityRequestPayload.TYPE)) return false;
		client.gui.setScreen(new AbilityScreen());
		request(PowerKey.NONE, Optional.empty());
		return true;
	}

	private static void request(PowerKey key, Optional<Choice> choice) {
		if (ClientPlayNetworking.canSend(AbilityRequestPayload.TYPE)) {
			ClientPlayNetworking.send(new AbilityRequestPayload(key, choice));
		}
	}

	private void receive(AbilityViewPayload updated) {
		view = updated;
		lines.clear();
		for (AbilityViewPayload.Artifact artifact : updated.artifacts()) {
			Component slot = text("slot." + artifact.slot().getSerializedName());
			lines.add(new Line(text("artifact", slot, artifact.name()), null, null, null, null));
			for (Action action : artifact.actions()) {
				Component name = powerName(action.power());
				if (action.sneak() && action.assignable()) name = text("sneak", name);
				lines.add(new Line(text("artifact", slot, name), slot, action, new Choice(artifact.instance(), action.power()),
					settings(artifact, action)));
			}
		}
		rebuildWidgets();
	}

	private static @Nullable Settings settings(AbilityViewPayload.Artifact artifact, Action action) {
		if (artifact.slot() != EquipmentSlot.MAINHAND) return null;
		if (Bindweed.POWER.equals(action.power()) && BindweedTargetScreen.available()) return Settings.ORE;
		if (Earthworks.POWER.equals(action.power()) && EarthworksAreaScreen.available()) return Settings.AREA;
		return null;
	}

	@Override
	protected void init() {
		panelWidth = Math.min(420, width - 16);
		left = (width - panelWidth) / 2;
		rows = Math.max(1, (height - 145) / ROW_HEIGHT);
		start = Math.clamp(start, 0, Math.max(0, lines.size() - rows));
		if (view != null) {
			for (int i = 0; i < KEYS.size(); i++) {
				PowerKey key = KEYS.get(i);
				Button reset = button(text("automatic"), left + panelWidth - 80, 31 + i * ROW_HEIGHT, 80,
					() -> request(key, Optional.empty()));
				reset.active = view.preference(key).isPresent();
			}
			for (int i = 0; i < rows && start + i < lines.size(); i++) {
				Line line = lines.get(start + i);
				if (line.settings() == Settings.ORE) button(text("ore"), left + panelWidth - 143, 101 + i * ROW_HEIGHT, 59,
					() -> BindweedTargetScreen.open(this, line.choice().instance()));
				if (line.settings() == Settings.AREA) button(text("area"), left + panelWidth - 143, 101 + i * ROW_HEIGHT, 59,
					() -> EarthworksAreaScreen.open(this, line.choice().instance()));
				if (line.action() == null || !line.action().assignable()) continue;
				PowerKey key = line.action().key();
				boolean selected = view.preference(key).filter(line.choice()::equals).isPresent();
				Button select = button(selected ? text("selected") : text("select", nativeKey(key)),
					left + panelWidth - 80, 101 + i * ROW_HEIGHT, 80,
					() -> request(key, Optional.of(line.choice())));
				select.active = !selected;
				select.setTooltip(Tooltip.create(line.name()));
			}
		}

		int footer = height - 27;
		Button previous = button(Component.literal("▲"), left, footer, 23, () -> move(-rows));
		Button next = button(Component.literal("▼"), left + 27, footer, 23, () -> move(rows));
		previous.setTooltip(Tooltip.create(text("previous")));
		next.setTooltip(Tooltip.create(text("next")));
		previous.active = start > 0;
		next.active = start + rows < lines.size();
		button(text("refresh"), left + panelWidth - 80, footer, 80, () -> request(PowerKey.NONE, Optional.empty()));
	}

	private Button button(Component label, int x, int y, int buttonWidth, Runnable action) {
		return addRenderableWidget(Button.builder(label, button -> action.run()).bounds(x, y, buttonWidth, 20).build());
	}

	void refresh() {
		request(PowerKey.NONE, Optional.empty());
	}

	private void move(int delta) {
		start += delta;
		rebuildWidgets();
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
		super.extractRenderState(graphics, mouseX, mouseY, delta);
		graphics.centeredText(font, title, width / 2, 13, 0xFFFFFFFF);
		if (view == null) {
			graphics.centeredText(font, text("loading"), width / 2, 108, 0xFFCCD4DE);
			return;
		}
		for (int i = 0; i < KEYS.size(); i++) {
			PowerKey key = KEYS.get(i);
			KeyMapping mapping = VeldarKeys.mapping(key);
			Component keyLabel = text("key", nativeKey(key), mapping.getTranslatedKeyMessage());
			boolean conflict = VeldarKeys.conflicts(key, minecraft.options);
			if (conflict) keyLabel = text("conflict", keyLabel);
			Component assignment = view.preference(key).map(choice -> selectedName(key, choice)).orElseGet(() -> text("automatic"));
			drawLine(graphics, text("binding", keyLabel, assignment), 37 + i * ROW_HEIGHT, panelWidth - 90,
				conflict ? 0xFFFFC46B : 0xFFFFFFFF);
		}
		if (lines.isEmpty()) drawLine(graphics, text("empty"), 107, panelWidth, 0xFFCCD4DE);
		for (int i = 0; i < rows && start + i < lines.size(); i++) {
			Line line = lines.get(start + i);
			int y = 107 + i * ROW_HEIGHT;
			if (line.action() == null) drawLine(graphics, line.name(), y, panelWidth, 0xFFFFFFFF);
			else {
				int labelWidth = panelWidth - (line.settings() != null ? 157 : 100);
				graphics.text(font, font.split(line.name(), Math.max(12, labelWidth)).getFirst(), left + 10, y, 0xFFB8C6D9);
			}
		}
		if (view.rejected()) drawLine(graphics, text("rejected"), height - 42, panelWidth, 0xFFFFC46B);
	}

	private void drawLine(GuiGraphicsExtractor graphics, Component line, int y, int available, int color) {
		graphics.text(font, font.split(line, available).getFirst(), left, y, color);
	}

	private Component selectedName(PowerKey key, Choice choice) {
		return lines.stream().filter(line -> choice.equals(line.choice())
			&& line.action() != null && line.action().assignable() && line.action().key() == key)
			.findFirst().map(line -> text("artifact", powerName(choice.power()), line.slot()))
			.orElseGet(() -> text("unavailable", powerName(choice.power())));
	}

	private static String nativeKey(PowerKey key) {
		return key.name();
	}

	private static Component powerName(Identifier power) {
		return Component.translatableWithFallback("veldar.power." + power.getPath(), power.toString());
	}

	private static Component text(String key, Object... args) {
		return Component.translatable(TEXT + key, args);
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}
}
