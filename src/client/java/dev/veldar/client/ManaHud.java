package dev.veldar.client;

import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemCooldowns;
import net.minecraft.world.item.ItemStack;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.fabricmc.fabric.api.resource.v1.ResourceLoader;

import dev.veldar.Veldar;
import dev.veldar.artifact.ArtifactData;
import dev.veldar.artifact.Artifacts;
import dev.veldar.hud.DropShape;
import dev.veldar.hud.HudConfig;
import dev.veldar.hud.HudNumbers;
import dev.veldar.hud.HudRect;
import dev.veldar.hud.ManaHudLayout;
import dev.veldar.master.Masters;
import dev.veldar.mana.ManaRules;
import dev.veldar.net.BindweedRoadPayload;
import dev.veldar.net.ManaPayload;
import dev.veldar.net.PriceQuotePayload;
import dev.veldar.power.ManaClass;
import dev.veldar.power.PowerGrant;
import dev.veldar.power.PowerKey;
import dev.veldar.power.PowerSlot;
import dev.veldar.sign.SignIds;

/**
 * The flask: the player's Ether as a glass drop in a corner of the screen, filled from the bottom up (docs/MANA_CORE.md, «HUD:
 * флакон в правом нижнем углу»; docs/dev/MANA_CORE.md, «HUD: drop gauge»). The server decides everything and tells it in
 * ManaPayload (the value, the reserve, the flags) and PriceQuotePayload (the price of a power that was refused or cooling);
 * this class only draws what it was told, by area (DropShape) and in the palette of the design, with the settings of HudConfig.
 * <p>
 * Attached after the hotbar like the armor cooldowns, so F1 hides it and a spectator, who has another bar, does not see it; it
 * is not drawn in creative either, and by default only while the player has a master item (hud.display). Then: the number
 * left of the drop (floor, never «0%» above zero and never «100%» before full), the marks (the 30% line, the half line at 10%,
 * quarter ticks on the rim, the tick of the cheapest ready event outside the left rim); the price of a pressed power as a cream
 * slice for 30 ticks with «-14»; a refusal flash (red outline, a red wash on the empty part) for 6 ticks; a flash of the surface
 * row and a rising bubble for the drops, the surface pulsing at the Hearth, a gold spark at the tip for the second wind. A full
 * flask fades to 35% after 200 ticks and comes back at once on any change; an empty one never fades. Reduced motion drops the
 * flashes, the pulse and the bubble but keeps the price. The Вьюн's projected road drain shimmers on the liquid, with a
 * steady tint in reduced motion.
 * <p>
 * State is static (one client), moved on the client tick; the level eases up and drops at once, and is drawn between the last
 * two ticks by the partial tick. Reset when the connection ends.
 */
public final class ManaHud {
	public static final Identifier ID = Veldar.id("mana_gauge");
	private static final Identifier FRAME = Veldar.id("mana/drop_frame");
	private static final Identifier SHINE = Veldar.id("mana/drop_shine");

	// The palette of the design
	public static final int OUTLINE = 0x18202C;
	public static final int RIM = 0xA88C6A;
	public static final int EMPTY = 0x3A2A20;
	// The Ether is blue (0.2.14, docs/MANA_CORE.md): a vertical gradient from the top of the glass to the bottom
	public static final int FILL_TOP = 0x6DDCCE;
	public static final int FILL_BOTTOM = 0x287BB5;
	public static final int GLINT = 0xE3F7FF;
	// The second wind's spark stays gold
	public static final int SPARK = 0xFFD27A;
	public static final int NOTCH_DARK = 0x2B1B10;
	public static final int CREAM = 0xFFF1D6;
	public static final int REFUSAL = 0xFF5A44;

