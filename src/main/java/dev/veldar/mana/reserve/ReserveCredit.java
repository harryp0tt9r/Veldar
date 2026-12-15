package dev.veldar.mana.reserve;

import java.util.UUID;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.resources.Identifier;

/** The persistent receipt of a source award, for example a crucible stage and its genuine instance UUID. */
public record ReserveCredit(Identifier source, UUID instance) implements Comparable<ReserveCredit> {
	public static final Codec<ReserveCredit> CODEC = RecordCodecBuilder.create(i -> i.group(
		Identifier.CODEC.fieldOf("source").forGetter(ReserveCredit::source),
		Codec.STRING.xmap(UUID::fromString, UUID::toString).fieldOf("instance").forGetter(ReserveCredit::instance)
	).apply(i, ReserveCredit::new));

	@Override
	public int compareTo(ReserveCredit other) {
		int sourceOrder = source.compareTo(other.source);
		return sourceOrder != 0 ? sourceOrder : instance.compareTo(other.instance);
	}
}
