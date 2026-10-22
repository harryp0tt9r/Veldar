package dev.veldar.client;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemCooldowns;
import net.minecraft.world.item.ItemStack;

import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;

import dev.veldar.Veldar;
import dev.veldar.power.PowerSlot;

/**
 * Worn armor has no slot in the hotbar, so its cooling powers show here (§5.5, FT-C12): one 16 px icon per worn artifact
 * piece with a power cooling down, drawn as an item with its decorations, so the cooldown overlay sweeps it as in the
 * hotbar (GuiGraphicsExtractorMixin). Twins and blank masters show nothing, as in the hotbar. The row starts 124 px right
 * of the centre, clear of a left-handed player's offhand slot (+91..+120) and the attack indicator (+97..+115), on the
 * hotbar's item line, 18 px apart, and wraps 18 px up before the right edge. Attached after the hotbar, so it shares its
 * render condition: hidden with F1 and in spectator mode.
 */
public final class ArmorCooldownHud {
	public static final Identifier ID = Veldar.id("armor_cooldowns");
	public static final int START = 124;
	public static final int STEP = 18;
	public static final int BOTTOM = 19;
	public static final int MARGIN = 2;
	public static final int SIZE = 16;
	private static final List<EquipmentSlot> SLOTS = List.of(EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET);

	public record Icon(ItemStack stack, int x, int y) {
	}

	private ArmorCooldownHud() {
	}

	public static void register() {
		HudElementRegistry.attachElementAfter(VanillaHudElements.HOTBAR, ID, ArmorCooldownHud::extract);
	}

	public static void extract(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
		Minecraft minecraft = Minecraft.getInstance();
		LocalPlayer player = minecraft.player;
		if (player == null || player.isSpectator()) return;
		float partialTick = deltaTracker.getGameTimeDeltaPartialTick(true);
		for (Icon icon : layout(cooling(player, partialTick), graphics.guiWidth(), graphics.guiHeight())) {
			graphics.item(icon.stack(), icon.x(), icon.y());
			graphics.itemDecorations(minecraft.font, icon.stack(), icon.x(), icon.y());
		}
	}

	// The worn pieces in their own armor slots whose powers cool down, head to feet
	public static List<ItemStack> cooling(Player player, float partialTick) {
		ItemCooldowns cooldowns = player.getCooldowns();
		List<ItemStack> out = new ArrayList<>();
		for (EquipmentSlot slot : SLOTS) {
			ItemStack worn = player.getItemBySlot(slot);
			if (PowerSlot.of(worn).equipmentSlot() != slot) continue;
			if (CooldownProbes.percent(cooldowns, worn, partialTick, 0F) > 0F) out.add(worn);
		}
		return out;
	}

	// Where each icon goes on a screen of this GUI size; the first icon of a row always fits on a GUI at least 320 wide
	public static List<Icon> layout(List<ItemStack> stacks, int guiWidth, int guiHeight) {
		int startX = guiWidth / 2 + START;
		int x = startX;
		int y = guiHeight - BOTTOM;
		List<Icon> icons = new ArrayList<>(stacks.size());
		for (ItemStack stack : stacks) {
			if (x != startX && x + SIZE > guiWidth - MARGIN) {
				x = startX;
				y -= STEP;
			}
			icons.add(new Icon(stack, x, y));
			x += STEP;
		}
		return icons;
	}
}
