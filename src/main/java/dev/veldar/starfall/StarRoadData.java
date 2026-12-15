package dev.veldar.starfall;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;

import org.jspecify.annotations.Nullable;
import com.mojang.serialization.Codec;

import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import net.minecraft.world.phys.Vec3;

import dev.veldar.Veldar;

public final class StarRoadData extends SavedData {
	public static final int LIMIT = 3;
	public static final Codec<StarRoadData> CODEC = Codec.unboundedMap(UUIDUtil.STRING_CODEC,
		GlobalPos.CODEC.listOf(0, LIMIT)).xmap(StarRoadData::new, data -> data.stars);
	private static final SavedDataType<StarRoadData> TYPE = new SavedDataType<>(Veldar.id("star_road"),
		() -> new StarRoadData(Map.of()), CODEC, null);
	private final Map<UUID, List<GlobalPos>> stars;
	private final Map<PadChunk, Map<BlockPos, Integer>> pads = new HashMap<>();

	private record PadChunk(ResourceKey<Level> dimension, long chunk) {
		static PadChunk of(GlobalPos point) {
			return new PadChunk(point.dimension(), ChunkPos.containing(point.pos()).pack());
		}
	}

	private StarRoadData(Map<UUID, List<GlobalPos>> stars) {
		this.stars = new HashMap<>(stars);
		this.stars.values().forEach(points -> points.forEach(this::index));
	}

	public static StarRoadData get(MinecraftServer server) {
		return server.getDataStorage().computeIfAbsent(TYPE);
	}

	public List<GlobalPos> stars(UUID owner) {
		return stars.getOrDefault(owner, List.of());
	}

	boolean add(UUID owner, GlobalPos point) {
		List<GlobalPos> points = new ArrayList<>(stars(owner));
		if (points.size() >= LIMIT || points.contains(point)) return false;
		points.add(point);
		stars.put(owner, List.copyOf(points));
		index(point);
		setDirty();
		return true;
	}

	boolean remove(UUID owner, GlobalPos point) {
		List<GlobalPos> points = new ArrayList<>(stars(owner));
		if (!points.remove(point)) return false;
		if (points.isEmpty()) stars.remove(owner);
		else stars.put(owner, List.copyOf(points));
		PadChunk key = PadChunk.of(point);
		Map<BlockPos, Integer> chunk = pads.get(key);
		chunk.computeIfPresent(point.pos(), (pos, count) -> count == 1 ? null : count - 1);
		if (chunk.isEmpty()) pads.remove(key);
		setDirty();
		return true;
	}

	private void index(GlobalPos point) {
		pads.computeIfAbsent(PadChunk.of(point), key -> new HashMap<>()).merge(point.pos(), 1, Integer::sum);
	}

	@Nullable Vec3 nearestPad(ServerLevel level, Vec3 feet, double radius, double minDy, double maxDy, Predicate<GlobalPos> usable) {
		if (pads.isEmpty()) return null;
		Vec3 closest = null;
		double best = radius * radius;
		for (int x = Mth.floor(feet.x - radius) >> 4; x <= Mth.floor(feet.x + radius) >> 4; x++) {
			for (int z = Mth.floor(feet.z - radius) >> 4; z <= Mth.floor(feet.z + radius) >> 4; z++) {
				Map<BlockPos, Integer> chunk = pads.get(new PadChunk(level.dimension(), ChunkPos.pack(x, z)));
				if (chunk == null) continue;
				for (BlockPos pos : chunk.keySet()) {
					Vec3 at = Vec3.atBottomCenterOf(pos.above());
					double dy = at.y - feet.y;
					double distance = at.subtract(feet).horizontalDistanceSqr();
					if (dy < minDy || dy > maxDy || distance > best || !usable.test(GlobalPos.of(level.dimension(), pos))) continue;
					closest = at;
					best = distance;
				}
			}
		}
		return closest;
	}
}
