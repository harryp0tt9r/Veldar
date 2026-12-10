package dev.veldar.data;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.util.ExtraCodecs;

/** Successful consumable credits, in hundredths and in order of their persisted world ticks. */
public record Oskomina(List<Entry> entries) {
	public static final int LIMIT_CENTI = 2400;
	public static final int WINDOW_TICKS = 6000;
	public static final Oskomina EMPTY = new Oskomina(List.of());
	public static final Codec<Oskomina> CODEC = Entry.CODEC.listOf(0, LIMIT_CENTI).xmap(Oskomina::new, Oskomina::entries);

	public record Entry(long tick, int centi) {
		private static final Codec<Entry> CODEC = RecordCodecBuilder.create(instance -> instance.group(
			ExtraCodecs.NON_NEGATIVE_LONG.fieldOf("tick").forGetter(Entry::tick),
			Codec.intRange(1, LIMIT_CENTI).fieldOf("centi").forGetter(Entry::centi)
		).apply(instance, Entry::new));

		private long expires() {
			return Math.min(tick, Long.MAX_VALUE - WINDOW_TICKS) + WINDOW_TICKS;
		}
	}

	public Oskomina {
		entries = entries.stream().sorted(Comparator.comparingLong(Entry::tick)).toList();
	}

	/** How long until this whole credit fits, in ticks. Each credit expires independently. */
	public long waitTicks(long now, int centi) {
		int excess = centi - LIMIT_CENTI;
		for (Entry entry : entries) {
			if (entry.expires() > now) excess += entry.centi();
		}
		if (excess <= 0) return 0;
		for (Entry entry : entries) {
			if (entry.expires() > now && (excess -= entry.centi()) <= 0) return entry.expires() - now;
		}
		throw new IllegalArgumentException("Credit exceeds the consumable limit: " + centi);
	}

	public Oskomina withCredit(long now, int centi) {
		List<Entry> active = new ArrayList<>();
		for (Entry entry : entries) {
			if (entry.expires() > now) active.add(entry);
		}
		active.add(new Entry(now, centi));
		return new Oskomina(active);
	}

	public static String countdown(long ticks) {
		long seconds = Math.ceilDiv(ticks, 20);
		return String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60);
	}
}
