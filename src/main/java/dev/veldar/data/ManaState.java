package dev.veldar.data;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.util.Mth;

import dev.veldar.mana.ManaRules;

/**
 * The Ether a player holds (attachment veldar:mana, saved and copied on death): hundredths of a unit, so 100 is 1.00 and
 * a drop of 1.96 units needs no float. Never negative and never above the code cap; the reserve (ManaRules) is the real
 * ceiling, applied by ManaService. No attachment at all means a player who never logged in: a full reserve.
 */
public record ManaState(int centi) {
	public static final int MAX_CENTI = ManaRules.CODE_CAP * 100;

	public static final Codec<ManaState> CODEC = RecordCodecBuilder.create(i -> i.group(
		Codec.INT.fieldOf("centi").forGetter(ManaState::centi)
	).apply(i, ManaState::new));

	public ManaState {
		centi = Mth.clamp(centi, 0, MAX_CENTI);
	}
}
