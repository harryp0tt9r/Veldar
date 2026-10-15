package dev.veldar.power;

import com.mojang.serialization.Codec;

import net.minecraft.util.StringRepresentable;

/**
 * Who grants a power. MASTER: the masters' own table (0.1). FUSION: a crystal pair in a player artifact, the same
 * power id as the master's with copy parameters (0.5). CRYSTAL: a passive per crystal and item group (0.5). SET: a
 * set bonus resolved per player by the loadout (0.4, 0.7).
 */
public enum GrantSource implements StringRepresentable {
	MASTER("master"),
	FUSION("fusion"),
	CRYSTAL("crystal"),
	SET("set");

	public static final Codec<GrantSource> CODEC = StringRepresentable.fromEnum(GrantSource::values);

	private final String name;

	GrantSource(String name) {
		this.name = name;
	}

	@Override
	public String getSerializedName() {
		return name;
	}
}
