package dev.veldar.data;

import java.util.HashMap;
import java.util.Map;

import com.mojang.serialization.Codec;

import net.minecraft.resources.Identifier;

/**
 * On or off per TOGGLE power (attachment veldar:toggles, saved and copied on death, D10). An absent id is on, the
 * Skript default, so only switched-off powers are stored; an id the table no longer knows is harmless.
 */
public record PowerToggles(Map<Identifier, Boolean> states) {
	public static final PowerToggles EMPTY = new PowerToggles(Map.of());
	public static final Codec<PowerToggles> CODEC = Codec.unboundedMap(Identifier.CODEC, Codec.BOOL)
		.xmap(PowerToggles::new, PowerToggles::states);

	public PowerToggles {
		states = Map.copyOf(states);
	}

	public boolean isOn(Identifier power) {
		return states.getOrDefault(power, true);
	}

	public PowerToggles with(Identifier power, boolean on) {
		Map<Identifier, Boolean> next = new HashMap<>(states);
		if (on) {
			next.remove(power);
		} else {
			next.put(power, false);
		}
		return new PowerToggles(next);
	}
}
