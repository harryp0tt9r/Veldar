package dev.veldar.sign;

import java.util.List;

import net.minecraft.resources.Identifier;

import dev.veldar.Veldar;

/** The signs of the master powers. Each power that hangs something on the player adds its own. */
public final class SignIds {
	// Набат: the edge, a bell with the debt on it and the time left on the edge as its ring
	public static final Identifier TOCSIN = Veldar.id("tocsin");
	// «Выручаю» at the one who crouches beside a player on the edge: a palm, the two seconds as its ring
	public static final Identifier TOCSIN_RESCUE = Veldar.id("tocsin_rescue");
	// «Долг Ложа»: a chain, the hearts the maximum is lower by as its number and the time left as its ring
	public static final Identifier LODGE_DEBT = Veldar.id("lodge_debt");
	// «Падучих: N» of the Подхват: a star with N on it, no ring
	public static final Identifier CATCH_FALL = Veldar.id("catch_fall");
	// «Ярость» of the Берсерк: an axe, the 10 s of the rage as its ring
	public static final Identifier BERSERK = Veldar.id("berserk");

	// «Вьюн»: distance to the vein and the remaining time on the road
	public static final Identifier BINDWEED = Veldar.id("bindweed");

	public static final List<Identifier> ALL = List.of(TOCSIN, TOCSIN_RESCUE, LODGE_DEBT, CATCH_FALL, BERSERK, BINDWEED);

	private SignIds() {
	}
}
