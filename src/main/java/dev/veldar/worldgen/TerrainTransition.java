package dev.veldar.worldgen;

import java.util.ArrayList;
import java.util.Optional;
import java.util.function.IntBinaryOperator;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.Mth;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.BoundingBox;

/** A chunk-independent grading plan for the ground immediately around a flat foundation.
 * Each saved column has X and Z relative to the footprint, then natural and target heights relative to grade.
 */
public record TerrainTransition(int[] columns) {
	public static final int NO_DRY_SURFACE = Integer.MIN_VALUE;
	private static final int RADIUS = 3;
	private static final int SHORE_DEPTH = 7;
	private static final int UPDATE_FLAGS = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;

	/** The supplied heights are the Y coordinates of the top solid blocks. */
	public static Optional<TerrainTransition> plan(BoundingBox footprint, int grade, IntBinaryOperator drySurface) {
		int width = footprint.getXSpan() + 2 * RADIUS;
		int depth = footprint.getZSpan() + 2 * RADIUS;
		int[][] surfaces = new int[width][depth];
		int[][] targets = new int[width][depth];
		int[][] distances = new int[width][depth];
		for (int x = 0; x < width; x++) {
			for (int z = 0; z < depth; z++) {
				int dx = Math.max(0, Math.max(RADIUS - x, x - (width - RADIUS - 1)));
				int dz = Math.max(0, Math.max(RADIUS - z, z - (depth - RADIUS - 1)));
				int distance = (int) Math.sqrt(dx * dx + dz * dz);
				distances[x][z] = distance;
				surfaces[x][z] = distance == 0 ? grade : drySurface.applyAsInt(
					footprint.minX() + x - RADIUS, footprint.minZ() + z - RADIUS);
			}
		}
		// Widen short sections of the ramp so sustained level changes do not leave a straight terrace.
		for (int x = 1; x < width - 1; x++) {
			for (int z = 1; z < depth - 1; z++) {
				int natural = surfaces[x][z];
				if (!isFirstRing(x, z, width, depth) || natural == NO_DRY_SURFACE || Math.abs(natural - grade) != 2) {
					continue;
				}
				int worldX = footprint.minX() + x - RADIUS;
				int worldZ = footprint.minZ() + z - RADIUS;
				if (Math.floorMod(Mth.getSeed(worldX, 0, worldZ), 13) == 0) {
					for (int dx = -1; dx <= 1; dx++) {
						for (int dz = -1; dz <= 1; dz++) {
							int distance = dx == 0 && dz == 0 ? 0 : 1;
							distances[x + dx][z + dz] = Math.min(distances[x + dx][z + dz], distance);
						}
					}
				}
			}
		}
		for (int x = 0; x < width; x++) {
			for (int z = 0; z < depth; z++) {
				int distance = distances[x][z];
				int natural = surfaces[x][z];
				targets[x][z] = distance >= RADIUS || natural == NO_DRY_SURFACE
					? natural : Mth.clamp(natural, grade - distance, grade + distance);
			}
		}

		var edits = new ArrayList<Integer>();
		for (int x = 1; x < width - 1; x++) {
			for (int z = 1; z < depth - 1; z++) {
				int natural = surfaces[x][z];
				int target = targets[x][z];
				boolean firstRing = isFirstRing(x, z, width, depth);
				if (firstRing && target == NO_DRY_SURFACE) {
					return Optional.empty();
				}
				if (target == natural && !firstRing) {
					continue;
				}
				if (target != natural) {
					for (Direction direction : Direction.Plane.HORIZONTAL) {
						int neighbor = targets[x + direction.getStepX()][z + direction.getStepZ()];
						if (neighbor == NO_DRY_SURFACE || Math.abs(target - neighbor) > 1) {
							return Optional.empty();
						}
					}
				}
				edits.add(x - RADIUS);
				edits.add(z - RADIUS);
				edits.add(natural - grade);
				edits.add(target - grade);
			}
		}
		return Optional.of(new TerrainTransition(edits.stream().mapToInt(Integer::intValue).toArray()));
	}

	private static boolean isFirstRing(int x, int z, int width, int depth) {
		return x >= RADIUS - 1 && x <= width - RADIUS && z >= RADIUS - 1 && z <= depth - RADIUS
			&& (x == RADIUS - 1 || x == width - RADIUS || z == RADIUS - 1 || z == depth - RADIUS);
	}

	public int heightAt(BoundingBox footprint, int grade, int x, int z, IntBinaryOperator naturalSurface) {
		int localX = x - footprint.minX();
		int localZ = z - footprint.minZ();
		for (int i = 0; i + 3 < columns.length; i += 4) {
			if (columns[i] == localX && columns[i + 1] == localZ) {
				return grade + columns[i + 3];
			}
		}
		return naturalSurface.applyAsInt(x, z);
	}

