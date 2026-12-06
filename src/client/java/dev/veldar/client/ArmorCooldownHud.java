package dev.veldar.client;

import java.util.ArrayList;
import java.util.List;

import org.jspecify.annotations.Nullable;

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
import dev.veldar.hud.HudRect;
import dev.veldar.hud.HudRows;
import dev.veldar.power.PowerSlot;

/**
 * Worn armor has no slot in the hotbar, so its cooling powers show here (§5.5, FT-C12): one 16 px icon per worn artifact
 * piece with a power cooling down, drawn as an item with its decorations, so the cooldown overlay sweeps it as in the
 * hotbar (GuiGraphicsExtractorMixin). Invalid and blank masters show nothing, as in the hotbar. The row starts 124 px right
 * of the centre, clear of a left-handed player's offhand slot (+91..+120) and the attack indicator (+97..+115), on the
 * hotbar's item line, 18 px apart, and wraps 18 px up before the right edge. Attached after the hotbar, so it shares its
 * render condition: hidden with F1 and in spectator mode. Since 0.2.5 it goes round the flask's footprint (ManaHud).
 */
public final class ArmorCooldownHud {
	public static final Identifier ID = Veldar.id("armor_cooldowns");
	public static final int START = HudRows.ARMOR_START;
	public static final int STEP = HudRows.STEP;
	public static final int BOTTOM = HudRows.BOTTOM;
	public static final int MARGIN = HudRows.MARGIN;
	public static final int SIZE = HudRows.SIZE;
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
		draw(graphics, minecraft, cooling(player, partialTick));
	}

	/** Draws these pieces where the row puts them, going round the flask when it is drawn (the body of extract, also for the tests). */
	public static void draw(GuiGraphicsExtractor graphics, Minecraft minecraft, List<ItemStack> stacks) {
		for (Icon icon : layout(stacks, graphics.guiWidth(), graphics.guiHeight(), ManaHud.footprint(graphics.guiWidth(), graphics.guiHeight()))) {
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

	// Where each icon goes on a screen of this GUI size with nothing in the way
	public static List<Icon> layout(List<ItemStack> stacks, int guiWidth, int guiHeight) {
		return layout(stacks, guiWidth, guiHeight, null);
	}

	/**
	 * Where each icon goes when the flask is in the way (0.2.5, blocked: what it covers, null: nothing). An icon that would touch it, or
	 * the right edge, starts the next row, which is 18 px higher; a first icon that touches it lifts the row until it is clear:
	 * 2 icons to a row at a GUI 427 wide, 3 at 480, and at 320 the row lifts to H - 55.
	 */
	public static List<Icon> layout(List<ItemStack> stacks, int guiWidth, int guiHeight, @Nullable List<HudRect> blocked) {
		List<int[]> places = HudRows.armor(stacks.size(), guiWidth, guiHeight, blocked);
		List<Icon> icons = new ArrayList<>(stacks.size());
		for (int i = 0; i < stacks.size(); i++) icons.add(new Icon(stacks.get(i), places.get(i)[0], places.get(i)[1]));
		return icons;
	}
}