	// Ticks
	public static final int PREVIEW_TICKS = 30;
	public static final int FLASH_TICKS = 6;
	public static final int GLINT_TICKS = 3;
	public static final int BUBBLE_TICKS = 8;
	public static final int FADE_AFTER = 200;
	public static final int HEARTH_PERIOD = 40;
	public static final int EFFECTS_EASE = 6;
	private static final int BINDWEED_PERIOD = 40;
	private static final int BINDWEED_TINT = 0x69F2BC;
	private static final int CRITICAL_TINT = 0xAB9AD8;
	private static final int CRITICAL_PERIOD = 92;
	// The faded flask keeps this much of its brightness
	public static final float FADED = 0.35F;
	// The slice of a price: cream at half strength; the wash of a refusal: red at a quarter
	private static final int SLICE_ALPHA = 0x80;
	private static final int WASH_ALPHA = 0x40;
	// How the display follows a rising level: the share of the gap closed each tick
	private static final float EASE = 0.2F;
	// The quarter ticks on the rim
	private static final double[] QUARTERS = {0.25, 0.50, 0.75};
	// The look at the player's items and at the cheapest ready event, every this many client ticks
	private static final int LOOK_PERIOD = 5;

	// What the client was last told and what is drawn
	private static float shown;
	private static float shownPrevious;
	private static int centi = -1;
	private static int maxCenti = -1;
	private static byte flags;
	private static byte zone;
	private static int idle;
	private static long ticks;
	private static int previewTicks;
	private static int previewCenti;
	private static boolean previewRefused;
	private static int bindweedCenti;
	private static int flashTicks;
	private static int glintTicks;
	private static int bubbleTicks;
	private static boolean holdsMaster;
	private static int remainderUnits;
	// The TOP_RIGHT corner's move under the effects: from, to, ticks into the move
	private static int effectsFrom;
	private static int effectsTo;
	private static int effectsStep = EFFECTS_EASE;
	private static int draws;

	private ManaHud() {
	}

