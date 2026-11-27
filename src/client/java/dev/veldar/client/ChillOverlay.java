package dev.veldar.client;

import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.Mth;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;

import dev.veldar.Veldar;
import dev.veldar.hud.HudConfig;
import dev.veldar.mana.ManaRules;

/** Cold shadows and breath; no vanilla mob effects or effect icons are involved. */
public final class ChillOverlay {
	private static long ticks;

	private ChillOverlay() {
	}

	public static void register() {
		HudElementRegistry.attachElementBefore(VanillaHudElements.HOTBAR, Veldar.id("chill_overlay"), ChillOverlay::extract);
		ClientTickEvents.END_CLIENT_TICK.register(ChillOverlay::tick);
	}

	private static void tick(Minecraft client) {
		if (client.isPaused()) return;
		ticks++;
		LocalPlayer player = client.player;
		ClientMana.View mana = ClientMana.get();
		if (player == null || mana == null || player.isCreative() || player.isSpectator() || mana.zone() == ManaRules.ZONE_WARM) return;
		int period = switch (mana.zone()) {
			case ManaRules.ZONE_CHILL -> 160;
			case ManaRules.ZONE_FROST -> 100;
			default -> 60;
		};
		if (ticks % period == 0) {
			player.playSound(SoundEvents.PLAYER_BREATH, mana.zone() == ManaRules.ZONE_VOID ? 0.35F : 0.20F, 0.7F);
			if (mana.zone() == ManaRules.ZONE_VOID) player.playSound(SoundEvents.BEACON_AMBIENT, 0.15F, 0.5F);
		}
	}

	public static void extract(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
		LocalPlayer player = Minecraft.getInstance().player;
		ClientMana.View mana = ClientMana.get();
		if (player == null || mana == null || player.isCreative() || player.isSpectator() || mana.zone() == ManaRules.ZONE_WARM) return;
		double reserveStrength = Mth.clamp((mana.maxCenti() / 100.0 - 15.0) / 35.0, 0.0, 1.0);
		double strength = Math.max(0.35, reserveStrength);
		float base = switch (mana.zone()) {
			case ManaRules.ZONE_CHILL -> 0.18F;
			case ManaRules.ZONE_FROST -> 0.35F;
			default -> 0.55F;
		};
		float partial = deltaTracker.getGameTimeDeltaPartialTick(true);
		float breath = mana.zone() == ManaRules.ZONE_VOID && !HudConfig.current().reduceMotion()
			? 0.85F + 0.15F * Mth.sin((float) ((ticks + partial) * Math.PI * 2.0 / 60.0)) : 1.0F;
		int alpha = Mth.clamp(Math.round(base * (float) strength * breath * 255.0F), 0, 255) << 24;
		int color = alpha | 0x4A6078;
		int width = graphics.guiWidth();
		int height = graphics.guiHeight();
		int thickness = Math.max(2, Math.min(width, height) / 30);
		for (int frame = 0; frame < 6; frame++) {
			int inset = frame * thickness;
			int w = width - inset * 2;
			int h = height - inset * 2;
			if (w <= 0 || h <= 0) break;
			graphics.fill(inset, inset, inset + w, inset + thickness, color);
			graphics.fill(inset, inset + h - thickness, inset + w, inset + h, color);
			graphics.fill(inset, inset + thickness, inset + thickness, inset + h - thickness, color);
			graphics.fill(inset + w - thickness, inset + thickness, inset + w, inset + h - thickness, color);
		}
	}
}
