package dev.veldar.data;

import java.util.Optional;
import java.util.UUID;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.core.UUIDUtil;

/**
 * The Набат edge of one player (attachment veldar:edge, saved, not copied on death): a player with this attachment is «на
 * краю». Absent means normal. The debt is health the Ложе will collect, capped by the power's debt_cap; pvp says the lethal
 * hit came from a player (the short edge). The times are ticks of the server's tick counter (Tocsin.now): when the term
 * runs out, when the next bell and the next action bar line are due, and who has been crouching beside the player since
 * when (the rescue). Those ticks mean nothing after a restart or a leave; what does is remaining, the ticks of the term
 * left, written at every pass of Tocsin and at a leave: a login resumes the edge with a new deadline made from it. The
 * term counts only the time the player is in the game. -1 (NO_REMAINING) is a file of before that, cleaned up at login.
 * Immutable; every change is a copy.
 */
public record EdgeState(float debt, boolean pvp, long deadline, long nextBell, long nextLine, Optional<UUID> rescuer, long rescueSince, int remaining) {
	/** The value of a file written before the term was kept across leaves: such an edge is cleaned up at login (Tocsin). */
	public static final int NO_REMAINING = -1;

	public static final Codec<EdgeState> CODEC = RecordCodecBuilder.create(i -> i.group(
		Codec.FLOAT.fieldOf("debt").forGetter(EdgeState::debt),
		Codec.BOOL.optionalFieldOf("pvp", false).forGetter(EdgeState::pvp),
		Codec.LONG.fieldOf("deadline").forGetter(EdgeState::deadline),
		Codec.LONG.optionalFieldOf("next_bell", 0L).forGetter(EdgeState::nextBell),
		Codec.LONG.optionalFieldOf("next_line", 0L).forGetter(EdgeState::nextLine),
		UUIDUtil.CODEC.optionalFieldOf("rescuer").forGetter(EdgeState::rescuer),
		Codec.LONG.optionalFieldOf("rescue_since", 0L).forGetter(EdgeState::rescueSince),
		Codec.INT.optionalFieldOf("remaining", NO_REMAINING).forGetter(EdgeState::remaining)
	).apply(i, EdgeState::new));

	public EdgeState {
		debt = Math.max(0.0F, debt);
	}

	public EdgeState withDebt(float debt) {
		return new EdgeState(debt, pvp, deadline, nextBell, nextLine, rescuer, rescueSince, remaining);
	}

	public EdgeState withDeadline(long deadline) {
		return new EdgeState(debt, pvp, deadline, nextBell, nextLine, rescuer, rescueSince, remaining);
	}

	public EdgeState withSchedule(long nextBell, long nextLine) {
		return new EdgeState(debt, pvp, deadline, nextBell, nextLine, rescuer, rescueSince, remaining);
	}

	public EdgeState withRemaining(int remaining) {
		return new EdgeState(debt, pvp, deadline, nextBell, nextLine, rescuer, rescueSince, remaining);
	}

	public EdgeState withRescuer(Optional<UUID> rescuer, long since) {
		return new EdgeState(debt, pvp, deadline, nextBell, nextLine, rescuer, since, remaining);
	}
}
