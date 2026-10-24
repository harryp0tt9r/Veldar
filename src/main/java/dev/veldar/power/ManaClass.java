package dev.veldar.power;

import com.mojang.serialization.Codec;

import net.minecraft.util.StringRepresentable;

/**
 * The cost class of a grant's Ether price (docs/MANA_CORE.md, «Что платит эфир»): EVENT is a rare strong power on a
 * cooldown (the tier cut applies), WORK a frequent one on a lock, REACTION a power that fires by itself per trigger,
 * ROAD the class Д of Вьюн only (a search price plus a price per second while the trail burns), DRIP the class П: a
 * passive paying a share of the reserve by the drop (Торная дорога by the second). The free class 0 is the absence of
 * a class on the grant. Since 0.2.2 the dispatcher charges the classes that are paid by a key press (EVENT, WORK, ROAD);
 * a REACTION is charged by its own trigger and a DRIP by ManaService.drip, from the powers' hooks.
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

	// Whether a key press pays the grant's price at once (the dispatcher); reactions and drops pay when they trigger
	public boolean chargedOnPress() {
		return this == EVENT || this == WORK || this == ROAD;
	}
}
