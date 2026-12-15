package dev.veldar.power;

import com.mojang.serialization.Codec;

import net.minecraft.util.StringRepresentable;

/**
 * Extra conditions of a grant, checked by the dispatcher (0.1.10) before access: EMPTY_MAIN_HAND = nothing in the
 * main hand; LOOKING_AT_BLOCK = a block within 6 blocks in the crosshair (Skript «пустой рукой, глядя на блок»).
 */
public enum PowerCondition implements StringRepresentable {
	EMPTY_MAIN_HAND("empty_main_hand"),
	LOOKING_AT_BLOCK("looking_at_block"),
	SNEAKING("sneaking");

	public static final Codec<PowerCondition> CODEC = StringRepresentable.fromEnum(PowerCondition::values);

	private final String name;

	PowerCondition(String name) {
		this.name = name;
	}

	@Override
	public String getSerializedName() {
		return name;
	}
}
