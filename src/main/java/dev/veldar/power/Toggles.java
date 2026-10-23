package dev.veldar.power;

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
 * read state. The state of an id the table no longer has is kept and ignored. The toggles of the 0.2 table (Подруб,
 * Искупление) sit on H, which is wired in 0.2.4, and have no sound yet. Server thread only.
 */
public final class Toggles {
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
	 * Flips the power for the player: the new state is stored and the log gets a line.
	 * Returns the action bar notice «<power>: включено.» or «<power>: выключено.» for the dispatcher to send or merge.
	 */
	public static Notice flip(ServerPlayer player, PowerDef power) {
		boolean on = !state(player, power.id());
		set(player, power.id(), on);
		Veldar.LOGGER.info("[Veldar] {} переключил {}: {}", player.getPlainTextName(), power.id(), on ? "вкл" : "выкл");
		return Notice.actionBar(Component.translatable(on ? Texts.TOGGLE_ON : Texts.TOGGLE_OFF, power.name())
			.withStyle(on ? ChatFormatting.AQUA : ChatFormatting.GRAY));
	}
}
