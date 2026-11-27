package dev.veldar.data;

import java.util.List;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import dev.veldar.mana.reserve.CampId;
import dev.veldar.mana.reserve.ReserveCredit;

/**
 * What a player has grown his reserve with, for good (attachment veldar:mana_growth, saved and copied on death).
 * Every source added after the four Ether rites has an optional field with a default, so old player data needs no
 * conversion. Immutable; every real change is a sorted copy, while a repeated award returns the same instance.
 */
public record ManaGrowth(boolean awakening, boolean saturation, boolean abyss, boolean ascension, List<CampId> camps,
	boolean anchor, List<ReserveCredit> credits) {
	public static final int RITES = 4;
	public static final int MAX_CAMPS = 4;
	public static final ManaGrowth EMPTY = new ManaGrowth(false, false, false, false);

	public static final Codec<ManaGrowth> CODEC = RecordCodecBuilder.create(i -> i.group(
		Codec.BOOL.optionalFieldOf("awakening", false).forGetter(ManaGrowth::awakening),
		Codec.BOOL.optionalFieldOf("saturation", false).forGetter(ManaGrowth::saturation),
		Codec.BOOL.optionalFieldOf("abyss", false).forGetter(ManaGrowth::abyss),
		Codec.BOOL.optionalFieldOf("ascension", false).forGetter(ManaGrowth::ascension),
		CampId.CODEC.listOf().optionalFieldOf("camps", List.of()).forGetter(ManaGrowth::camps),
		Codec.BOOL.optionalFieldOf("anchor", false).forGetter(ManaGrowth::anchor),
		ReserveCredit.CODEC.listOf().optionalFieldOf("credits", List.of()).forGetter(ManaGrowth::credits)
	).apply(i, ManaGrowth::new));

	public ManaGrowth {
		camps = camps.stream().distinct().sorted().limit(MAX_CAMPS).toList();
		credits = credits.stream().distinct().sorted().toList();
	}

	public ManaGrowth(boolean awakening, boolean saturation, boolean abyss, boolean ascension) {
		this(awakening, saturation, abyss, ascension, List.of(), false, List.of());
	}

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

	/** Whether the rite and every rite before it count. */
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
		return new ManaGrowth(awakening || order == 1, saturation || order == 2, abyss || order == 3, ascension || order == 4,
			camps, anchor, credits);
	}

	// The flag of the rite set or cleared by hand (the admin command), whatever the order
	public ManaGrowth flag(int order, boolean value) {
		if (order < 1 || order > RITES) return this;
		return new ManaGrowth(order == 1 ? value : awakening, order == 2 ? value : saturation, order == 3 ? value : abyss,
			order == 4 ? value : ascension, camps, anchor, credits);
	}

	public ManaGrowth withCamp(CampId camp) {
		if (camps.contains(camp) || camps.size() >= MAX_CAMPS) return this;
		List<CampId> next = new java.util.ArrayList<>(camps);
		next.add(camp);
		return new ManaGrowth(awakening, saturation, abyss, ascension, next, anchor, credits);
	}

	public ManaGrowth withAnchor() {
		if (anchor) return this;
		return new ManaGrowth(awakening, saturation, abyss, ascension, camps, true, credits);
	}

	public ManaGrowth withCredit(ReserveCredit credit) {
		if (credits.contains(credit)) return this;
		List<ReserveCredit> next = new java.util.ArrayList<>(credits);
		next.add(credit);
		return new ManaGrowth(awakening, saturation, abyss, ascension, camps, anchor, next);
	}

	// How many rites count
	public int done() {
		int done = 0;
		while (done < RITES && counts(done + 1)) done++;
		return done;
	}
}
