package dev.veldar.client;

import java.util.ArrayList;
import java.util.List;

import org.jspecify.annotations.Nullable;

import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.data.AtlasIds;
import net.minecraft.resources.Identifier;

import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;

import dev.veldar.sign.Feedback;
import dev.veldar.Veldar;
import dev.veldar.hud.HudRect;
import dev.veldar.hud.HudRows;
import dev.veldar.sign.Sign;
import dev.veldar.sign.SignIds;

/**
 * The signs row (docs/MASTER_POWERS.md, «Свои знаки»; docs/dev/MANA_CORE.md, «Sign row»): what hangs on the player, as 16x16 pixel
 * signs left of the hotbar. The first sign (the oldest) is at the centre - 148 on the hotbar's item line (H - 19), the next ones
 * 18 px to the left of it; at most six; a sign that would pass the left edge (2 px) or touch the flask starts the next row, 18
 * px higher. Each sign has a ring of the time it has left drawn round it (a clockwise arc of the outer pixel border, bright as
 * long as there is time) and the number written on it when it has one. When the cold signs come (0.3) they push the last master
 * sign out of the six. Attached after the hotbar: hidden with F1 and in spectator mode.
 */
public final class SignRow {
	public static final Identifier ID = Veldar.id("sign_row");
	// What a sign with no sprite of its own shows (an id whose art is not drawn yet)
	public static final Identifier UNKNOWN = Veldar.id("sign/unknown");
	public static final int START = HudRows.SIGN_START;
	public static final int STEP = HudRows.STEP;
	public static final int BOTTOM = HudRows.BOTTOM;
	public static final int MARGIN = HudRows.MARGIN;
	public static final int SIZE = HudRows.SIZE;
	public static final int MAX = HudRows.SIGN_MAX;

	private static final int RING_ON = 0xFFF1D6;
	private static final int RING_OFF = 0x3A2A20;
	private static final int OUTLINE = 0x1A120B;

	/** A sign of the row, with where it is drawn. */
	public record Placed(ClientSigns.Shown shown, int x, int y) {
		public HudRect rect() {
			return new HudRect(x, y, SIZE, SIZE);
		}
	}

	private SignRow() {
	}

	public static void register() {
		HudElementRegistry.attachElementAfter(VanillaHudElements.HOTBAR, ID, SignRow::extract);
	}

	public static void extract(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
		Minecraft client = Minecraft.getInstance();
		LocalPlayer player = client.player;
		if (player == null || player.isSpectator()) return;
		ClientMana.View mana = ClientMana.get();
		List<ClientSigns.Shown> signs = withCold(ClientSigns.get(), mana == null ? 0 : mana.zone(), player.isCreative());
		if (signs.isEmpty()) return;
		float partial = deltaTracker.getGameTimeDeltaPartialTick(true);
		Font font = client.font;
		for (Placed placed : layout(signs, graphics.guiWidth(), graphics.guiHeight(), ManaHud.footprint(graphics.guiWidth(), graphics.guiHeight()))) {
			draw(graphics, font, placed, partial);
		}
	}

	/** Cold takes the first of the six places, displacing the last master sign rather than adding a seventh. */
	public static List<ClientSigns.Shown> withCold(List<ClientSigns.Shown> masters, int zone, boolean creative) {
		List<ClientSigns.Shown> signs = new ArrayList<>(masters);
		if (zone > 0 && !creative) {
			String cold = switch (zone) {
				case 1 -> "chill";
				case 2 -> "frost";
				default -> "void";
			};
			signs.addFirst(new ClientSigns.Shown(new Sign(Veldar.id(cold), 0, 0, Sign.NO_NUMBER), 0));
		}
		return signs.size() <= MAX ? signs : new ArrayList<>(signs.subList(0, MAX));
	}

	/** Where each of the first six signs goes (HudRows.signs); a sign that would meet what the flask covers starts the next row up. */
	public static List<Placed> layout(List<ClientSigns.Shown> signs, int guiWidth, int guiHeight, @Nullable List<HudRect> blocked) {
		List<int[]> places = HudRows.signs(signs.size(), guiWidth, guiHeight, blocked);
		List<Placed> out = new ArrayList<>();
		for (int i = 0; i < places.size(); i++) out.add(new Placed(signs.get(i), places.get(i)[0], places.get(i)[1]));
		return out;
	}

	private static void draw(GuiGraphicsExtractor g, Font font, Placed placed, float partial) {
		Sign sign = placed.shown().sign();
		g.blitSprite(RenderPipelines.GUI_TEXTURED, spriteOf(sign), placed.x(), placed.y(), SIZE, SIZE);
		if (sign.hasRing()) ring(g, placed.x(), placed.y(), ClientSigns.remaining(placed.shown(), partial) / (float) sign.total());
		if (sign.hasNumber()) {
			String text = Integer.toString(sign.number());
			int x = placed.x() + SIZE - font.width(text);
			int y = placed.y() + SIZE - 8;
			g.text(font, text, x - 1, y, 0xFF000000 | OUTLINE, false);
			g.text(font, text, x + 1, y, 0xFF000000 | OUTLINE, false);
			g.text(font, text, x, y - 1, 0xFF000000 | OUTLINE, false);
			g.text(font, text, x, y + 1, 0xFF000000 | OUTLINE, false);
			g.text(font, text, x, y, 0xFF000000 | RING_ON, false);
		}
	}

