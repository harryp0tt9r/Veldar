package dev.veldar.shrine;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;

import dev.veldar.Veldar;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.chunk.PalettedContainerFactory;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.level.levelgen.structure.BuiltinStructures;
import net.minecraft.world.level.levelgen.structure.StructureSet;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.levelgen.structure.TemplateStructurePiece;
import net.minecraft.world.level.levelgen.structure.pieces.StructurePieceSerializationContext;
import net.minecraft.world.level.levelgen.structure.placement.RandomSpreadStructurePlacement;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;

public final class ShrineWorldgenGameTest {
	private static final ResourceKey<StructureSet> SHRINES = ResourceKey.create(Registries.STRUCTURE_SET, Veldar.id("shrines"));

	@GameTest
	public void authorTilesKeepAllFourShuttersAndRewardRooms(GameTestHelper helper) {
		var level = helper.getLevel();
		var registry = level.registryAccess();
		var manager = level.getStructureTemplateManager();
		var variants = registry.getOrThrow(SHRINES).value().structures();
		helper.assertValueEqual(variants.size(), 4, "Four author shrines in the structure set");
		for (var entry : variants) {
			var id = entry.structure().unwrapKey().orElseThrow().identifier();
			Set<BlockPos> pistons = new HashSet<>();
			Set<BlockPos> heads = new HashSet<>();
			int chests = 0;
			int levers = 0;
			int artwork = 0;
			int transitionColumns = 0;
			for (var templateId : manager.listTemplates().filter(tile -> tile.getPath().startsWith(id.getPath() + "/")).toList()) {
				var template = manager.get(templateId).orElseThrow();
				var cells = template.save(new CompoundTag());
				var settings = new StructurePlaceSettings();
				helper.assertValueEqual(template.getSize().getX(), 16, id + " tile width");
				helper.assertValueEqual(template.getSize().getZ(), 16, id + " tile depth");
				String[] coordinates = templateId.getPath().substring(id.getPath().length() + 1).split("_");
				var offset = new BlockPos(Integer.parseInt(coordinates[0]) * 16, 0, Integer.parseInt(coordinates[1]) * 16);
				template.filterBlocks(offset, settings, Blocks.STICKY_PISTON).forEach(block -> pistons.add(block.pos()));
				template.filterBlocks(offset, settings, Blocks.PISTON_HEAD).forEach(block -> heads.add(block.pos()));
				chests += template.filterBlocks(BlockPos.ZERO, settings, Blocks.CHEST).size();
				levers += template.filterBlocks(BlockPos.ZERO, settings, Blocks.LEVER).size();
				artwork += cells.getListOrEmpty("entities").size();
				var markers = template.filterBlocks(BlockPos.ZERO, settings, Blocks.STRUCTURE_BLOCK);
				transitionColumns += markers.size();
				var rotated = settings.copy().setRotation(Rotation.CLOCKWISE_90);
				var worldMarkers = template.filterBlocks(offset, rotated, Blocks.STRUCTURE_BLOCK);
				helper.assertValueEqual(worldMarkers.size(), markers.size(), "Rotation keeps every terrain stencil marker");
				for (int index = 0; index < markers.size(); index++) {
					var expected = StructureTemplate.calculateRelativePosition(rotated, markers.get(index).pos()).offset(offset);
					helper.assertValueEqual(worldMarkers.get(index).pos(), expected,
						"Terrain marker samples the rotated world column and retains its vertical stencil distance");
				}
			}
			helper.assertTrue(pistons.size() >= 6 && heads.size() >= 6, id + " contains the authored closed piston mechanisms");
			helper.assertTrue(chests >= 1 && levers >= 2, id + " contains a reward chest and the manual controls");
			helper.assertTrue(artwork > 0, id + " includes gallery artwork");
			helper.assertTrue(transitionColumns > 0, id + " includes the grading stencil");
		}
		helper.succeed();
	}

