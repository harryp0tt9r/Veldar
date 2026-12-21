package dev.veldar.serpent;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.Map;
import java.util.function.Function;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.phys.Vec3;

import dev.veldar.path.PathCrawler;

/** Finds the vein first, then evaluates endpoints along a walk to that vein. */
final class BindweedSearch {
	private static final Direction[] FACES = Direction.values();

	record Vein(BlockPos pos, BindweedOres.Ore kind) {
	}

	record Endpoint(Vein vein, BlockPos air, BlockPos face) {
		boolean exposed() {
			return face.equals(vein.pos());
		}

		int routePriority() {
			return -(int) face.distSqr(vein.pos());
		}
	}

	private record Section(int x, int y, int z, double distanceSquared) {
	}

	private final ServerLevel level;
	private final Vec3 origin;
	private final int radius;
	private final Map<Block, BindweedOres.Ore> ores;
	private final boolean preferValuable;

	BindweedSearch(ServerLevel level, Vec3 origin, int radius, Map<Block, BindweedOres.Ore> ores, boolean preferValuable) {
		this.level = level;
		this.origin = origin;
		this.radius = radius;
		this.ores = ores;
		this.preferValuable = preferValuable;
	}

	@Nullable Function<BlockPos, @Nullable Endpoint> endpoints() {
		Vein found = find();
		return found == null ? null : cell -> endpoint(cell, found);
	}

	private @Nullable Endpoint endpoint(BlockPos cell, Vein found) {
		Endpoint best = null;
		double bestDistance = Double.POSITIVE_INFINITY;
		BlockPos ore = found.pos();
		for (int height = 0; height <= 1; height++) {
			BlockPos air = cell.above(height);
			int dx = ore.getX() - air.getX();
			int dy = ore.getY() - air.getY();
			int dz = ore.getZ() - air.getZ();
			if (Math.abs(dx) + Math.abs(dy) + Math.abs(dz) == 1) return new Endpoint(found, air, ore);
			for (Direction direction : FACES) {
				if (direction.getStepX() * dx + direction.getStepY() * dy + direction.getStepZ() * dz <= 0) continue;
				BlockPos barrier = air.relative(direction);
				double distance = barrier.distSqr(ore);
				if (distance >= bestDistance) continue;
				var state = PathCrawler.loadedBlock(level, barrier);
				if (state != null && state.isFaceSturdy(EmptyBlockGetter.INSTANCE, barrier, direction.getOpposite())) {
					best = new Endpoint(found, air, barrier);
					bestDistance = distance;
				}
			}
		}
		return best;
	}

	private @Nullable Vein find() {
		if (ores.isEmpty()) return null;

		Vein best = null;
		double bestDistance = Double.POSITIVE_INFINITY;
		Vein bestExposed = null;
		double bestExposedDistance = Double.POSITIVE_INFINITY;
		double limit = radius * radius;
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		for (Section section : sections(limit)) {
			if (section.distanceSquared() > limit) break;
			var chunk = level.getChunkSource().getChunkNow(section.x() >> 4, section.z() >> 4);
			if (chunk == null) continue;
			var blocks = chunk.getSection(level.getSectionIndex(section.y()));
			// A negative palette check rules out all 4,096 positions at once.
			if (blocks.hasOnlyAir() || !blocks.maybeHas(state -> ores.containsKey(state.getBlock()))) continue;

			for (int y = 0; y < 16; y++) {
				int blockY = section.y() + y;
				if (!level.isInsideBuildHeight(blockY)) continue;
				double ySquared = square(blockY + 0.5 - origin.y);
				for (int z = 0; z < 16; z++) {
					int blockZ = section.z() + z;
					double yzSquared = ySquared + square(blockZ + 0.5 - origin.z);
					if (yzSquared > limit) continue;
					for (int x = 0; x < 16; x++) {
						int blockX = section.x() + x;
						double distance = yzSquared + square(blockX + 0.5 - origin.x);
						if (distance > limit) continue;
						BindweedOres.Ore ore = ores.get(blocks.getBlockState(x, y, z).getBlock());
						if (ore == null || !level.getWorldBorder().isWithinBounds(pos.set(blockX, blockY, blockZ))) continue;
						if (distance < bestDistance) {
							best = new Vein(pos.immutable(), ore);
							bestDistance = distance;
							if (!preferValuable) limit = distance;
						}
						if (preferValuable && (bestExposed == null || ore.value() > bestExposed.kind().value()
							|| ore.value() == bestExposed.kind().value() && distance < bestExposedDistance) && exposed(pos)) {
							bestExposed = new Vein(pos.immutable(), ore);
							bestExposedDistance = distance;
						}
					}
				}
			}
		}
		return bestExposed == null ? best : bestExposed;
	}

	private boolean exposed(BlockPos ore) {
		for (Direction face : FACES) {
			if (PathCrawler.isAir(level, ore.relative(face))) return true;
		}
		return false;
	}

	private ArrayList<Section> sections(double maxDistanceSquared) {
		var sections = new ArrayList<Section>();
		int minY = Math.max(sectionStart(origin.y - radius), level.getMinY() & ~15);
		int maxY = Math.min(sectionStart(origin.y + radius), level.getMaxY() & ~15);
		for (int x = sectionStart(origin.x - radius); x <= sectionStart(origin.x + radius); x += 16) {
			double xSquared = sectionDistanceSquared(origin.x, x);
			for (int z = sectionStart(origin.z - radius); z <= sectionStart(origin.z + radius); z += 16) {
				double xzSquared = xSquared + sectionDistanceSquared(origin.z, z);
				if (xzSquared > maxDistanceSquared) continue;
				for (int y = minY; y <= maxY; y += 16) {
					double distance = xzSquared + sectionDistanceSquared(origin.y, y);
					if (distance <= maxDistanceSquared) sections.add(new Section(x, y, z, distance));
				}
			}
		}
		sections.sort(Comparator.comparingDouble(Section::distanceSquared));
		return sections;
	}

	private static int sectionStart(double pos) {
		return (int) Math.floor(pos) & ~15;
	}

	private static double sectionDistanceSquared(double pos, int start) {
		return square(Math.clamp(pos, start + 0.5, start + 15.5) - pos);
	}

	private static double square(double value) {
		return value * value;
	}
}
