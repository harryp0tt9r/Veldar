package dev.veldar.sensitive;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.PoolElementStructurePiece;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.levelgen.structure.pools.SinglePoolElement;
import net.minecraft.world.level.levelgen.structure.structures.SwampHutPiece;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.phys.Vec3;

final class LostHomes {
	static final int RANGE = 24;
	private static final int HEIGHT = 8;
	private static final int PATH_ATTEMPTS = 24;

	private record Approach(BlockPos threshold, Direction outside, boolean door) {
		BlockPos feet() {
			return threshold.relative(outside);
		}

		boolean valid(ServerLevel level, SensitiveMob mob) {
			if (!loaded(level, threshold) || !walkable(level, mob, feet())) return false;
			if (door) return isDoor(level, threshold);
			return walkable(level, mob, threshold);
		}
	}

	record Entrance(Path path, Approach approach) {
		BlockPos threshold() {
			return approach.threshold();
		}

		BlockPos feet() {
			return approach.feet();
		}

		boolean valid(ServerLevel level, SensitiveMob mob) {
			return approach.valid(level, mob);
		}
	}

	private LostHomes() {}

	static @Nullable Entrance find(ServerLevel level, SensitiveMob mob) {
		BlockPos center = mob.blockPosition();
		Set<Approach> approaches = new HashSet<>();
		for (var start : nearbyStarts(level, center)) {
			for (var piece : start.getPieces()) {
				var bounds = piece.getBoundingBox();
				if (!bounds.intersects(center.getX() - RANGE, center.getZ() - RANGE,
						center.getX() + RANGE, center.getZ() + RANGE)) continue;
				doors(level, center, bounds, approaches);
				if (piece instanceof SwampHutPiece hut) {
					addHut(hut, approaches);
				} else if (piece instanceof PoolElementStructurePiece pool
						&& pool.getElement() instanceof SinglePoolElement element && isCampTent(element)) {
					tentOpenings(level, mob, bounds, approaches);
				}
			}
		}
		List<Approach> ordered = new ArrayList<>(approaches);
		ordered.sort(Comparator.<Approach>comparingDouble(a -> center.distSqr(a.feet()))
			.thenComparing(Approach::threshold).thenComparing(Approach::outside));
		int attempts = 0;
		for (var approach : ordered) {
			if (center.distSqr(approach.feet()) > RANGE * RANGE || !approach.valid(level, mob)) continue;
			if (attempts++ >= PATH_ATTEMPTS) break;
			var path = mob.getNavigation().createPath(approach.feet(), 0);
			if (path != null && path.canReach() && loadedPath(level, path)) return new Entrance(path, approach);
		}
		return null;
	}

	private static Set<StructureStart> nearbyStarts(ServerLevel level, BlockPos center) {
		var registry = level.registryAccess().lookupOrThrow(Registries.STRUCTURE);
		Set<StructureStart> starts = new HashSet<>();
		for (int x = (center.getX() - RANGE) >> 4; x <= (center.getX() + RANGE) >> 4; x++) {
			for (int z = (center.getZ() - RANGE) >> 4; z <= (center.getZ() + RANGE) >> 4; z++) {
				var chunk = level.getChunkSource().getChunkNow(x, z);
				if (chunk == null) continue;
				for (var entry : chunk.getAllReferences().entrySet()) {
					var structure = entry.getKey();
					if (!registry.wrapAsHolder(structure).is(SensitiveHabitat.ABANDONED_HOMES)) continue;
					for (long packed : entry.getValue()) {
						var source = level.getChunkSource().getChunkNow(ChunkPos.getX(packed), ChunkPos.getZ(packed));
						if (source == null) continue;
						var start = source.getStartForStructure(structure);
						if (start != null && start.isValid()) starts.add(start);
					}
				}
			}
		}
		return starts;
	}