	@GameTest
	public void entranceGradingMakesRealStepsAcrossTheChunkEdge(GameTestHelper helper) {
		var level = helper.getLevel();
		var corner = helper.absolutePos(BlockPos.ZERO);
		int borderX = (corner.getX() & ~15) + 16;
		BlockPos apron = new BlockPos(borderX - 2, corner.getY() + 8, corner.getZ() + 2);
		int grade = apron.getY();
		for (int slope : new int[] {-1, 1}) {
			BlockPos start = apron.south(slope > 0 ? 6 : 0);
			java.util.function.ToIntFunction<BlockPos> terrain = pos -> grade + (pos.getX() == start.getX() ? 0 : slope * 4);
			var plan = ShrineApproach.plan(start, Direction.EAST, terrain).orElseThrow();
			var firstChunk = ChunkPos.containing(start);
			helper.assertTrue(plan.stream().anyMatch(pos -> !ChunkPos.containing(pos).equals(firstChunk)),
				"The test starts before the chunk border and lands past it");
			// Start with a four-block cliff across the whole approach. Place each column in its owning chunk.
			for (BlockPos target : plan) {
				int ground = terrain.applyAsInt(target);
				for (int y = grade - 5; y <= grade + 6; y++) {
					var block = y <= ground ? Blocks.STONE : Blocks.AIR;
					level.setBlock(target.atY(y), block.defaultBlockState(), Block.UPDATE_KNOWN_SHAPE);
				}
			}
			for (BlockPos target : plan) {
				ShrinePiece.shapeColumn(level, target.getX(), target.getZ(), terrain.applyAsInt(target), target.getY());
			}
			for (int row = 0; row < 5; row++) {
				for (int lane = 0; lane < 3; lane++) {
					BlockPos floor = plan.get(row * 3 + lane);
					helper.assertTrue(level.getBlockState(floor).isFaceSturdy(level, floor, Direction.UP), "Dry step has solid support");
					helper.assertTrue(level.getBlockState(floor.above()).isAir() && level.getBlockState(floor.above(2)).isAir(),
						"Graded row has player headroom");
					if (row != 0) {
						BlockPos previous = plan.get((row - 1) * 3 + lane);
						helper.assertTrue(Math.abs(floor.getY() - previous.getY()) == 1, "A four-block cliff becomes four single steps");
					}
				}
			}
			helper.assertTrue(ShrineApproach.plan(start, Direction.EAST,
				pos -> pos.equals(start.east(2).north()) ? ShrineApproach.WET : terrain.applyAsInt(pos)).isEmpty(),
				"A submerged column between coarse probes rejects the approach");
			helper.assertTrue(ShrineApproach.plan(start, Direction.EAST,
				pos -> pos.getX() == start.getX() + 4 ? grade + 5 : terrain.applyAsInt(pos)).isEmpty(),
				"A landing outside the climbable range rejects the approach");
		}
		helper.succeed();
	}