	public BoundingBox expand(BoundingBox footprint) {
		int minX = footprint.minX();
		int maxX = footprint.maxX();
		int minZ = footprint.minZ();
		int maxZ = footprint.maxZ();
		for (int i = 0; i + 3 < columns.length; i += 4) {
			int x = footprint.minX() + columns[i];
			int z = footprint.minZ() + columns[i + 1];
			minX = Math.min(minX, x);
			maxX = Math.max(maxX, x);
			minZ = Math.min(minZ, z);
			maxZ = Math.max(maxZ, z);
		}
		return new BoundingBox(minX, footprint.minY(), minZ, maxX, footprint.maxY(), maxZ);
	}

	public void place(WorldGenLevel level, BoundingBox footprint, BoundingBox writable) {
		place(level, footprint, footprint.minY(), writable);
	}

	public void place(WorldGenLevel level, BoundingBox footprint, int grade, BoundingBox writable) {
		for (int i = 0; i + 3 < columns.length; i += 4) {
			int x = footprint.minX() + columns[i];
			int z = footprint.minZ() + columns[i + 1];
			int natural = grade + columns[i + 2];
			int target = grade + columns[i + 3];
			if (x < writable.minX() || x > writable.maxX() || z < writable.minZ() || z > writable.maxZ()) {
				continue;
			}
			gradeColumn(level, writable, new BlockPos(x, natural, z), target, grade);
		}
	}

	/** Supports a thin roof over a shallow water pocket without filling nearby dry caves. */
	public static void supportShore(WorldGenLevel level, BoundingBox writable, BlockPos cap) {
		boolean water = false;
		for (int depth = 1; depth <= SHORE_DEPTH && cap.getY() - depth >= writable.minY(); depth++) {
			var pos = cap.below(depth);
			var state = level.getBlockState(pos);
			if (state.isFaceSturdy(level, pos, Direction.UP)) {
				if (water) {
					for (int fill = 1; fill < depth; fill++) {
						level.setBlock(cap.below(fill), Blocks.DIRT.defaultBlockState(), UPDATE_FLAGS);
					}
				}
				return;
			}
			if (!state.isAir() && !state.is(Blocks.WATER)) return;
			water |= state.is(Blocks.WATER);
		}
	}

	private static void gradeColumn(WorldGenLevel level, BoundingBox writable, BlockPos predicted, int target, int grade) {
		BlockPos surface = predicted;
		for (int rise = 0; rise < 2 && isNaturalGround(level.getBlockState(surface.above())); rise++) {
			surface = surface.above();
		}
		var state = level.getBlockState(surface);
		boolean water = false;
		for (int scan = 0; scan < SHORE_DEPTH && canClear(state, surface.getY() <= target); scan++) {
			water |= state.is(Blocks.WATER);
			surface = surface.below();
			state = level.getBlockState(surface);
		}
		if (predicted.getY() - surface.getY() > 4 && !water) {
			return;
		}
		if (!state.getFluidState().isEmpty() || !state.isFaceSturdy(level, surface, Direction.UP)) {
			return;
		}
		int natural = surface.getY();
		if (natural <= writable.maxY()) {
			supportShore(level, writable, surface);
		}
		if (predicted.getY() == target && Math.abs(grade - natural) <= 1) {
			return;
		}
		int ceiling = Math.max(natural + 1, target + 2);
		for (int y = natural + 1; y <= ceiling; y++) {
			if (!canClear(level.getBlockState(surface.atY(y)), y <= target)) {
				// Features such as trunks and deeper water pockets need their existing ground.
				return;
			}
		}
		var cap = state.is(Blocks.GRASS_BLOCK) ? Blocks.GRASS_BLOCK.defaultBlockState() : state;
		var substrate = state.is(Blocks.GRASS_BLOCK) ? Blocks.DIRT.defaultBlockState() : state;
		for (int y = Math.max(Math.min(natural, target), writable.minY()); y <= Math.min(ceiling, writable.maxY()); y++) {
			var replacement = y == target ? cap : y < target ? substrate : Blocks.AIR.defaultBlockState();
			level.setBlock(surface.atY(y), replacement, UPDATE_FLAGS);
		}
	}

	private static boolean isNaturalGround(BlockState state) {
		return state.is(BlockTags.DIRT) || state.is(BlockTags.BASE_STONE_OVERWORLD) || state.is(BlockTags.SAND)
			|| state.is(Blocks.GRAVEL) || state.is(Blocks.MUD) || state.is(Blocks.CLAY);
	}

	private static boolean canClear(BlockState state, boolean belowTarget) {
		if (!state.getFluidState().isEmpty()) {
			return belowTarget && state.is(Blocks.WATER);
		}
		return state.canBeReplaced() || state.is(BlockTags.LEAVES) || state.is(BlockTags.FLOWERS)
			|| state.is(Blocks.LEAF_LITTER);
	}
}
