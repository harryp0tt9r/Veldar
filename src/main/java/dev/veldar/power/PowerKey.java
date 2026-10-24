package dev.veldar.power;

import com.mojang.serialization.Codec;

import net.minecraft.util.StringRepresentable;

/**
 * The key a grant answers to: X (the main-hand item, then worn armor), Z (worn armor), H (stage 3 powers and the
 * toggles: the walk of X over the H grants) or NONE (passives and powers without a key). H is a data value since 0.2.1
 * so the power files parse, and a pressed key since 0.2.4 (the client sends it, the dispatcher walks it). O and P become
 * new values here when they get powers.
 */
public enum PowerKey implements StringRepresentable {
	X("x"),
	Z("z"),
	H("h"),
	NONE("none");

	public static final Codec<PowerKey> CODEC = StringRepresentable.fromEnum(PowerKey::values);

	private final String name;

	PowerKey(String name) {
		this.name = name;
	}

	// Whether a press of this key reaches the dispatcher: X, Z and H; NONE is no key
	public boolean dispatched() {
		return this == X || this == Z || this == H;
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
