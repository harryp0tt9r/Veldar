package dev.veldar.rite;

import java.util.List;
import java.util.Optional;

import com.mojang.datafixers.util.Either;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.core.registries.Registries;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.block.Block;

/**
 * The structure of a rite, as data: one description that the check (RiteStructure) and the plan in the chat read, so they
 * cannot drift apart. The awakening has corner pillars, while the well and the pit have a square perimeter.
 */
public record RitePattern(TagKey<Block> centre, boolean lit, Optional<Pillars> pillars, Optional<Ring> ring,
		boolean waterSource, boolean openSky, Optional<Integer> belowY, Optional<Integer> maxLight, Optional<Spire> spire) {
	private static final Codec<TagKey<Block>> BLOCK_TAG = TagKey.hashedCodec(Registries.BLOCK);

	public record Pillars(List<Corner> corners, TagKey<Block> pillar, int pillarHeight, TagKey<Block> topper) {
		public Pillars {
			corners = List.copyOf(corners);
		}
	}

	public record Ring(int radius, TagKey<Block> blocks, Optional<TagKey<Block>> cornerTop) {
		public static final Codec<Ring> CODEC = RecordCodecBuilder.create(i -> i.group(
			Codec.intRange(1, 16).fieldOf("radius").forGetter(Ring::radius),
			BLOCK_TAG.fieldOf("blocks").forGetter(Ring::blocks),
			BLOCK_TAG.optionalFieldOf("corner_top").forGetter(Ring::cornerTop)
		).apply(i, Ring::new));
	}

	public RitePattern(TagKey<Block> centre, boolean lit, List<Corner> corners, TagKey<Block> pillar, int pillarHeight, TagKey<Block> topper) {
		this(centre, lit, Optional.of(new Pillars(corners, pillar, pillarHeight, topper)), Optional.empty(),
			false, false, Optional.empty(), Optional.empty(), Optional.empty());
	}

	/** A pillar's place: blocks east (x) and south (z) of the centre. */
	public record Corner(int x, int z) {
		public static final Codec<Corner> CODEC = Codec.list(Codec.INT, 2, 2).xmap(list -> new Corner(list.get(0), list.get(1)), corner -> List.of(corner.x, corner.z));
	}

	// Keep the original, flat pillar fields for existing data packs.
	private static final Codec<RitePattern> PILLAR_CODEC = RecordCodecBuilder.create(i -> i.group(
		BLOCK_TAG.fieldOf("centre").forGetter(RitePattern::centre),
		Codec.BOOL.optionalFieldOf("lit", false).forGetter(RitePattern::lit),
		Corner.CODEC.listOf(1, 16).fieldOf("corners").forGetter(RitePattern::corners),
		BLOCK_TAG.fieldOf("pillar").forGetter(RitePattern::pillar),
		Codec.intRange(1, 8).fieldOf("pillar_height").forGetter(RitePattern::pillarHeight),
		BLOCK_TAG.fieldOf("topper").forGetter(RitePattern::topper)
	).apply(i, RitePattern::new));

	private static final Codec<RitePattern> RING_CODEC = RecordCodecBuilder.create(i -> i.group(
		BLOCK_TAG.fieldOf("centre").forGetter(RitePattern::centre),
		Ring.CODEC.fieldOf("ring").forGetter(p -> p.ring.orElseThrow()),
		Codec.BOOL.optionalFieldOf("water_source", false).forGetter(RitePattern::waterSource),
		Codec.BOOL.optionalFieldOf("open_sky", false).forGetter(RitePattern::openSky),
		Codec.INT.optionalFieldOf("below_y").forGetter(RitePattern::belowY),
		Codec.intRange(0, 15).optionalFieldOf("max_light").forGetter(RitePattern::maxLight)
	).apply(i, (centre, ring, water, sky, below, light) ->
		new RitePattern(centre, false, Optional.empty(), Optional.of(ring), water, sky, below, light, Optional.empty())));

	public record Spire(TagKey<Block> blocks, int height, int aboveY) {
		private static final Codec<Spire> CODEC = RecordCodecBuilder.create(i -> i.group(
			BLOCK_TAG.fieldOf("blocks").forGetter(Spire::blocks),
			Codec.intRange(1, 8).fieldOf("height").forGetter(Spire::height),
			Codec.INT.fieldOf("above_y").forGetter(Spire::aboveY)
		).apply(i, Spire::new));
	}

	private static final Codec<RitePattern> SPIRE_CODEC = RecordCodecBuilder.create(i -> i.group(
		BLOCK_TAG.fieldOf("centre").forGetter(RitePattern::centre),
		Spire.CODEC.fieldOf("spire").forGetter(p -> p.spire.orElseThrow())
	).apply(i, (centre, spire) ->
		new RitePattern(centre, false, Optional.empty(), Optional.empty(), false, true,
			Optional.empty(), Optional.empty(), Optional.of(spire))));

	private static final Codec<RitePattern> LEGACY_CODEC = Codec.either(PILLAR_CODEC, RING_CODEC)
		.xmap(shape -> shape.map(pillars -> pillars, ring -> ring), pattern -> pattern.pillars.isPresent()
			? Either.left(pattern) : Either.right(pattern));

	public static final Codec<RitePattern> CODEC = Codec.either(LEGACY_CODEC, SPIRE_CODEC)
		.xmap(shape -> shape.map(legacy -> legacy, spire -> spire), pattern -> pattern.spire.isPresent()
			? Either.right(pattern) : Either.left(pattern));

	public List<Corner> corners() {
		return pillars.orElseThrow().corners();
	}

	public TagKey<Block> pillar() {
		return pillars.orElseThrow().pillar();
	}

	public int pillarHeight() {
		return pillars.orElseThrow().pillarHeight();
	}

	public TagKey<Block> topper() {
		return pillars.orElseThrow().topper();
	}

	public int reach() {
		if (spire.isPresent()) return 1;
		if (ring.isPresent()) return ring.get().radius();
		int reach = 0;
		for (Corner corner : corners()) reach = Math.max(reach, Math.max(Math.abs(corner.x), Math.abs(corner.z)));
		return reach;
	}

	public int field() {
		return 2 * reach() + 1;
	}
}
