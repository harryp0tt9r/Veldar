package dev.veldar.grave;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;

import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;

import dev.veldar.Veldar;
import dev.veldar.item.VeldarBlocks;

/** The blocks and their originals share the same chunk save. A record specifies exactly what it owns. */
record ObeliskGround(List<Cell> ground, List<BlockPos> flowers, Map<BlockPos, Long> flowerSources) {
	record Cell(long grave, BlockPos pos, BlockState original, boolean stone, long crucibleUntil) {
		static final Codec<Cell> CODEC = RecordCodecBuilder.create(i -> i.group(
			Codec.LONG.fieldOf("grave").forGetter(Cell::grave),
			BlockPos.CODEC.fieldOf("pos").forGetter(Cell::pos),
			BlockState.CODEC.fieldOf("original").forGetter(Cell::original),
			Codec.BOOL.fieldOf("stone").forGetter(Cell::stone),
			Codec.LONG.optionalFieldOf("crucible_until", 0L).forGetter(Cell::crucibleUntil)
		).apply(i, Cell::new));

		boolean fromCrucible() {
			return crucibleUntil > 0;
		}

		boolean matches(BlockState current) {
			return current.is(stone ? VeldarBlocks.BLACKENED_STONE : VeldarBlocks.BLACKENED_EARTH);
		}
	}

	private record FlowerSource(BlockPos pos, long grave) {
		static final Codec<FlowerSource> CODEC = RecordCodecBuilder.create(i -> i.group(
			BlockPos.CODEC.fieldOf("pos").forGetter(FlowerSource::pos),
			Codec.LONG.fieldOf("grave").forGetter(FlowerSource::grave)
		).apply(i, FlowerSource::new));
	}

	private static final Codec<Map<BlockPos, Long>> FLOWER_SOURCES = FlowerSource.CODEC.listOf().xmap(sources -> {
		Map<BlockPos, Long> entries = new HashMap<>();
		for (FlowerSource source : sources) entries.put(source.pos(), source.grave());
		return Map.copyOf(entries);
	}, sources -> sources.entrySet().stream().map(entry -> new FlowerSource(entry.getKey(), entry.getValue())).toList());

	private static final Codec<ObeliskGround> CODEC = RecordCodecBuilder.create(i -> i.group(
		Cell.CODEC.listOf().optionalFieldOf("ground", List.of()).forGetter(ObeliskGround::ground),
		BlockPos.CODEC.listOf().optionalFieldOf("flowers", List.of()).forGetter(ObeliskGround::flowers),
		FLOWER_SOURCES.optionalFieldOf("flower_sources", Map.of()).forGetter(ObeliskGround::flowerSources)
	).apply(i, ObeliskGround::new));

	static final ObeliskGround EMPTY = new ObeliskGround(List.of(), List.of(), Map.of());
	static final AttachmentType<ObeliskGround> CHUNK = AttachmentRegistry.create(Veldar.id("blackened"), builder -> builder.persistent(CODEC));

	ObeliskGround withCell(Cell cell) {
		List<Cell> copy = new ArrayList<>(ground);
		copy.removeIf(current -> current.pos().equals(cell.pos()));
		copy.add(cell);
		return new ObeliskGround(List.copyOf(copy), flowers, flowerSources);
	}

	ObeliskGround withoutCell(BlockPos pos) {
		return new ObeliskGround(ground.stream().filter(cell -> !cell.pos().equals(pos)).toList(), flowers, flowerSources);
	}

	ObeliskGround withFlower(BlockPos pos, boolean present) {
		List<BlockPos> copy = new ArrayList<>(flowers);
		copy.remove(pos);
		if (present) {
			copy.add(pos.immutable());
			return new ObeliskGround(ground, List.copyOf(copy), flowerSources);
		}
		Map<BlockPos, Long> remaining = new HashMap<>(flowerSources);
		remaining.remove(pos);
		return new ObeliskGround(ground, List.copyOf(copy), Map.copyOf(remaining));
	}

	ObeliskGround workingFlower(BlockPos pos, long grave) {
		Map<BlockPos, Long> next = new HashMap<>(flowerSources);
		next.put(pos.immutable(), grave);
		return new ObeliskGround(ground, flowers, Map.copyOf(next));
	}
}
