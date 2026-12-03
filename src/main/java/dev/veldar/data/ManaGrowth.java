package dev.veldar.data;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

/**
 * What a player has grown his reserve with, for good (attachment veldar:mana_growth, saved and copied on death:
 * docs/MANA_CORE.md, «Обряды Эфира»): the four Ether rites in their fixed order, awakening, saturation, abyss, ascension,
 * each done once, each needing the one before it. Later sources (camps, the anchor, Частицы эфира, Поминки) join as new
 * optional fields: every field is read with optionalFieldOf and a default, so data saved by this version loads in the
 * next and a missing field means «none yet». Immutable; every change is a copy.
 */
public record ManaGrowth(boolean awakening, boolean saturation, boolean abyss, boolean ascension) {
	public static final int RITES = 4;
	public static final ManaGrowth EMPTY = new ManaGrowth(false, false, false, false);

	public static final Codec<ManaGrowth> CODEC = RecordCodecBuilder.create(i -> i.group(
		Codec.BOOL.optionalFieldOf("awakening", false).forGetter(ManaGrowth::awakening),
		Codec.BOOL.optionalFieldOf("saturation", false).forGetter(ManaGrowth::saturation),
		Codec.BOOL.optionalFieldOf("abyss", false).forGetter(ManaGrowth::abyss),
		Codec.BOOL.optionalFieldOf("ascension", false).forGetter(ManaGrowth::ascension)
	).apply(i, ManaGrowth::new));

	// The flag of the rite with this order, 1 to 4; false for any other number
	public boolean has(int order) {
		return switch (order) {
			case 1 -> awakening;
			case 2 -> saturation;
			case 3 -> abyss;
			case 4 -> ascension;
			default -> false;
		};
	}

	/**
	 * Whether the rite counts: its flag is set and so is the flag of every rite before it. A flag left by hand on a rite whose
	 * predecessor was never done gives nothing.
	 */
	public boolean counts(int order) {
		for (int rite = 1; rite <= order; rite++) {
			if (!has(rite)) return false;
		}
		return order >= 1 && order <= RITES;
	}

	// The rite may be done now: not done yet, and the one before it is
	public boolean canDo(int order) {
		return order >= 1 && order <= RITES && !has(order) && (order == 1 || counts(order - 1));
	}

	// The same with the rite done; unchanged when it may not be done now
	public ManaGrowth with(int order) {
		if (!canDo(order)) return this;
		return new ManaGrowth(awakening || order == 1, saturation || order == 2, abyss || order == 3, ascension || order == 4);
	}

	// The flag of the rite set or cleared by hand (the admin command), whatever the order; unchanged for a number outside 1 to 4
	public ManaGrowth flag(int order, boolean value) {
		if (order < 1 || order > RITES) return this;
		return new ManaGrowth(order == 1 ? value : awakening, order == 2 ? value : saturation, order == 3 ? value : abyss,
			order == 4 ? value : ascension);
	}

	// How many rites count
	public int done() {
		int done = 0;
		while (done < RITES && counts(done + 1)) done++;
		return done;
	}
}