	/** The sprite the sign is drawn with: its own from the GUI atlas, or the question mark when the atlas has none. */
	public static Identifier spriteOf(Sign sign) {
		TextureAtlas gui = Minecraft.getInstance().getAtlasManager().getAtlasOrThrow(AtlasIds.GUI);
		Identifier id = sign.id();
		Identifier sprite = Feedback.sprite(id, sign.sprite());
		if (id.equals(SignIds.WAYMARKS_RUN)) sprite = Veldar.id("sign/waymarks");
		if (id.equals(SignIds.BINDWEED_WALL)) sprite = Veldar.id("sign/bindweed");
		if (id.equals(SignIds.BINDWEED_REFUSED) || id.equals(SignIds.ADDER_REFUSED)
			|| id.equals(SignIds.WAYMARKS_REFUSED) || id.equals(SignIds.LEAP_REFUSED) || id.equals(SignIds.EARTHWORKS_REFUSED)
			|| id.equals(SignIds.RADUNITSA_SHORTFALL)) sprite = Veldar.id("sign/bindweed_unavailable");
		if (id.equals(SignIds.ADDER_WAIT) || id.equals(SignIds.ADDER_SEARCH)
			|| id.equals(SignIds.WAYMARKS_WAIT) || id.equals(SignIds.LEAP_WAIT) || id.equals(SignIds.EARTHWORKS_WAIT)) sprite = Veldar.id("sign/bindweed_wait");
		if (id.equals(SignIds.ADDER_STOPPED)) sprite = Veldar.id("sign/bindweed_stopped");
		if (id.equals(SignIds.ADDER_HIT)) sprite = Veldar.id("sign/bindweed_arrived");
		if (id.getNamespace().equals(Veldar.MOD_ID)) {
			sprite = switch (id.getPath()) {
				case "star_road_stars" -> Veldar.id("sign/catch_fall");
				case "relay" -> Veldar.id("sign/waymarks");
				case "hearth_bound", "hearth_arrived", "recall_success" -> Veldar.id("sign/bindweed_arrived");
				case "recall_holder" -> Veldar.id("sign/bindweed_stopped");
				case "hearth_path_refused", "recall_refused" -> Veldar.id("sign/bindweed_unavailable");
				case "hearth_path_wait", "recall_wait" -> Veldar.id("sign/bindweed_wait");
				case "hearth_path", "hearth_invite", "flare_gather", "flare_anchor" -> Veldar.id("sign/guide_following");
				case "surety", "surety_ward", "surety_saved" -> Veldar.id("sign/bulwark");
				case "candle", "candle_thread" -> Veldar.id("sign/guide_following");
				case "census_applied" -> Veldar.id("sign/bindweed_arrived");
				case "atonement_field" -> Veldar.id("sign/adder");
				case "once_human", "once_human_mercy", "once_human_return" -> Veldar.id("sign/berserk");
				case "wary_ready", "wary_opened" -> Veldar.id("sign/bindweed_arrived");
				case "radunitsa", "radunitsa_done" -> Veldar.id("sign/earthworks");
				case "flare_alarm" -> Veldar.id("sign/tocsin");
				case "star_road_wait", "relay_wait", "flare_wait", "surety_wait", "candle_wait", "census_wait", "wary_wait", "radunitsa_wait" -> Veldar.id("sign/bindweed_wait");
				case "star_road_refused", "relay_refused", "flare_refused", "surety_refused", "candle_refused", "census_refused", "atonement_refused", "wary_refused", "radunitsa_refused" -> Veldar.id("sign/bindweed_unavailable");
				default -> sprite;
			};
		}

		return gui.getSprite(sprite) == gui.missingSprite() ? UNKNOWN : sprite;
	}

	/**
	 * The ring of the time left: the 60 pixels of the sprite's outer border, clockwise from the top middle, the first share of
	 * them bright and the rest dark.
	 */
	static void ring(GuiGraphicsExtractor g, int x, int y, float share) {
		int lit = Math.round(Math.max(0F, Math.min(1F, share)) * HudRows.perimeter());
		for (int i = 0; i < HudRows.perimeter(); i++) {
			int[] at = HudRows.ringPixel(i);
			g.fill(x + at[0], y + at[1], x + at[0] + 1, y + at[1] + 1, 0xFF000000 | (i < lit ? RING_ON : RING_OFF));
		}
	}
}
