package dev.veldar.data;

import java.util.HashMap;
import java.util.Map;

import com.mojang.serialization.Codec;

import net.minecraft.resources.Identifier;

/**
 * On or off per TOGGLE power (attachment veldar:toggles, saved and copied on death, D10). Only a state that differs from
 * the power's default is stored (PowerDef.defaultOn, true unless the file says otherwise: the Skript rule «absent = on»;
 * Подруб is off by default, 0.2.4), so a toggle nobody flipped, or flipped back, takes up no room and reads its default
 * as it is now; an id the table no longer knows is harmless. The one-argument forms are the 0.1 shape, a default of on.
 */
public record PowerToggles(Map<Identifier, Boolean> states) {
	public static final PowerToggles EMPTY = new PowerToggles(Map.of());
	public static final Codec<PowerToggles> CODEC = Codec.unboundedMap(Identifier.CODEC, Codec.BOOL)
		.xmap(PowerToggles::new, PowerToggles::states);

	public PowerToggles {
		states = Map.copyOf(states);
	}

	public boolean isOn(Identifier power) {
		return isOn(power, true);
	}

	public boolean isOn(Identifier power, boolean defaultOn) {
		return states.getOrDefault(power, defaultOn);
	}

	public PowerToggles with(Identifier power, boolean on) {
		return with(power, on, true);
	}

	// The state set; a state equal to the default is not kept
	public PowerToggles with(Identifier power, boolean on, boolean defaultOn) {
		Map<Identifier, Boolean> next = new HashMap<>(states);
		if (on == defaultOn) {
			next.remove(power);
		} else {
			next.put(power, on);
		}
		return new PowerToggles(next);
	}
}
