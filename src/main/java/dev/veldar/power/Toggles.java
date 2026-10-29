package dev.veldar.power;

import java.util.Map;

import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;

import dev.veldar.Veldar;
import dev.veldar.data.PowerToggles;
import dev.veldar.data.VeldarAttachments;
import dev.veldar.text.Cues.Cue;

/**
 * On and off of the TOGGLE powers per player, in the attachment veldar:toggles (saved, copied on death, D10). A toggle
 * nobody flipped reads the default of its power (PowerDef.defaultOn, on unless the file says otherwise: Подруб is off,
 * Отвод on, docs/powers). A press flips the state through the dispatcher, free: no Ether, no cooldown (what a power
 * costs when it works is paid by the power, never by the flip); the 0.2 powers read the state. The state of an id the
 * table no longer has is kept and ignored, and such an id reads on. The toggles of the 0.2 table (Подруб, Искупление) sit
 * on H (0.2.4); the Подруб strikes the axe when it flips (0.2.11), the others are silent. Server thread only.
 */
public final class Toggles {
	// The toggles that make a sound when they flip, heard by the player who flipped them (docs/powers/windfall.md: «звук топора»)
	private static final Map<Identifier, Ambience> FLIP_SOUNDS = Map.of(Veldar.id("undercut"), Ambience.UNDERCUT_FLIP);

	private Toggles() {
	}

	// What the power's file says a never-flipped toggle reads; on for an id the table does not have
	public static boolean defaultOn(Identifier power) {
		return Powers.def(power).map(PowerDef::defaultOn).orElse(true);
	}

	public static boolean state(ServerPlayer player, Identifier power) {
		return VeldarAttachments.toggles(player).isOn(power, defaultOn(power));
	}

	// Stores the state; nothing is stored while every toggle reads its default
	public static void set(ServerPlayer player, Identifier power, boolean on) {
		PowerToggles next = VeldarAttachments.toggles(player).with(power, on, defaultOn(power));
		player.setAttached(VeldarAttachments.TOGGLES, next.states().isEmpty() ? null : next);
	}

	/**
	 * Flips the power for the player: the new state is stored and the log gets a line. Free: nothing is spent and no
	 * cooldown starts. Returns the cue for the dispatcher to play: ACK when it flips on, INTERRUPT when it flips off
	 * (no text: the sign and the sound tell the state).
	 */
	public static Notice flip(ServerPlayer player, PowerDef power) {
		boolean on = !state(player, power.id());
		set(player, power.id(), on);
		Ambience sound = FLIP_SOUNDS.get(power.id());
		if (sound != null) sound.play(player);
		Veldar.LOGGER.info("[Veldar] {} переключил {}: {}", player.getPlainTextName(), power.id(), on ? "вкл" : "выкл");
		return Notice.cue(on ? Cue.ACK : Cue.INTERRUPT);
	}
}
