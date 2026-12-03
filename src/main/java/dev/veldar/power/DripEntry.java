package dev.veldar.power;

import com.mojang.datafixers.util.Either;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

/**
 * One drop price of a class П power (docs/dev/MANA_CORE.md, «JSON» and «Drops»): either a share of the full reserve per
 * trigger (Triggered: «trigger» names the act that pays, «share» is the share), or a price per second for the road
 * bonus above +10% (PerSecond: «per_second_share» and «scale»). The def's field «drip» holds one entry as an object
 * or several as a list (the Подхват has two triggers, a small and a big landing).
 */
public sealed interface DripEntry permits DripEntry.Triggered, DripEntry.PerSecond {
	Codec<DripEntry> CODEC = Codec.either(Triggered.CODEC, PerSecond.CODEC).xmap(
		either -> either.map(triggered -> (DripEntry) triggered, perSecond -> (DripEntry) perSecond),
		entry -> switch (entry) {
			case Triggered triggered -> Either.left(triggered);
			case PerSecond perSecond -> Either.right(perSecond);
		});

	// A drop per act: «trigger» is an id the passive's code calls ManaService.drip with
	record Triggered(String trigger, double share) implements DripEntry {
		public static final Codec<Triggered> CODEC = RecordCodecBuilder.create(i -> i.group(
			Codec.STRING.fieldOf("trigger").forGetter(Triggered::trigger),
			Codec.doubleRange(0.0, 1.0).fieldOf("share").forGetter(Triggered::share)
		).apply(i, Triggered::new));
	}

	/**
	 * Per second: share x R x (bonus - 0.10) / scale of Ether per second at a road bonus above +10% (Торная дорога); the
	 * bonus is a fraction (0.30 is +30%).
	 */
	record PerSecond(double share, double scale) implements DripEntry {
		public static final Codec<PerSecond> CODEC = RecordCodecBuilder.create(i -> i.group(
			Codec.doubleRange(0.0, 1.0).fieldOf("per_second_share").forGetter(PerSecond::share),
			Codec.doubleRange(1.0E-6, 1.0E6).fieldOf("scale").forGetter(PerSecond::scale)
		).apply(i, PerSecond::new));
	}
}