	private static void doors(ServerLevel level, BlockPos center, BoundingBox box, Set<Approach> result) {
		int minX = Math.max(box.minX() - 1, center.getX() - RANGE);
		int minY = Math.max(box.minY(), center.getY() - HEIGHT);
		int minZ = Math.max(box.minZ() - 1, center.getZ() - RANGE);
		int maxX = Math.min(box.maxX() + 1, center.getX() + RANGE);
		int maxY = Math.min(box.maxY(), center.getY() + HEIGHT);
		int maxZ = Math.min(box.maxZ() + 1, center.getZ() + RANGE);
		if (minX > maxX || minY > maxY || minZ > maxZ) return;
		for (BlockPos pos : BlockPos.betweenClosed(minX, minY, minZ, maxX, maxY, maxZ)) {
			if (!loaded(level, pos) || !isDoor(level, pos)) continue;
			Direction normal = level.getBlockState(pos).getValue(DoorBlock.FACING);
			result.add(new Approach(pos.immutable(), normal, true));
			result.add(new Approach(pos.immutable(), normal.getOpposite(), true));
		}
	}

	private static void addHut(SwampHutPiece hut, Set<Approach> result) {
		// The vanilla porch has no door. Local x=4, z=1 is the porch tile outside the opening at x=4, z=2.
		Direction front = hut.getOrientation();
		if (front == null) return;
		var bounds = hut.getBoundingBox();
		BlockPos porch = switch (front) {
			case NORTH -> new BlockPos(bounds.minX() + 4, bounds.minY() + 2, bounds.maxZ() - 1);
			case SOUTH -> new BlockPos(bounds.minX() + 4, bounds.minY() + 2, bounds.minZ() + 1);
			case WEST -> new BlockPos(bounds.maxX() - 1, bounds.minY() + 2, bounds.minZ() + 4);
			case EAST -> new BlockPos(bounds.minX() + 1, bounds.minY() + 2, bounds.minZ() + 4);
			default -> throw new IllegalStateException("Unexpected hut orientation " + front);
		};
		result.add(new Approach(porch.relative(front), front.getOpposite(), false));
	}

	private static boolean isCampTent(SinglePoolElement element) {
		try {
			var template = element.getTemplateLocation();
			return template.getNamespace().equals("minecraft") && template.getPath().startsWith("abandoned_camp/tent/");
		} catch (ClassCastException inlineTemplate) {
			// The getter casts to Identifier, but a runtime pool element can hold an inline template.
			return false;
		}
	}

	private static void tentOpenings(ServerLevel level, SensitiveMob mob, BoundingBox box, Set<Approach> result) {
		for (Direction outward : Direction.Plane.HORIZONTAL) {
			for (BlockPos pos : BlockPos.betweenClosed(box.minX(), box.minY(), box.minZ(),
					box.maxX(), Math.min(box.maxY(), box.minY() + 3), box.maxZ())) {
				BlockPos outside = pos.relative(outward);
				if (box.isInside(outside) || !walkable(level, mob, pos) || !walkable(level, mob, outside)) continue;
				BlockPos inside = pos.relative(outward.getOpposite());
				// Require an opening into a sheltered interior, rather than arbitrary air at a piece edge.
				if (walkable(level, mob, inside) && (!level.getBlockState(inside.above(2)).isAir()
						|| !level.getBlockState(inside.above(3)).isAir())) {
					result.add(new Approach(pos.immutable(), outward, false));
				}
			}
		}
	}

	private static boolean isDoor(ServerLevel level, BlockPos pos) {
		var state = level.getBlockState(pos);
		return state.is(BlockTags.WOODEN_DOORS) && state.getBlock() instanceof DoorBlock
			&& state.getValue(DoorBlock.HALF) == DoubleBlockHalf.LOWER;
	}

	private static boolean walkable(ServerLevel level, SensitiveMob mob, BlockPos feet) {
		BlockPos support = feet.below();
		if (!loaded(level, feet) || !level.isInWorldBounds(support) || !level.getWorldBorder().isWithinBounds(feet)) {
			return false;
		}
		var state = level.getBlockState(support);
		// Generated abandoned camps use dirt paths, whose surface is one pixel below a full block.
		if (!state.is(Blocks.DIRT_PATH) && !state.isFaceSturdy(level, support, Direction.UP)) return false;
		var bounds = mob.getType().getSpawnAABB(Vec3.atBottomCenterOf(feet));
		return level.noCollision(mob, bounds) && !level.containsAnyLiquid(bounds);
	}

	static boolean loaded(ServerLevel level, BlockPos pos) {
		return level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4) != null;
	}

	static boolean loadedPath(ServerLevel level, Path path) {
		for (int i = 0; i < path.getNodeCount(); i++) {
			if (!loaded(level, path.getNodePos(i))) return false;
		}
		return true;
	}
}