	@GameTest(maxTicks = 400)
	public void normalSeedsOfferShrinesWithBoundedDistanceAndSerializableTiles(GameTestHelper helper) {
		var level = helper.getLevel();
		var registries = level.registryAccess();
		var generator = (NoiseBasedChunkGenerator) WorldPresets.createNormalWorldDimensions(registries).overworld();
		var placement = (RandomSpreadStructurePlacement) registries.getOrThrow(SHRINES).value().placement();
		var context = StructurePieceSerializationContext.fromLevel(level);
		var containers = PalettedContainerFactory.create(registries);
		var height = LevelHeightAccessor.create(-64, 384);
		var located = new HashSet<ResourceKey<net.minecraft.world.level.levelgen.structure.Structure>>();
		for (long seed : new long[] {42043L, 716403L, 27913L}) {
			var noise = RandomState.create(registries.lookupOrThrow(Registries.NOISE), seed, generator.generatorSettings().value());
			var generation = generator.createState(registries.lookupOrThrow(Registries.STRUCTURE_SET), noise, seed);
			var sites = new ArrayList<Located>();
			for (int radius = 0; radius <= 4 && sites.size() < 3; radius++) {
				for (int x = -radius; x <= radius; x++) {
					for (int z = -radius; z <= radius; z++) {
						if (Math.max(Math.abs(x), Math.abs(z)) != radius) continue;
						var candidate = placement.getPotentialStructureChunk(seed, x * placement.spacing(), z * placement.spacing());
						var chunk = new ProtoChunk(candidate, UpgradeData.EMPTY, height, containers, null);
						generator.createStructures(registries, generation, level.structureManager(), chunk,
							level.getStructureTemplateManager(), Level.OVERWORLD);
						for (var start : chunk.getAllStarts().values()) {
							if (start.getStructure() instanceof ShrineStructure && start.isValid()) {
								var key = registries.lookupOrThrow(Registries.STRUCTURE).wrapAsHolder(start.getStructure())
									.unwrapKey().orElseThrow();
								located.add(key);
								sites.add(new Located(candidate, key, start));
							}
						}
					}
				}
			}
			helper.assertTrue(!sites.isEmpty(), "Seed " + seed + " has a naturally eligible shrine within four placement regions");
			for (var site : sites) {
				var start = site.start();
				var reloaded = StructureStart.loadStaticStart(context, start.createTag(context, site.chunk()), seed);
				helper.assertTrue(reloaded != null && reloaded.isValid(), "Shrine survives start NBT reload at " + site.chunk());
				helper.assertValueEqual(reloaded.getBoundingBox(), start.getBoundingBox(), "Reload restores original shrine bounds");
				var tiles = new HashSet<ChunkPos>();
				var approach = new HashSet<BlockPos>();
				for (var piece : reloaded.getPieces()) {
					var box = piece.getBoundingBox();
					var tile = ChunkPos.containing(new BlockPos(box.minX(), box.minY(), box.minZ()));
					var end = ChunkPos.containing(new BlockPos(box.maxX(), box.maxY(), box.maxZ()));
					helper.assertValueEqual(tile, end, "One natural shrine tile belongs to exactly one chunk");
					helper.assertTrue(tiles.add(tile), "Each shrine chunk has a single tile");
					for (BlockPos floor : piece.createTag(context).read("Approach", BlockPos.CODEC.listOf()).orElseThrow()) {
						helper.assertTrue(box.isInside(floor), "A saved approach step belongs to its owning tile");
						helper.assertTrue(approach.add(floor), "Every saved approach step is unique");
					}
					helper.assertTrue(Math.abs(tile.x() - site.chunk().x()) <= 8 && Math.abs(tile.z() - site.chunk().z()) <= 8,
						"Tile is within Vanilla level references of the structure start");
				}
				helper.assertValueEqual(approach.size(), 15, "All three lanes, including apron and unchanged landing, survive reload");
				var piece = (TemplateStructurePiece) reloaded.getPieces().getFirst();
				Veldar.LOGGER.info("Shrine seed {} {} start chunk {} tile {} {}", seed, site.key().identifier(),
					site.chunk(), piece.templatePosition(), piece.getRotation());
			}
		}
		helper.assertTrue(located.size() >= 3, "At least three author layouts occur through natural selection on the sample seeds");
		helper.succeed();
	}

	@GameTest
	public void villageStartTakesPrecedenceOverNearbyShrine(GameTestHelper helper) {
		var level = helper.getLevel();
		var registries = level.registryAccess();
		var generator = (NoiseBasedChunkGenerator) WorldPresets.createNormalWorldDimensions(registries).overworld();
		long seed = 12345L;
		var noise = RandomState.create(registries.lookupOrThrow(Registries.NOISE), seed, generator.generatorSettings().value());
		var generation = generator.createState(registries.lookupOrThrow(Registries.STRUCTURE_SET), noise, seed);
		var containers = PalettedContainerFactory.create(registries);
		var height = LevelHeightAccessor.create(-64, 384);
		var village = new ProtoChunk(new ChunkPos(91, 75), UpgradeData.EMPTY, height, containers, null);
		var formerlyOverlapping = new ProtoChunk(new ChunkPos(90, 78), UpgradeData.EMPTY, height, containers, null);
		for (ProtoChunk chunk : new ProtoChunk[] {village, formerlyOverlapping}) {
			generator.createStructures(registries, generation, level.structureManager(), chunk,
				level.getStructureTemplateManager(), Level.OVERWORLD);
		}
		var snowyVillage = registries.getOrThrow(BuiltinStructures.VILLAGE_SNOWY).value();
		var villageStart = village.getAllStarts().get(snowyVillage);
		helper.assertTrue(villageStart != null && villageStart.isValid(), "Vanilla snowy village still starts at chunk 91,75");
		helper.assertTrue(formerlyOverlapping.getAllStarts().values().stream()
			.noneMatch(start -> start.isValid() && start.getStructure() instanceof ShrineStructure),
			"No author shrine starts over the snowy village at chunk 90,78");
		helper.succeed();
	}

	private record Located(ChunkPos chunk, ResourceKey<net.minecraft.world.level.levelgen.structure.Structure> key,
			StructureStart start) {
	}
}
