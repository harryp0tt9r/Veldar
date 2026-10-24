package dev.veldar.data;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

/**
 * «Долг Ложа» of one player (attachment veldar:lodge_debt, saved, not copied on death): the maximum health taken away, in
 * health points, and the ticks of play still to run. The count goes down only while the player is online (LodgeDebt), so a
 * relog neither ends nor extends it. Absent means no debt. Immutable.
 */
public record LodgeDebtState(int cut, int remaining) {
	public static final Codec<LodgeDebtState> CODEC = RecordCodecBuilder.create(i -> i.group(
		Codec.INT.fieldOf("cut").forGetter(LodgeDebtState::cut),
		Codec.INT.fieldOf("remaining").forGetter(LodgeDebtState::remaining)
	).apply(i, LodgeDebtState::new));

	public LodgeDebtState {
		cut = Math.max(0, cut);
		remaining = Math.max(0, remaining);
	}
}
