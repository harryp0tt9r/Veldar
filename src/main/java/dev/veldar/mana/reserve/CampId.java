package dev.veldar.mana.reserve;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;

/** A stable identity of one structure start, not of a structure type or a player's position. */
public record CampId(ResourceKey<Level> dimension, ChunkPos start) implements Comparable<CampId> {
	public static final Codec<CampId> CODEC = RecordCodecBuilder.create(i -> i.group(
		Level.RESOURCE_KEY_CODEC.fieldOf("dimension").forGetter(CampId::dimension),
		ChunkPos.CODEC.fieldOf("start").forGetter(CampId::start)
	).apply(i, CampId::new));

	@Override
	public int compareTo(CampId other) {
		int dimensionOrder = dimension.identifier().compareTo(other.dimension.identifier());
		return dimensionOrder != 0 ? dimensionOrder : Long.compare(start.pack(), other.start.pack());
	}
}