	public static void register() {
		ClientPlayNetworking.registerGlobalReceiver(ManaPayload.TYPE, (payload, context) -> receive(payload));
		ClientPlayNetworking.registerGlobalReceiver(PriceQuotePayload.TYPE, (payload, context) -> quote(payload));
		ClientPlayNetworking.registerGlobalReceiver(BindweedRoadPayload.TYPE, (payload, context) -> {
			bindweedCenti = payload.forecastCenti();
			idle = 0;
		});
		ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> clear());
		ClientTickEvents.END_CLIENT_TICK.register(ManaHud::tick);
		HudElementRegistry.attachElementAfter(VanillaHudElements.HOTBAR, ID, ManaHud::extract);
		// The glass of the flask, read from its mask when the resources load
		ResourceLoader.get(net.minecraft.server.packs.PackType.CLIENT_RESOURCES).registerReloadListener(Veldar.id("mana_gauge_shape"),
			(net.minecraft.server.packs.resources.ResourceManagerReloadListener) manager -> DropShape.set(DropShapeLoader.read(manager)));
	}

	// ----- What the server told

	/** The Ether payload arrived (render thread): the view first, then what changed on the flask. */
	public static void receive(ManaPayload payload) {
		ClientMana.set(payload);
		boolean first = centi < 0;
		// Any change brings a faded flask back: the value, the reserve, a state flag that went on or off (against the stored ones, before
		// they are replaced), a spend, a drop
		boolean changed = payload.centi() != centi || payload.maxCenti() != maxCenti || flagsOf(payload) != flags || payload.zone() != zone
			|| payload.spent() || payload.drip();
		centi = payload.centi();
		maxCenti = payload.maxCenti();
		flags = (byte) flagsOf(payload);
		zone = payload.zone();
		float target = target();
		if (first) {
			shown = target;
			shownPrevious = target;
		} else if (target < shown) {
			// A spend shows at once
			shown = target;
		}
		if (payload.drip()) {
			glintTicks = GLINT_TICKS;
			bubbleTicks = BUBBLE_TICKS;
		}
		if (changed || first) idle = 0;
	}

	// The state flags of a payload, without the causes (spent, drip)
	private static int flagsOf(ManaPayload payload) {
		return payload.flags() & (ManaPayload.FLAG_BED_WARM | ManaPayload.FLAG_SECOND_WIND | ManaPayload.FLAG_HEARTH);
	}

	/** The price of a pressed power arrived: the cream slice, and for a refusal the red flash. */
	public static void quote(PriceQuotePayload payload) {
		previewTicks = PREVIEW_TICKS;
		previewCenti = payload.centi();
		previewRefused = payload.refused();
		flashTicks = previewRefused ? FLASH_TICKS : 0;
		idle = 0;
	}

	static void clear() {
		ClientMana.clear();
		reset();
	}

	// Everything forgotten: the next payload starts the flask over
	public static void reset() {
		shown = 0;
		shownPrevious = 0;
		centi = -1;
		maxCenti = -1;
		flags = 0;
		zone = 0;
		idle = 0;
		previewTicks = 0;
		previewRefused = false;
		bindweedCenti = 0;
		flashTicks = 0;
		glintTicks = 0;
		bubbleTicks = 0;
		holdsMaster = false;
		remainderUnits = 0;
		effectsFrom = 0;
		effectsTo = 0;
		effectsStep = EFFECTS_EASE;
	}

	// ----- The numbers

	// The share of the reserve that is Ether now, 0 to 1
	private static float target() {
		return maxCenti <= 0 ? 0F : Mth.clamp(centi / (float) maxCenti, 0F, 1F);
	}

	// ----- The client tick

	private static void tick(Minecraft client) {
		tick(client.player, client.isPaused());
	}

	/**
	 * One client tick of the flask (public for the tests). A paused single-player game counts nothing: the server's clock stands still,
	 * and the flashes, the preview and the fade must not run on without it.
	 */
	public static void tick(@Nullable LocalPlayer player, boolean paused) {
		if (paused) return;
		ticks++;
		if (player == null) return;
		shownPrevious = shown;
		float target = target();
		if (shown < target) {
			float next = shown + (target - shown) * EASE;
			shown = target - next < 0.0005F ? target : next;
		} else if (shown > target) {
			shown = target;
		}
		if (previewTicks > 0) previewTicks--;
		if (flashTicks > 0) flashTicks--;
		if (glintTicks > 0) glintTicks--;
		if (bubbleTicks > 0) bubbleTicks--;
		if (isFull() && previewTicks == 0 && flashTicks == 0) idle++;
		if (ticks % LOOK_PERIOD == 0) look(player);
		int wanted = HudConfig.current().corner() == HudConfig.Corner.TOP_RIGHT ? effectsWanted(player) : 0;
		if (wanted != effectsTo) {
			effectsFrom = effectsNow(0F);
			effectsTo = wanted;
			effectsStep = 0;
		} else if (effectsStep < EFFECTS_EASE) {
			effectsStep++;
		}
	}

	private static boolean isFull() {
		return maxCenti > 0 && centi >= maxCenti;
	}

	// Whether the player carries a master item, and the price of the cheapest event power that is ready
	private static void look(LocalPlayer player) {
		holdsMaster = holdsMaster(player.getInventory());
		remainderUnits = holdsMaster ? cheapestReadyEvent(player) : 0;
	}

	public static boolean holdsMaster(Inventory inventory) {
		for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
			ItemStack stack = inventory.getItem(slot);
			if (!stack.isEmpty() && Masters.byItem(stack.getItem()).isPresent()) return true;
		}
		return false;
	}

	/**
	 * The price in whole units of the cheapest event power the player could press now: of the main hand and the worn pieces
	 * that are his genuine masters at a stage that grants it, the grants of the class event with a key, whose cooldown is
	 * not running. 0 when there is none (no tick is drawn). Read from the client's copies of the power table and the registry
	 * view, as the cooldown sweep is.
	 */
	public static int cheapestReadyEvent(LocalPlayer player) {
		int reserve = maxCenti / 100;
		if (reserve <= 0) return 0;
		ItemCooldowns cooldowns = player.getCooldowns();
		UUID who = player.getUUID();
		int best = 0;
		net.minecraft.world.entity.EquipmentSlot[] slots = {net.minecraft.world.entity.EquipmentSlot.MAINHAND, net.minecraft.world.entity.EquipmentSlot.HEAD,
			net.minecraft.world.entity.EquipmentSlot.CHEST, net.minecraft.world.entity.EquipmentSlot.LEGS, net.minecraft.world.entity.EquipmentSlot.FEET};
		for (net.minecraft.world.entity.EquipmentSlot slot : slots) {
			ItemStack stack = player.getItemBySlot(slot);
			ArtifactData data = Artifacts.data(stack);
			if (data == null || PowerSlot.of(stack).equipmentSlot() != slot) continue;
			int stage = switch (ClientMasterView.status(data)) {
				case ClientMasterView.Issued issued -> issued.entry().grants(who) ? issued.entry().stage() : -1;
				case ClientMasterView.Omitted omitted -> {
					boolean matchingItem = data.master().flatMap(Masters::byId).filter(def -> stack.is(def.item())).isPresent();
					yield matchingItem && (data.isOwner(who) || data.isAllowed(who)) ? data.stage() : -1;
				}
				default -> -1;
			};
			if (stage < 0) continue;
			for (PowerGrant grant : ClientPowerTable.get().grants(stack, data)) {
				if (grant.manaClass().orElse(null) != ManaClass.EVENT || grant.key() == PowerKey.NONE || grant.mana() <= 0) continue;
				if (stage < grant.minStage()) continue;
				if (grant.hasCooldown() && cooldowns.isOnCooldown(CooldownProbes.of(grant.power()))) continue;
				int price = Math.min(grant.mana(), reserve);
				if (best == 0 || price < best) best = price;
			}
		}
		return best;
	}

	// The rows of effect icons under which the top right corner sits: only those the player sees
	private static int effectsWanted(LocalPlayer player) {
		boolean beneficial = false;
		boolean harmful = false;
		for (MobEffectInstance effect : player.getActiveEffects()) {
			if (!effect.showIcon()) continue;
			if (effect.getEffect().value().isBeneficial()) beneficial = true; else harmful = true;
		}
		return ManaHudLayout.effectsOffset(beneficial, harmful);
	}

	/** Where the top right corner is moving to, in px below its place (the row of effect icons the player sees; tests). */
	public static int effectsTarget() {
		return effectsTo;
	}

	// The offset eased over six ticks, between the last tick and this one by the partial tick
	private static int effectsNow(float partial) {
		float t = Math.min(EFFECTS_EASE, effectsStep + partial) / EFFECTS_EASE;
		return Math.round(effectsFrom + (effectsTo - effectsFrom) * t);
	}

	// ----- What is drawn where

	/** The screen scale of the drawing now: the setting, with auto doubling on a big window at GUI scale 1. */
	public static int scale(Minecraft client, HudConfig config) {
		return ManaHudLayout.resolveScale(config.scale(), client.getWindow().getGuiScale(), client.getWindow().getScreenHeight());
	}

	static boolean leftHanded(Minecraft client) {
		return client.options.mainHand().get() == HumanoidArm.LEFT;
	}

	/** Whether the flask is drawn now (the player, the settings, a master item); F1 and spectator are the hook's. */
	static boolean visible(Minecraft client, @Nullable LocalPlayer player) {
		if (player == null || player.isSpectator() || player.isCreative() || centi < 0) return false;
		return HudConfig.current().display() == HudConfig.Display.ALWAYS || holdsMaster;
	}

	/** What the flask covers on this screen when it is drawn, null when it is not: what the other rows go round. */
	public static @Nullable List<HudRect> footprint(int guiWidth, int guiHeight) {
		Minecraft client = Minecraft.getInstance();
		if (!visible(client, client.player)) return null;
		HudConfig config = HudConfig.current();
		return layout(client, config, guiWidth, guiHeight, 0F).blocked();
	}

	public static void extract(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
		Minecraft client = Minecraft.getInstance();
		LocalPlayer player = client.player;
		if (!visible(client, player)) return;
		draws++;
		HudConfig config = HudConfig.current();
		float partial = deltaTracker.getGameTimeDeltaPartialTick(true);
		ManaHudLayout.Layout layout = layout(client, config, graphics.guiWidth(), graphics.guiHeight(), partial);
		draw(graphics, client.font, config, layout, Mth.lerp(partial, shownPrevious, shown), partial);
	}

	private static ManaHudLayout.Layout layout(Minecraft client, HudConfig config, int width, int height, float partial) {
		int textWidth = ManaHudLayout.textWidth(config.text());
		if (textWidth > 0 && previewTicks > 0) textWidth = Math.max(textWidth, client.font.width(previewText()) + 2);
		return ManaHudLayout.layout(width, height, config, scale(client, config), leftHanded(client), effectsNow(partial), textWidth);
	}

	// ----- Drawing

	private static int argb(int rgb, float alpha) {
		return (Mth.clamp(Math.round(alpha * 255F), 0, 255) << 24) | (rgb & 0xFFFFFF);
	}

	private static int argb(int rgb, int alpha, float fade) {
		return (Mth.clamp(Math.round(alpha * fade), 0, 255) << 24) | (rgb & 0xFFFFFF);
	}

	/** The colour of the liquid at a row of the glass of h rows: FILL_TOP at the top row, FILL_BOTTOM at the last. */
	public static int fillAt(int row, int h) {
		return h <= 1 ? FILL_BOTTOM : mix(FILL_TOP, FILL_BOTTOM, Mth.clamp(row / (float) (h - 1), 0.0F, 1.0F));
	}

	// The colour with its brightness scaled (amount rides on brightness, not hue)
	private static int bright(int rgb, float factor) {
		int r = Mth.clamp(Math.round(((rgb >> 16) & 0xFF) * factor), 0, 255);
		int g = Mth.clamp(Math.round(((rgb >> 8) & 0xFF) * factor), 0, 255);
		int b = Mth.clamp(Math.round((rgb & 0xFF) * factor), 0, 255);
		return (r << 16) | (g << 8) | b;
	}

	private static int mix(int a, int b, float t) {
		int r = Math.round(((a >> 16) & 0xFF) * (1 - t) + ((b >> 16) & 0xFF) * t);
		int g = Math.round(((a >> 8) & 0xFF) * (1 - t) + ((b >> 8) & 0xFF) * t);
		int bl = Math.round((a & 0xFF) * (1 - t) + (b & 0xFF) * t);
		return (r << 16) | (g << 8) | bl;
	}

	/** How many pixels the drip bubble has risen when it has this many ticks left (BUBBLE_TICKS down to 1): 0 at the start, 2 at the end. */
	public static int bubbleRise(int ticksLeft) {
		return Mth.clamp((BUBBLE_TICKS - ticksLeft) * 3 / BUBBLE_TICKS, 0, 2);
	}

	/** The brightness the whole flask is drawn at: faded when it is full and nothing has happened for a while. */
	public static float fade() {
		return isFull() && idle >= FADE_AFTER && previewTicks == 0 && flashTicks == 0 ? FADED : 1.0F;
	}

	private static void draw(GuiGraphicsExtractor g, Font font, HudConfig config, ManaHudLayout.Layout layout, float level, float partial) {
		DropShape shape = DropShape.get();
		boolean still = config.reduceMotion();
		float fade = fade();
		int s = layout.scale();
		HudRect drop = layout.drop();
		g.pose().pushMatrix();
		g.pose().translate(drop.x(), drop.y());
		g.pose().scale(s, s);
		int inset = DropShape.BORDER;
		int h = shape.height();
		int rows = shape.rows(level);
		boolean flash = flashTicks > 0 && !still;

		g.blitSprite(RenderPipelines.GUI_TEXTURED, FRAME, 0, 0, ManaHudLayout.DROP_W, ManaHudLayout.DROP_H, argb(0xFFFFFF, fade));

		// The red wash over the empty part, while the refusal flashes
		if (flash) {
			for (int row = 0; row < h - rows; row++) {
				g.fill(inset + shape.left(row), inset + row, inset + shape.right(row), inset + row + 1, argb(REFUSAL, WASH_ALPHA, fade));
			}
		}

		// The liquid, bottom up: the surface row lighter, flashing at a drip, pulsing at the Hearth
		if (rows > 0) {
			float pulse = 1.0F;
			if (!still && (flags & ManaPayload.FLAG_HEARTH) != 0) pulse += 0.08F * Mth.sin((float) ((ticks + partial) * Math.PI * 2.0 / HEARTH_PERIOD));
			int surface = shape.surfaceRow(rows);
			for (int row = surface; row < h; row++) {
				int color = fillAt(row, h);
				if (row == surface) color = mix(color, GLINT, 0.4F);
				if (zone == ManaRules.ZONE_VOID) color = mix(color, CRITICAL_TINT, 0.45F);
				if (row == surface) {
					color = bright(color, pulse);
					if (glintTicks > 0 && !still) color = GLINT;
				}
				g.fill(inset + shape.left(row), inset + row, inset + shape.right(row), inset + row + 1, argb(color, fade));
			}
			bindweed(g, shape, fade, level, rows, partial, still);
			// A bubble rises two pixels from under the surface, in one column
			if (bubbleTicks > 0 && !still && rows >= 5) {
				int row = surface + 3 - bubbleRise(bubbleTicks);
				int centre = inset + (shape.left(row) + shape.right(row)) / 2;
				g.fill(centre - 1, inset + row, centre, inset + row + 1, argb(GLINT, fade));
			}
		}

		marks(g, shape, fade);
		coldRim(g, shape, fade, still, partial);
		if (previewTicks > 0) preview(g, shape, fade, level);
		g.blitSprite(RenderPipelines.GUI_TEXTURED, SHINE, 0, 0, ManaHudLayout.DROP_W, ManaHudLayout.DROP_H, argb(0xFFFFFF, fade));

		// The refusal's red outline, over the frame's own
		if (flash) {
			for (int[] pixel : shape.outline()) g.fill(pixel[0], pixel[1], pixel[0] + 1, pixel[1] + 1, argb(REFUSAL, fade));
		}
		// The second wind: a gold spark at the tip
		if ((flags & ManaPayload.FLAG_SECOND_WIND) != 0) {
			int tip = shape.left(0) + inset;
			boolean on = still || ((ticks / 4) & 1) == 0;
			g.fill(tip, 0, tip + 2, 2, argb(on ? SPARK : mix(SPARK, OUTLINE, 0.35F), fade));
		}

		// The number: «-14» while the price shows, else the Ether
		if (layout.text().w() > 0) number(g, font, config, layout, fade);
		g.pose().popMatrix();
	}

	private static void bindweed(GuiGraphicsExtractor g, DropShape shape, float fade, float level, int rows, float partial, boolean still) {
		if (bindweedCenti <= 0 || maxCenti <= 0 || !ClientSigns.hasActive(SignIds.BINDWEED, partial)) return;
		float afterRoad = level - bindweedCenti / (float) maxCenti;
		// At small costs the area can round to the same row. Keep the surface tinted while the road draws Ether.
		int bottom = Math.min(rows - 1, shape.rows(afterRoad));
		float phase = (float) ((ticks % BINDWEED_PERIOD + partial) * (2 * Math.PI / BINDWEED_PERIOD));
		float opacity = still ? 0.35F : 0.35F + 0.15F * Mth.sin(phase);
		int tint = argb(BINDWEED_TINT, opacity * fade);
		int inset = DropShape.BORDER;
		for (int row = shape.height() - rows; row < shape.height() - bottom; row++) {
			g.fill(inset + shape.left(row), inset + row, inset + shape.right(row), inset + row + 1, tint);
		}
	}

	private static void coldRim(GuiGraphicsExtractor g, DropShape shape, float fade, boolean still, float partial) {
		if (zone == ManaRules.ZONE_WARM) return;
		int inset = DropShape.BORDER;
		int shoulder = shape.surfaceRow(shape.rows(0.75));
		if (zone != ManaRules.ZONE_VOID) {
			int light = argb(0xCDE8F7, fade * (zone == ManaRules.ZONE_FROST ? 0.94F : 0.62F));
			int x = inset + shape.left(shoulder) - 1;
			int y = inset + shoulder;
			g.fill(x, y, x + 1, y + 3, light);
			if (zone == ManaRules.ZONE_FROST) {
				int opposite = inset + shape.right(shoulder);
				g.fill(opposite, y, opposite + 1, y + 3, light);
			}
			return;
		}

		// A shallow, slow change on the glass rim. Leave the well clear even at one row or zero.
		float phase = (float) ((ticks % CRITICAL_PERIOD + partial) * Math.PI * 2.0 / CRITICAL_PERIOD);
		float accent = still ? 0.86F : 0.86F + 0.12F * Mth.sin(phase);
		int tint = argb(CRITICAL_TINT, fade * accent);
		for (int row = Math.max(0, shape.height() - 6); row < shape.height(); row++) {
			int y = inset + row;
			int left = inset + shape.left(row) - 1;
			int right = inset + shape.right(row);
			g.fill(left, y, left + 1, y + 1, tint);
			g.fill(right, y, right + 1, y + 1, tint);
		}
	}

	// The lines of the glass: 30% across, 10% half across, the quarters on the rim, the cheapest ready event outside the left rim
	private static void marks(GuiGraphicsExtractor g, DropShape shape, float fade) {
		int inset = DropShape.BORDER;
		int cream = argb(zone > 0 ? 0xCDE8F7 : CREAM, fade);
		int dark = argb(NOTCH_DARK, fade);
		// 30%: the whole width of the glass on its row; 10%: the middle half of it. One row of cream and dark pixels in turn, so one of
		// the two shows on the liquid and on the empty part alike
		int line = shape.surfaceRow(shape.rows(0.30));
		dashes(g, inset + shape.left(line), inset + shape.right(line), inset + line, cream, dark);
		int low = shape.surfaceRow(shape.rows(0.10));
		int quarter = (shape.right(low) - shape.left(low)) / 4;
		dashes(g, inset + shape.left(low) + quarter, inset + shape.right(low) - quarter, inset + low, cream, dark);
		// 25, 50, 75%: two pixels on the inner rim, one on the rim and one in the glass, never across the liquid
		for (double share : QUARTERS) {
			int row = shape.surfaceRow(shape.rows(share));
			int y = inset + row;
			g.fill(inset + shape.left(row) - 1, y, inset + shape.left(row) + 1, y + 1, cream);
			g.fill(inset + shape.right(row) - 1, y, inset + shape.right(row) + 1, y + 1, cream);
		}
		// The tick of the cheapest ready event, outside the left outline
		if (remainderUnits > 0 && maxCenti > 0) {
			int row = shape.surfaceRow(shape.rows(Math.min(1.0, remainderUnits * 100.0 / maxCenti)));
			int edge = shape.left(row);
			int y = inset + row;
			g.fill(edge - 3, y - 1, edge, y + 2, dark);
			g.fill(edge - 3, y, edge, y + 1, cream);
		}
	}

	// A row of pixels from x0 to x1 (not included) in two colours in turn, the first at x0
	private static void dashes(GuiGraphicsExtractor g, int x0, int x1, int y, int first, int second) {
		for (int x = x0; x < x1; x++) g.fill(x, y, x + 1, y + 1, ((x - x0) & 1) == 0 ? first : second);
	}

	/**
	 * The price as a cream slice from the level down by the price, half strength; the part of the price the Ether cannot pay is
	 * drawn above the level, in the empty part, as a red outline, so the shortfall shows.
	 */
	private static void preview(GuiGraphicsExtractor g, DropShape shape, float fade, float level) {
		if (maxCenti <= 0) return;
		int inset = DropShape.BORDER;
		float price = previewCenti / (float) maxCenti;
		int top = shape.rows(level);
		int bottom = shape.rows(Math.max(0F, level - price));
		for (int r = bottom; r < top; r++) {
			int row = shape.height() - 1 - r;
			g.fill(inset + shape.left(row), inset + row, inset + shape.right(row), inset + row + 1, argb(CREAM, SLICE_ALPHA, fade));
		}
		float shortfall = price - level;
		if (shortfall > 0.0F) {
			int upTo = Math.min(shape.height() - 1, shape.rows(Math.min(1.0F, level + shortfall)));
			int red = argb(REFUSAL, fade);
			for (int r = top; r < upTo; r++) {
				int row = shape.height() - 1 - r;
				int x0 = inset + shape.left(row);
				int x1 = inset + shape.right(row);
				g.fill(x0, inset + row, x0 + 1, inset + row + 1, red);
				g.fill(x1 - 1, inset + row, x1, inset + row + 1, red);
				if (r == top || r == upTo - 1) g.fill(x0, inset + row, x1, inset + row + 1, red);
			}
		}
	}

	private static void number(GuiGraphicsExtractor g, Font font, HudConfig config, ManaHudLayout.Layout layout, float fade) {
		String text;
		int color = zone == ManaRules.ZONE_VOID ? 0xD1C3E8 : CREAM;
		if (previewTicks > 0) {
			text = previewText();
			if (previewRefused || centi < previewCenti) color = REFUSAL;
		} else {
			text = HudNumbers.text(config.text(), centi, maxCenti);
		}
		if (text.isEmpty()) return;
		int s = layout.scale();
		HudRect zone = layout.text();
		HudRect drop = layout.drop();
		int width = font.width(text);
		int zoneLeft = (zone.x() - drop.x()) / s;
		int zoneRight = (zone.right() - drop.x()) / s;
		int y = (zone.y() - drop.y()) / s;
		// The zone holds the glyphs and the outline on their open side: the trailing blank column of the font's advance and the outline
		// pixel after it hang over the zone's edge into the gap
		int x = layout.rightAligned() ? zoneRight - width + 1 : zoneLeft + 1;
		int outline = argb(OUTLINE, fade);
		g.text(font, text, x - 1, y, outline, false);
		g.text(font, text, x + 1, y, outline, false);
		g.text(font, text, x, y - 1, outline, false);
		g.text(font, text, x, y + 1, outline, false);
		g.text(font, text, x, y, argb(color, fade), false);
	}

	private static String previewText() {
		int fraction = previewCenti % 100;
		String units = "-" + previewCenti / 100;
		if (fraction == 0) return units;
		return units + (fraction < 10 ? ".0" : ".") + fraction;
	}

	// ----- For the tests

	// How many times the flask was drawn (the hook of F1 and the visibility tests)
	public static int draws() {
		return draws;
	}

	public static float shown() {
		return shown;
	}

	public static int previewTicks() {
		return previewTicks;
	}

	public static int previewCenti() {
		return previewCenti;
	}

	public static int flashTicks() {
		return flashTicks;
	}

	public static int glintTicks() {
		return glintTicks;
	}

	public static int idle() {
		return idle;
	}

	public static int remainderUnits() {
		return remainderUnits;
	}

	public static boolean holdsMaster() {
		return holdsMaster;
	}

	// The state flags the last payload carried
	public static byte flags() {
		return flags;
	}

	// Moves the clock of the idle count (a test of the fade)
	public static void setIdle(int ticks) {
		idle = ticks;
	}
}
