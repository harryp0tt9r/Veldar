package dev.veldar.client;

import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.ARGB;
import net.minecraft.util.Mth;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;

import dev.veldar.Veldar;
import dev.veldar.hud.HudConfig;
import dev.veldar.mana.ManaRules;

/** The vanilla powder-snow outline at the Ether zone's own alpha, independent of vanilla freezing. */
public final class ChillOverlay {
	public static final Identifier TEXTURE = Identifier.withDefaultNamespace("textures/misc/powder_snow_outline.png");
	private static long ticks;

	private ChillOverlay() {
	}

	public static void register() {
		HudElementRegistry.attachElementAfter(VanillaHudElements.MISC_OVERLAYS, Veldar.id("chill_overlay"), ChillOverlay::extract);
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
		if (ticks % period == 0) player.playSound(SoundEvents.PLAYER_BREATH, mana.zone() == ManaRules.ZONE_VOID ? 0.35F : 0.20F, 0.7F);
	}

	public static float alpha(ClientMana.View mana, float partial, boolean reduceMotion) {
		double reserveStrength = Mth.clamp((mana.maxCenti() / 100.0 - 15.0) / 35.0, 0.0, 1.0);
		double strength = Math.max(0.35, reserveStrength);
		float base = switch (mana.zone()) {
			case ManaRules.ZONE_CHILL -> 0.18F;
			case ManaRules.ZONE_FROST -> 0.35F;
			default -> 0.55F;
		};
		float breath = mana.zone() == ManaRules.ZONE_VOID && !reduceMotion
			? 0.85F + 0.15F * Mth.sin((float) ((ticks + partial) * Math.PI * 2.0 / 60.0)) : 1.0F;
		return Mth.clamp(base * (float) strength * breath, 0.0F, 1.0F);
	}

	public static void extract(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
		LocalPlayer player = Minecraft.getInstance().player;
		ClientMana.View mana = ClientMana.get();
		if (player == null || mana == null || player.isCreative() || player.isSpectator() || mana.zone() == ManaRules.ZONE_WARM) return;
		float partial = deltaTracker.getGameTimeDeltaPartialTick(true);
		int color = ARGB.white(alpha(mana, partial, HudConfig.current().reduceMotion()));
		int width = graphics.guiWidth();
		int height = graphics.guiHeight();
		graphics.blit(RenderPipelines.GUI_TEXTURED, TEXTURE, 0, 0, 0F, 0F, width, height, width, height, color);
	}
}
