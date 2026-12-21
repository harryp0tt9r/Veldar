package dev.veldar.starfall;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;

import org.jspecify.annotations.Nullable;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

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
	static final int LIFETIME = 20 * 60 * 10;
	private static final long PERMANENT = -1;

	private record Star(GlobalPos point, long expiresAt) {
		private static final Codec<Star> TIMED = RecordCodecBuilder.create(i -> i.group(
			GlobalPos.CODEC.fieldOf("point").forGetter(Star::point),
			Codec.LONG.fieldOf("expires_at").forGetter(Star::expiresAt)
		).apply(i, Star::new));
		private static final Codec<Star> CODEC = Codec.withAlternative(TIMED, GlobalPos.CODEC,
			point -> new Star(point, PERMANENT));
	}

	public static final Codec<StarRoadData> CODEC = Codec.unboundedMap(UUIDUtil.STRING_CODEC,
		Star.CODEC.listOf(0, LIMIT)).xmap(StarRoadData::new, data -> data.stars);
	private static final SavedDataType<StarRoadData> TYPE = new SavedDataType<>(Veldar.id("star_road"),
		() -> new StarRoadData(Map.of()), CODEC, null);
	private final Map<UUID, List<Star>> stars;
	private final Map<PadChunk, Map<BlockPos, Integer>> pads = new HashMap<>();
	private long lastSweep = PERMANENT;

	private record PadChunk(ResourceKey<Level> dimension, long chunk) {
		static PadChunk of(GlobalPos point) {
			return new PadChunk(point.dimension(), ChunkPos.containing(point.pos()).pack());
		}
	}

	private StarRoadData(Map<UUID, List<Star>> stars) {
		this.stars = new HashMap<>(stars);
		this.stars.values().forEach(points -> points.forEach(star -> index(star.point())));
	}

	public static StarRoadData get(MinecraftServer server) {
		StarRoadData data = server.getDataStorage().computeIfAbsent(TYPE);
		long now = server.overworld().getGameTime();
		if (data.lastSweep != now) data.expire(now);
		return data;
	}

	Set<GlobalPos> positions() {
		Set<GlobalPos> points = new HashSet<>();
		for (List<Star> list : stars.values()) {
			for (Star star : list) points.add(star.point());
		}
		return points;
	}

	public List<GlobalPos> stars(UUID owner) {
		return stars.getOrDefault(owner, List.of()).stream().map(Star::point).toList();
	}

	boolean add(UUID owner, GlobalPos point, long now, boolean timed) {
		List<Star> points = new ArrayList<>(stars.getOrDefault(owner, List.of()));
		if (points.stream().anyMatch(star -> star.point().equals(point))) return false;
		if (points.size() == LIMIT) {
			if (!timed) return false;
			unindex(points.removeFirst().point());
		}
		points.add(new Star(point, timed ? now + LIFETIME : PERMANENT));
		stars.put(owner, List.copyOf(points));
		index(point);
		setDirty();
		return true;
	}

	boolean remove(UUID owner, GlobalPos point) {
		List<Star> points = new ArrayList<>(stars.getOrDefault(owner, List.of()));
		if (!points.removeIf(star -> star.point().equals(point))) return false;
		if (points.isEmpty()) stars.remove(owner);
		else stars.put(owner, List.copyOf(points));
		unindex(point);
		setDirty();
		return true;
	}

	void expire(long now) {
		lastSweep = now;
		var owners = stars.entrySet().iterator();
		while (owners.hasNext()) {
			var owner = owners.next();
			List<Star> previous = owner.getValue();
			if (previous.stream().noneMatch(star -> star.expiresAt() != PERMANENT && star.expiresAt() <= now)) continue;
			List<Star> live = new ArrayList<>(previous.size());
			for (Star star : previous) {
				if (star.expiresAt() == PERMANENT || star.expiresAt() > now) live.add(star);
				else unindex(star.point());
			}
			if (live.isEmpty()) owners.remove();
			else owner.setValue(List.copyOf(live));
			setDirty();
		}
	}

	private void unindex(GlobalPos point) {
		PadChunk key = PadChunk.of(point);
		Map<BlockPos, Integer> chunk = pads.get(key);
		chunk.computeIfPresent(point.pos(), (pos, count) -> count == 1 ? null : count - 1);
		if (chunk.isEmpty()) pads.remove(key);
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
