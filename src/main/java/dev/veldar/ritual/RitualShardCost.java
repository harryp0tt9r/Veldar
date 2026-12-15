package dev.veldar.ritual;

import java.util.Set;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.resources.Identifier;

public record RitualShardCost(Identifier item, int count) {
	static final Set<String> FIELDS = Set.of("item", "count");
	static final Codec<RitualShardCost> CODEC = RecordCodecBuilder.create(i -> i.group(
		Identifier.CODEC.fieldOf("item").forGetter(RitualShardCost::item),
		Codec.intRange(1, 64).fieldOf("count").forGetter(RitualShardCost::count)
	).apply(i, RitualShardCost::new));
}
