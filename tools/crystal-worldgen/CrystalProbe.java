package dev.veldar.tools;

import java.util.HashMap;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.Predicate;

import dev.veldar.crystal.CrystalOutcrop;

import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BiomeTags;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.AmethystClusterBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;

public final class CrystalProbe implements DedicatedServerModInitializer {
	private static final ConcurrentLinkedQueue<Placement> PLACEMENTS = new ConcurrentLinkedQueue<>();
	private final Map<String, Integer> observed = new HashMap<>();

	private record Placement(Level level, int x, int z, String id, boolean success) {}

	public static void recordOutcrop(WorldGenLevel level, BlockPos origin, CrystalOutcrop outcrop, boolean success) {
		var block = outcrop.druse().getBlock();
		String id = BuiltInRegistries.BLOCK.getKey(block).toString();
		String type = "outcrop";
		if (id.equals("veldar:serpentine_druse") && !level.getBiome(origin).is(BiomeTags.HAS_PILLAGER_OUTPOST)) {
			throw new AssertionError("Serpentine boulder attempted outside the outpost biomes at " + origin);
		}
		if (id.equals("veldar:amber_druse")) {
			if (outcrop.surfaceBiome()) {
				int groundY = level.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, origin.getX(), origin.getZ()) - 1;
				var surface = level.getBiome(origin.atY(groundY));
				boolean tropical = surface.is(BiomeTags.IS_JUNGLE) || surface.is(Biomes.MANGROVE_SWAMP);
				boolean forest = surface.is(BiomeTags.IS_FOREST) || surface.is(BiomeTags.IS_TAIGA);
				if (!tropical && !forest) throw new AssertionError("Buried amber attempted outside a forest at " + origin);
				type = tropical ? "buried_tropical" : "buried_forest";
			} else {
				if (!level.getBiome(origin).is(Biomes.LUSH_CAVES)) {
					throw new AssertionError("Lush-cave amber attempted outside a lush cave at " + origin);
				}
				type = "lush_cave";
			}
		}
		record(level, origin, block, type, success);
	}

	public static void record(WorldGenLevel level, BlockPos origin, Block block, String feature, boolean success) {
		String id = BuiltInRegistries.BLOCK.getKey(block).toString();
		if (id.equals("veldar:rock_crystal_druse") && feature.equals("geode")) {
			int groundY = level.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, origin.getX(), origin.getZ()) - 1;
			if (origin.getY() < 72 || !level.getBiome(origin.atY(groundY)).is(BiomeTags.IS_MOUNTAIN)) {
				throw new AssertionError("Rock crystal geode attempted outside highland terrain at " + origin);
			}
		}
		PLACEMENTS.add(new Placement(level.getLevel(), origin.getX() >> 4, origin.getZ() >> 4,
			id + "/" + feature, success));
	}

	@Override
	public void onInitializeServer() {
		ServerLifecycleEvents.SERVER_STARTED.register(server -> {
			var overworld = server.overworld();
			if (overworld.getSeed() != 8675309L) throw new AssertionError("Unexpected probe seed");
			var nether = server.getLevel(Level.NETHER);
			inspect(nether, "basalt", b -> b.is(Biomes.BASALT_DELTAS), 64, 12);
			inspect(nether, "wastes", b -> b.is(Biomes.NETHER_WASTES), 64, 12);
			inspect(overworld, "mountains", b -> b.is(Biomes.STONY_PEAKS), 160, 12);
			inspect(overworld, "deep", b -> b.is(Biomes.DEEP_DARK), -35, 10);
			inspect(overworld, "lush", b -> b.is(Biomes.LUSH_CAVES), 10, 8);
			inspect(overworld, "jungle", b -> b.is(BiomeTags.IS_JUNGLE), 100, 8);
			inspect(overworld, "forest", b -> b.is(BiomeTags.IS_FOREST), 85, 8);
			inspect(overworld, "plains", b -> b.is(Biomes.PLAINS), 65, 16);
			inspect(overworld, "mangrove", b -> b.is(Biomes.MANGROVE_SWAMP), 65, 8);
			inspect(server.getLevel(Level.END), "end", null, 65, 3);
			for (String id : new String[] {
				"veldar:jacinth_druse/basalt", "veldar:jacinth_druse/netherrack", "veldar:jacinth_druse/red_nether_bricks",
				"veldar:rock_crystal_druse/stone", "veldar:rock_crystal_druse/packed_ice",
				"veldar:morion_druse/deepslate", "veldar:morion_druse/polished_deepslate",
				"veldar:amber_druse/moss_block", "veldar:serpentine_druse/mossy_cobblestone"
			}) {
				if (!observed.containsKey(id)) throw new AssertionError("Missing worldgen evidence for " + id);
			}
			System.out.println("CRYSTAL PROBE PASSED");
			server.halt(false);
		});
	}

	private void inspect(ServerLevel level, String label, Predicate<Holder<Biome>> target, int y, int radius) {
		var start = new BlockPos(0, y, 0);
		var found = target == null ? null : level.findClosestBiome3d(target, start, 4096, 32, 32);
		if (target != null && found == null) throw new AssertionError("Missing sample biome " + label);
		if (found != null) start = found.getFirst();
		System.out.println("CRYSTAL SAMPLE START " + label + " " + start);
		Map<String, Integer> counts = new HashMap<>();
		var pos = new BlockPos.MutableBlockPos();
		for (int x = (start.getX() >> 4) - radius; x < (start.getX() >> 4) + radius; x++) {
			for (int z = (start.getZ() >> 4) - radius; z < (start.getZ() >> 4) + radius; z++) {
				var chunk = level.getChunk(x, z);
				if (chunk == null) throw new AssertionError("Missing chunk");
				chunk.postProcessGeneration(level);
				for (int i = 0; i < chunk.getSectionsCount(); i++) {
					var section = chunk.getSection(i);
					if (!section.maybeHas(s -> BuiltInRegistries.BLOCK.getKey(s.getBlock()).toString().startsWith("veldar:"))) continue;
					for (int ly = 0; ly < 16; ly++) for (int lz = 0; lz < 16; lz++) for (int lx = 0; lx < 16; lx++) {
						var state = section.getBlockState(lx, ly, lz);
						String id = BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
						if (!id.startsWith("veldar:") || !id.endsWith("_druse")) continue;
						pos.set((x << 4) + lx, ((chunk.getMinSectionY() + i) << 4) + ly, (z << 4) + lz);
						boolean jacinth = id.equals("veldar:jacinth_druse");
						if (level.dimension() != (jacinth ? Level.NETHER : Level.OVERWORLD)
							|| id.equals("veldar:morion_druse") && pos.getY() >= -16
							|| id.equals("veldar:rock_crystal_druse") && pos.getY() <= 0) {
							throw new AssertionError("Unexpected " + id + " at " + pos + " in " + label);
						}
						if (!state.canSurvive(level, pos)) throw new AssertionError("Unsupported " + id + " at " + pos);
						var facing = state.getValue(AmethystClusterBlock.FACING);
						var support = level.getBlockState(pos.relative(facing.getOpposite()));
						String supportId = BuiltInRegistries.BLOCK.getKey(support.getBlock()).getPath();
						counts.merge(id + "/" + supportId, 1, Integer::sum);
					}
				}
			}
			level.getChunkSource().tick(() -> true, false);
		}
		counts.forEach((key, count) -> observed.merge(key, count, Integer::sum));
		var attempts = new TreeMap<String, Integer>();
		var successes = new TreeMap<String, Integer>();
		for (Placement placement : PLACEMENTS) {
			if (placement.level() != level || Math.abs(placement.x() - (start.getX() >> 4) + 0.5) > radius
				|| Math.abs(placement.z() - (start.getZ() >> 4) + 0.5) > radius) continue;
			attempts.merge(placement.id(), 1, Integer::sum);
			if (placement.success()) successes.merge(placement.id(), 1, Integer::sum);
		}
		System.out.println("CRYSTAL SAMPLE RESULT " + label + " " + new TreeMap<>(counts));
		System.out.println("CRYSTAL SAMPLE PLACEMENT " + label + " attempts=" + attempts + " successes=" + successes);
	}
}
