package dev.veldar.power;

import com.mojang.serialization.Codec;

import net.minecraft.util.StringRepresentable;

/**
 * The key a grant answers to: X (the main-hand item, then worn armor), Z (worn armor) or NONE (passives and powers
 * without a key yet). The reserve keys H/O/P become new values here when they get powers.
 */
public enum PowerKey implements StringRepresentable {
	X("x"),
	Z("z"),
	NONE("none");

	public static final Codec<PowerKey> CODEC = StringRepresentable.fromEnum(PowerKey::values);

	private final String name;

	PowerKey(String name) {
		this.name = name;
	}

	// The key of a serialized name; a name this side does not know is NONE, which no press dispatches
	public static PowerKey byName(String name) {
		for (PowerKey key : values()) {
			if (key.name.equals(name)) return key;
		}
		return NONE;
	}

	@Override
	public String getSerializedName() {
		return name;
	}
}
