package dev.veldar.rite;

import java.util.List;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.core.registries.Registries;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.block.Block;

/**
 * The structure of a rite, as data: one description that the check (RiteStructure) and the plan in the chat read, so they
 * cannot drift apart. A «кострище» today: the centre block (a lit one when lit is set), and at each corner offset (x, z from
 * the centre, at the centre's height) a pillar of pillarHeight blocks of the pillar tag with one block of the topper tag on
 * top of it. Later rites (the well, the pit, the spire) bring their own shapes next to this one.
 */
public record RitePattern(TagKey<Block> centre, boolean lit, List<Corner> corners, TagKey<Block> pillar, int pillarHeight, TagKey<Block> topper) {
	/** A pillar's place: blocks east (x) and south (z) of the centre. */
	public record Corner(int x, int z) {
		public static final Codec<Corner> CODEC = Codec.list(Codec.INT, 2, 2).xmap(list -> new Corner(list.get(0), list.get(1)), corner -> List.of(corner.x, corner.z));
	}

	public static final Codec<RitePattern> CODEC = RecordCodecBuilder.create(i -> i.group(
		TagKey.hashedCodec(Registries.BLOCK).fieldOf("centre").forGetter(RitePattern::centre),
		Codec.BOOL.optionalFieldOf("lit", false).forGetter(RitePattern::lit),
		Corner.CODEC.listOf(1, 16).fieldOf("corners").forGetter(RitePattern::corners),
		TagKey.hashedCodec(Registries.BLOCK).fieldOf("pillar").forGetter(RitePattern::pillar),
		Codec.intRange(1, 8).fieldOf("pillar_height").forGetter(RitePattern::pillarHeight),
		TagKey.hashedCodec(Registries.BLOCK).fieldOf("topper").forGetter(RitePattern::topper)
	).apply(i, RitePattern::new));

	public RitePattern {
		corners = List.copyOf(corners);
	}

	// How far the farthest corner lies from the centre along an axis: 2 for corners at +-2
	public int reach() {
		int reach = 0;
		for (Corner corner : corners) reach = Math.max(reach, Math.max(Math.abs(corner.x), Math.abs(corner.z)));
		return reach;
	}

	// The side of the square field the corners span: 5 for corners at +-2
	public int field() {
		return 2 * reach() + 1;
	}
}
