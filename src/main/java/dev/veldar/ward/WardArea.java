package dev.veldar.ward;

import java.util.HashMap;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.Consumer;
import java.util.function.Predicate;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.Vec3;

public final class WardArea {
	static final int RADIUS = 48;
	private static final Map<ServerLevel, Map<Long, Map<BlockPos, Object>>> LOADED = new WeakHashMap<>();

	private WardArea() {}

	static void add(ServerLevel level, BlockPos pos, Object token) {
		LOADED.computeIfAbsent(level, key -> new HashMap<>())
			.computeIfAbsent(ChunkPos.pack(pos), key -> new HashMap<>()).put(pos, token);
	}

	static void remove(ServerLevel level, BlockPos pos, Object token) {
		var chunks = LOADED.get(level);
		if (chunks == null) return;
		long key = ChunkPos.pack(pos);
		var positions = chunks.get(key);
		if (positions == null) return;
		positions.remove(pos, token);
		if (positions.isEmpty()) chunks.remove(key);
		if (chunks.isEmpty()) LOADED.remove(level);
	}

	public static boolean blocksNaturalSpawn(ServerLevel level, Vec3 position) {
		return level.dimension().equals(ServerLevel.OVERWORLD)
			&& anyNear(level, position, ward -> ward.isRunning(WardMenu.SPAWN));
	}

	static boolean operatesAt(ServerLevel level, BlockPos pos) {
		return level.getWorldBorder().isWithinBounds(pos) && level.shouldTickBlocksAt(ChunkPos.pack(pos));
	}

	static void forEachNear(ServerLevel level, Vec3 position, Consumer<WardBlockEntity> action) {
		anyNear(level, position, ward -> {
			action.accept(ward);
			return false;
		});
	}

	private static boolean anyNear(ServerLevel level, Vec3 position, Predicate<WardBlockEntity> match) {
		var chunks = LOADED.get(level);
		if (chunks == null) return false;
		int minX = (int) Math.floor(position.x - RADIUS) >> 4;
		int maxX = (int) Math.floor(position.x + RADIUS) >> 4;
		int minZ = (int) Math.floor(position.z - RADIUS) >> 4;
		int maxZ = (int) Math.floor(position.z + RADIUS) >> 4;
		for (int x = minX; x <= maxX; x++) {
			for (int z = minZ; z <= maxZ; z++) {
				var positions = chunks.get(ChunkPos.pack(x, z));
				if (positions == null) continue;
				var chunk = level.getChunkSource().getChunkNow(x, z);
				if (chunk == null) continue;
				for (BlockPos pos : positions.keySet()) {
					if (Vec3.atBottomCenterOf(pos).distanceToSqr(position) > RADIUS * RADIUS) continue;
					if (chunk.getBlockEntities().get(pos) instanceof WardBlockEntity ward
							&& !ward.isRemoved() && operatesAt(level, pos) && ward.complete() && match.test(ward)) return true;
				}
			}
		}
		return false;
	}
}
