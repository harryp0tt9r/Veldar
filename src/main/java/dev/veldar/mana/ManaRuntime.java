package dev.veldar.mana;

import java.util.HashSet;
import java.util.Set;

import net.minecraft.resources.Identifier;

/**
 * What ManaService keeps in server memory for one online player (not saved, gone when the player leaves or the server
 * stops): the last payload sent, the accrual's fraction, how long the bed still warms, and which passives are weak.
 * Mutable, server thread only. Ticks are server tick counts, which start over from 0 when an integrated server is
 * reopened in the same JVM, so a time in the future counts as long past.
 */
final class ManaRuntime {
	static final long NEVER = Long.MIN_VALUE;

	// The last payload sent: its values and flags (without the spent bit) and when
	int sentCenti = -1;
	int sentMax = -1;
	int sentRate = -1;
	int sentZone = -1;
	int sentFlags = -1;
	long sentTick = NEVER;
	// A drop was paid since the last payload and waits for its coalesced message
	boolean pendingDrop;

	// The part of a hundredth the accrual has not added yet, in tenths (the rate is a whole number of tenths per second)
	int carryTenths;
	Object accumulationSession = new Object();

	// The server tick «Ложе греет» runs out at; 0 when it does not warm
	long warmUntil;
	boolean secondWindKnown;
	boolean secondWind;
	int coldZone = -1;

	// Class П passives that went weak and have not woken yet: no entry means full strength
	final Set<Identifier> weak = new HashSet<>();
	// The flags are worked out again before they are next read (login, respawn): the loadout is not touched at that moment
	boolean recompute;

	// Whole ticks since the last payload; a clock that went back counts as long ago
	long sinceSent(long now) {
		return sentTick == NEVER || now < sentTick ? Long.MAX_VALUE : now - sentTick;
	}

	boolean warm(long now) {
		return warmUntil > now && warmUntil - now <= ManaService.WARM_TICKS;
	}
}
