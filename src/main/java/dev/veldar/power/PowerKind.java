package dev.veldar.power;

import com.mojang.serialization.Codec;

import net.minecraft.util.StringRepresentable;

/**
 * ACTIVE: a press runs the effect and starts the cooldown. TOGGLE: a press flips the state (the dispatcher, 0.1.10).
 * PASSIVE: works while the source sounds (0.2).
 */
public enum PowerKind implements StringRepresentable {
	ACTIVE("active"),
	TOGGLE("toggle"),
	PASSIVE("passive");

	public static final Codec<PowerKind> CODEC = StringRepresentable.fromEnum(PowerKind::values);

	private final String name;

	PowerKind(String name) {
		this.name = name;
	}

	@Override
	public String getSerializedName() {
		return name;
	}
}
