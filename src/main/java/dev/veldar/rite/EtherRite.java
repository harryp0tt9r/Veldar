package dev.veldar.rite;

import java.util.Optional;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.resources.Identifier;

/**
 * One Ether rite of the data (data/&lt;ns&gt;/veldar/ether_rite/&lt;id&gt;.json): its place in the fixed order (1 awakening to 4
 * ascension), the reserve it gives, how long the player holds (server ticks), how far he may move from where he began, and
 * the structure. The id is the file's.
 */
public record EtherRite(Identifier id, int order, int gain, int holdTicks, int breakDistance, RitePattern pattern, Optional<RiteOffering> offering) {
	public EtherRite(Identifier id, int order, int gain, int holdTicks, int breakDistance, RitePattern pattern) {
		this(id, order, gain, holdTicks, breakDistance, pattern, Optional.empty());
	}

	public static Codec<EtherRite> fileCodec(Identifier id) {
		return RecordCodecBuilder.create(i -> i.group(
			Codec.intRange(1, 4).fieldOf("order").forGetter(EtherRite::order),
			Codec.intRange(0, 100).fieldOf("gain").forGetter(EtherRite::gain),
			Codec.intRange(1, 6000).fieldOf("hold_ticks").forGetter(EtherRite::holdTicks),
			Codec.intRange(1, 32).fieldOf("break_distance").forGetter(EtherRite::breakDistance),
			RitePattern.CODEC.fieldOf("pattern").forGetter(EtherRite::pattern),
			RiteOffering.CODEC.optionalFieldOf("offering").forGetter(EtherRite::offering)
		).apply(i, (order, gain, hold, distance, pattern, offering) -> new EtherRite(id, order, gain, hold, distance, pattern, offering)));
	}
}
