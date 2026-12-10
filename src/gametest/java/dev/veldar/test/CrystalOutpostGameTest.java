package dev.veldar.test;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.densityfunction.SamplerContext;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.level.levelgen.structure.BuiltinStructureSets;
import net.minecraft.world.level.levelgen.structure.BuiltinStructures;
import net.minecraft.world.level.levelgen.structure.PoolElementStructurePiece;
import net.minecraft.world.level.levelgen.structure.placement.RandomSpreadStructurePlacement;
import net.minecraft.world.level.levelgen.structure.pools.EmptyPoolElement;
import net.minecraft.world.level.levelgen.structure.pools.SinglePoolElement;

import dev.veldar.Veldar;
import dev.veldar.crystal.CrystalKind;

public class CrystalOutpostGameTest {
	private static final Identifier STOCKPILE = Veldar.id("pillager_outpost/serpentine_stockpile");
	private static final Identifier QUARRY = Veldar.id("pillager_outpost/serpentine_quarry");
	private static final Map<Identifier, Integer> DRUSES = Map.of(STOCKPILE, 4, QUARRY, 8);

	@GameTest
	public void crystalOutpostPoolKeepsVanillaEntries(GameTestHelper helper) {
		var registries = helper.getLevel().registryAccess();
		var key = ResourceKey.create(Registries.TEMPLATE_POOL, Identifier.withDefaultNamespace("pillager_outpost/features"));
		var pool = registries.getOrThrow(key).value();
		Map<Identifier, Integer> pieces = new HashMap<>();
		int blanks = 0;
		for (var entry : pool.getTemplates()) {
			if (entry.getFirst() == EmptyPoolElement.INSTANCE) blanks += entry.getSecond();
			else if (entry.getFirst() instanceof SinglePoolElement single) pieces.put(single.getTemplateLocation(), entry.getSecond());
		}
		Map<Identifier, Integer> expected = new HashMap<>();
		for (String suffix : List.of("cage1", "cage2", "cage_with_allays", "logs", "tent1", "tent2", "targets")) {
			expected.put(Identifier.withDefaultNamespace("pillager_outpost/feature_" + suffix), 1);
		}
		expected.put(STOCKPILE, 1);
		expected.put(QUARRY, 1);
		helper.assertValueEqual(pieces, expected, "The outpost has all seven vanilla templates and the two Veldar templates");
		helper.assertValueEqual(blanks, 6, "The six vanilla blank weights survive");
		helper.assertValueEqual(pool.size(), 15, "No other outpost entries were added");
		helper.succeed();
	}

	@GameTest
	public void crystalOutpostPiecesGenerateAndRetainSupport(GameTestHelper helper) {
		var level = helper.getLevel();
		var registries = level.registryAccess();
		var templates = level.getStructureTemplateManager();
		var outpost = registries.getOrThrow(BuiltinStructures.PILLAGER_OUTPOST);
		var placement = (RandomSpreadStructurePlacement) registries.getOrThrow(BuiltinStructureSets.PILLAGER_OUTPOSTS).value().placement();
		var generator = (NoiseBasedChunkGenerator) WorldPresets.createNormalWorldDimensions(registries).overworld();
		long seed = 42043;
		var noise = RandomState.create(registries.lookupOrThrow(Registries.NOISE), seed, generator.generatorSettings().value());
		var climate = noise.createClimateSampler(SamplerContext.EMPTY_UNCACHED);
		var state = generator.createState(registries.lookupOrThrow(Registries.STRUCTURE_SET), noise, seed);
		var height = LevelHeightAccessor.create(-64, 384);

		Map<Identifier, PoolElementStructurePiece> samples = new HashMap<>();
		Set<Identifier> vanilla = new HashSet<>();
		int outposts = 0;
		int pieces = 0;
		int druses = 0;
		for (int x = -30; x <= 30 && outposts < 32; x++) {
			for (int z = -30; z <= 30 && outposts < 32; z++) {
				ChunkPos chunk = placement.getPotentialStructureChunk(seed, x * placement.spacing(), z * placement.spacing());
				if (!placement.isStructureChunk(state, chunk.x(), chunk.z())) continue;
				var start = outpost.value().generate(outpost, Level.OVERWORLD, registries, generator, generator.getBiomeSource(),
					climate, noise, templates, seed, chunk, 0, height, outpost.value().biomes()::contains);
				if (!start.isValid()) continue;
				outposts++;
				for (var piece : start.getPieces()) {
					if (!(piece instanceof PoolElementStructurePiece poolPiece) || !(poolPiece.getElement() instanceof SinglePoolElement single)) continue;
					Identifier id = single.getTemplateLocation();
					Integer count = DRUSES.get(id);
					if (count != null) {
						samples.putIfAbsent(id, poolPiece);
						pieces++;
						druses += count;
					} else if (id.getPath().startsWith("pillager_outpost/feature_")) {
						vanilla.add(id);
					}
				}
			}
		}

		helper.assertValueEqual(outposts, 32, "The fixed-seed sample covered 32 valid outposts");
		helper.assertValueEqual(samples.keySet(), DRUSES.keySet(), "Both Veldar pieces can be assembled by vanilla jigsaw generation");
		helper.assertValueEqual(vanilla.size(), 8, "Feature plate and all seven vanilla decorations still generate");
		Veldar.LOGGER.info("Outpost sample at seed {}: {} outposts, {} Veldar pieces and {} druses", seed, outposts, pieces, druses);

		var origin = helper.absolutePos(new BlockPos(1, 2, 1));
		for (Identifier id : List.of(STOCKPILE, QUARRY)) {
			var piece = samples.get(id);
			var old = piece.getBoundingBox();
			piece.move(origin.getX() - old.minX(), origin.getY() - old.minY(), origin.getZ() - old.minZ());
			var box = piece.getBoundingBox();
			piece.place(level, level.structureManager(), generator, RandomSource.create(seed), box, origin, false);
			int placed = 0;
			var positions = BlockPos.betweenClosed(box.minX(), box.minY(), box.minZ(), box.maxX(), box.maxY(), box.maxZ());
			for (BlockPos pos : positions) {
				var block = level.getBlockState(pos);
				if (block.is(CrystalKind.SERPENTINE.druse())) {
					helper.assertTrue(block.canSurvive(level, pos), id + " druse at " + pos + " has solid support after rotation");
					placed++;
				}
			}
			helper.assertValueEqual(placed, DRUSES.get(id), id + " placed the expected druses");
			for (BlockPos pos : positions) {
				level.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
			}
		}
		helper.succeed();
	}
}
