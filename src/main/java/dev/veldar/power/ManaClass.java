package dev.veldar.power;

import com.mojang.serialization.Codec;

import net.minecraft.util.StringRepresentable;

/**
 * The cost class of a grant's Ether price (docs/MANA_CORE.md, «Что платит эфир»): EVENT is a rare strong power on a
 * cooldown (the tier cut applies), WORK a frequent one on a lock, REACTION a power that fires by itself per trigger,
 * ROAD the class Д of Вьюн only (a search price plus a price per second while the trail burns), DRIP the class П: a
 * passive paying a share of the reserve by the drop (Торная дорога by the second). The free class 0 is the absence of
 * a class on the grant. In 0.2.1 this is data only; charging comes with 0.2.2.
 */
public enum ManaClass implements StringRepresentable {
	EVENT("event"),
	WORK("work"),
	REACTION("reaction"),
	ROAD("road"),
	DRIP("drip");

	public static final Codec<ManaClass> CODEC = StringRepresentable.fromEnum(ManaClass::values);

	private final String name;

	ManaClass(String name) {
		this.name = name;
	}

	@Override
	public String getSerializedName() {
		return name;
	}
}
