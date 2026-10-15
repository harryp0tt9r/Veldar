package dev.veldar.power;

import java.util.Map;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;

import dev.veldar.Veldar;
import dev.veldar.data.PowerToggles;
import dev.veldar.data.VeldarAttachments;
import dev.veldar.text.Texts;

/**
 * On and off of the TOGGLE powers per player, in the attachment veldar:toggles (saved, copied on death, D10; an absent
 * power is on, the Skript default). A press flips the state through the dispatcher, with no cooldown; the 0.2 passives
 * read state. Server thread only.
 */
public final class Toggles {
	// The Skript sounds of the two toggles: galmir for Ночное зрение, stridar for Поступь бури
	private static final Map<Identifier, Ambience> ON = Map.of(Veldar.id("night_sight"), Ambience.NIGHT_SIGHT_ON,
		Veldar.id("storm_stride"), Ambience.STORM_STRIDE_ON);
	private static final Map<Identifier, Ambience> OFF = Map.of(Veldar.id("night_sight"), Ambience.NIGHT_SIGHT_OFF,
		Veldar.id("storm_stride"), Ambience.STORM_STRIDE_OFF);

	private Toggles() {
	}

	public static boolean state(ServerPlayer player, Identifier power) {
		return VeldarAttachments.toggles(player).isOn(power);
	}

	// Stores the state; nothing is stored while every power is on
	public static void set(ServerPlayer player, Identifier power, boolean on) {
		PowerToggles next = VeldarAttachments.toggles(player).with(power, on);
		player.setAttached(VeldarAttachments.TOGGLES, next.states().isEmpty() ? null : next);
	}

	/**
	 * Flips the power for the player: the new state is stored, its sound plays to the player and the log gets a line.
	 * Returns the action bar notice «<power>: включено.» or «<power>: выключено.» for the dispatcher to send or merge.
	 */
	public static Notice flip(ServerPlayer player, PowerDef power) {
		boolean on = !state(player, power.id());
		set(player, power.id(), on);
		Ambience sound = (on ? ON : OFF).get(power.id());
		if (sound != null) sound.play(player);
		Veldar.LOGGER.info("[Veldar] {} переключил {}: {}", player.getPlainTextName(), power.id(), on ? "вкл" : "выкл");
		return Notice.actionBar(Component.translatable(on ? Texts.TOGGLE_ON : Texts.TOGGLE_OFF, power.name())
			.withStyle(on ? ChatFormatting.AQUA : ChatFormatting.GRAY));
	}
}
