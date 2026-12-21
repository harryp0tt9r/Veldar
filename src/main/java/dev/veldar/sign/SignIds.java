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
	// Заслон: the timer and the remaining damage points in the shared reserve
	public static final Identifier BULWARK = Veldar.id("bulwark");
	// «Долг Ложа»: a chain, the hearts the maximum is lower by as its number and the time left as its ring
	public static final Identifier LODGE_DEBT = Veldar.id("lodge_debt");
	// «Падучих: N» of the Подхват: a star with N on it, no ring
	public static final Identifier CATCH_FALL = Veldar.id("catch_fall");
	// «Ярость» of the Берсерк: an axe, the 10 s of the rage as its ring
	public static final Identifier BERSERK = Veldar.id("berserk");

	// «Вьюн»: distance to the vein and the remaining time on the road
	public static final Identifier BINDWEED = Veldar.id("bindweed");
	public static final Identifier BINDWEED_WALL = Veldar.id("bindweed_wall");
	public static final Identifier BINDWEED_ARRIVED = Veldar.id("bindweed_arrived");
	public static final Identifier BINDWEED_EMPTY = Veldar.id("bindweed_empty");
	public static final Identifier BINDWEED_UNAVAILABLE = Veldar.id("bindweed_unavailable");
	public static final Identifier BINDWEED_STOPPED = Veldar.id("bindweed_stopped");
	public static final Identifier BINDWEED_REFUSED = Veldar.id("bindweed_refused");
	public static final Identifier BINDWEED_WAIT = Veldar.id("bindweed_wait");
	public static final List<Identifier> BINDWEED_FEEDBACK = List.of(BINDWEED_ARRIVED, BINDWEED_WALL, BINDWEED_EMPTY,
		BINDWEED_UNAVAILABLE, BINDWEED_STOPPED, BINDWEED_REFUSED, BINDWEED_WAIT);

	// «Подколодная»: the remaining time to loose a charged arrow
	public static final Identifier ADDER = Veldar.id("adder");

	public static final Identifier ADDER_WAIT = Veldar.id("adder_wait");
	public static final Identifier ADDER_SEARCH = Veldar.id("adder_search");
	public static final Identifier ADDER_REFUSED = Veldar.id("adder_refused");
	public static final Identifier ADDER_STOPPED = Veldar.id("adder_stopped");
	public static final Identifier ADDER_HIT = Veldar.id("adder_hit");
	public static final List<Identifier> ADDER_FEEDBACK = List.of(ADDER_WAIT, ADDER_REFUSED, ADDER_STOPPED, ADDER_HIT);

	// The shared road's lifetime, plus brief Z press feedback for the two stage-II powers.
	public static final Identifier WAYMARKS = Veldar.id("waymarks");
	public static final Identifier WAYMARKS_RUN = WAYMARKS.withSuffix("_run");
	public static final Identifier WAYMARKS_WAIT = WAYMARKS.withSuffix("_wait");
	public static final Identifier WAYMARKS_REFUSED = WAYMARKS.withSuffix("_refused");
	public static final Identifier LEAP_WAIT = Veldar.id("leap_wait");
	public static final Identifier LEAP_REFUSED = Veldar.id("leap_refused");

	public static final Identifier EARTHWORKS = Veldar.id("earthworks");
	public static final Identifier EARTHWORKS_REFUSED = EARTHWORKS.withSuffix("_refused");
	public static final Identifier EARTHWORKS_WAIT = EARTHWORKS.withSuffix("_wait");

	public static final Identifier RADUNITSA_LIGHTS = Veldar.id("radunitsa_lights");
	public static final Identifier RADUNITSA_SHORTFALL = Veldar.id("radunitsa_shortfall");

	public static final Identifier GUIDE_FOLLOWING = Veldar.id("guide_following");

	public static final List<Identifier> ALL = List.of(TOCSIN, TOCSIN_RESCUE, BULWARK, LODGE_DEBT, CATCH_FALL, BERSERK, BINDWEED,
		BINDWEED_ARRIVED, BINDWEED_WALL, BINDWEED_EMPTY, BINDWEED_UNAVAILABLE, BINDWEED_STOPPED, BINDWEED_REFUSED, BINDWEED_WAIT,
		ADDER, ADDER_WAIT, ADDER_SEARCH, ADDER_REFUSED, ADDER_STOPPED, ADDER_HIT,
		WAYMARKS, WAYMARKS_RUN, WAYMARKS_WAIT, WAYMARKS_REFUSED, LEAP_WAIT, LEAP_REFUSED, EARTHWORKS, EARTHWORKS_REFUSED, EARTHWORKS_WAIT, GUIDE_FOLLOWING,
		RADUNITSA_LIGHTS, RADUNITSA_SHORTFALL);

	private SignIds() {
	}
}
