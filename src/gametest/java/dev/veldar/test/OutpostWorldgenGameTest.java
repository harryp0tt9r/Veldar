package dev.veldar.test;

import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

import dev.veldar.Veldar;
import dev.veldar.outpost.OutpostStructure;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderSet;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.chunk.PalettedContainerFactory;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.level.levelgen.FlatLevelSource;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.flat.FlatLayerInfo;
import net.minecraft.world.level.levelgen.flat.FlatLevelGeneratorSettings;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.BuiltinStructureSets;
import net.minecraft.world.level.levelgen.structure.BuiltinStructures;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureSet;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.levelgen.structure.TemplateStructurePiece;
import net.minecraft.world.level.levelgen.structure.pieces.StructurePieceSerializationContext;
import net.minecraft.world.level.levelgen.structure.placement.RandomSpreadStructurePlacement;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;

public class OutpostWorldgenGameTest {
	private static final ResourceKey<StructureSet> OUTPOSTS = ResourceKey.create(Registries.STRUCTURE_SET, Veldar.id("outposts"));
	private static final long SEED = 42043;
	private static final List<Variant> VARIANTS = List.of(
		new Variant("stable", 29, 29, 6, null),
		new Variant("watch_stable", 27, 25, 4, new BlockPos(7, 15, 7)),
		new Variant("watch", 21, 25, 4, new BlockPos(7, 15, 7)),
		new Variant("courtyard", 33, 37, 6, new BlockPos(22, 18, 7)),
		new Variant("courtyard_stable", 33, 37, 6, new BlockPos(22, 18, 7))
	);

	@GameTest
	public void variantsShareOneStructureSet(GameTestHelper helper) {
		var registries = helper.getLevel().registryAccess();
		var set = registries.getOrThrow(OUTPOSTS).value();
		var placement = (RandomSpreadStructurePlacement) set.placement();
		helper.assertValueEqual(placement.spacing(), 24, "Outpost region spacing");
		helper.assertValueEqual(placement.separation(), 10, "Minimum outpost separation");
		helper.assertValueEqual(OutpostStructure.MAX_RELIEF, 4, "Maximum permitted terrain relief");

		var expected = VARIANTS.stream().collect(Collectors.toMap(Variant::key, variant -> 1));
		var weights = set.structures().stream().collect(Collectors.toMap(entry -> entry.structure().unwrapKey().orElseThrow(), StructureSet.StructureSelectionEntry::weight));
		helper.assertValueEqual(weights, expected, "The five locate IDs each have exactly one equal-weight entry");

		for (Variant variant : VARIANTS) {
			var structure = registries.getOrThrow(variant.key()).value();
			helper.assertTrue(structure instanceof OutpostStructure, variant.id() + " uses the outpost structure type");
			helper.assertValueEqual(((OutpostStructure) structure).templateId(), variant.id(), "Template bound to " + variant.key());
			helper.assertValueEqual(BuiltInRegistries.STRUCTURE_TYPE.getKey(structure.type()), Veldar.id("outpost"), "Registered outpost codec ID");
			var sets = registries.lookupOrThrow(Registries.STRUCTURE_SET).listElements()
				.filter(element -> element.value().structures().stream().anyMatch(entry -> entry.structure().is(variant.key())))
				.map(element -> element.key()).toList();
			helper.assertValueEqual(sets, List.of(OUTPOSTS), variant.id() + " can only spawn as part of the shared set");
		}

		var pillager = registries.getOrThrow(BuiltinStructureSets.PILLAGER_OUTPOSTS).value();
		helper.assertValueEqual(pillager.structures().stream().map(entry -> entry.structure().unwrapKey().orElseThrow()).toList(),
			List.of(BuiltinStructures.PILLAGER_OUTPOST), "Vanilla pillager outposts keep their independent structure set");
		helper.succeed();
	}

	@GameTest
	public void templatesKeepOriginalUsableDetails(GameTestHelper helper) {
		var level = helper.getLevel();
		for (Variant variant : VARIANTS) {
			var template = level.getStructureTemplateManager().get(variant.id()).orElseThrow();
			var size = template.getSize();
			helper.assertValueEqual(size.getX(), variant.width(), variant.id() + " template width");
			helper.assertValueEqual(size.getZ(), variant.depth(), variant.id() + " template depth");
			var saved = template.save(new CompoundTag());
			helper.assertTrue(saved.getListOrEmpty("entities").isEmpty(), variant.id() + " contains no gallery entities");
			var cells = snapshot(level.registryAccess(), saved);
			assertFoundation(helper, variant, cells);
			assertBunks(helper, variant, cells);
			assertTowerClearance(helper, variant, cells);
		}
		helper.succeed();
	}

	@GameTest(structure = "veldar-test:outpost_placement")
	public void outpostsGeneratePlaceAndReload(GameTestHelper helper) {
		var level = helper.getLevel();
		var registries = level.registryAccess();
		var set = registries.getOrThrow(OUTPOSTS);
		var placement = (RandomSpreadStructurePlacement) set.value().placement();
		var generator = flat(registries, Terrain.DRY, set);
		var noise = randomState(registries);
		var state = generator.createState(registries.lookupOrThrow(Registries.STRUCTURE_SET), noise, SEED);
		var containers = PalettedContainerFactory.create(registries);
		var context = StructurePieceSerializationContext.fromLevel(level);
		Map<Identifier, StructureStart> samples = new HashMap<>();
		Map<Identifier, EnumSet<Rotation>> rotations = new HashMap<>();

		for (int region = -128; region < 128; region++) {
			var candidate = placement.getPotentialStructureChunk(SEED, region * placement.spacing(), 0);
			var chunk = new ProtoChunk(candidate, UpgradeData.EMPTY, LevelHeightAccessor.create(-64, 384), containers, null);
			generator.createStructures(registries, state, level.structureManager(), chunk, level.getStructureTemplateManager(), Level.OVERWORLD);
			helper.assertValueEqual(chunk.getAllStarts().size(), 1, "Exactly one outpost starts on each valid candidate");
			var start = chunk.getAllStarts().values().iterator().next();
			var piece = onlyPiece(helper, start);
			var templateId = ((OutpostStructure) start.getStructure()).templateId();
			var box = piece.getBoundingBox();
			helper.assertValueEqual(box.getCenter().getX(), candidate.getBlockX(9), templateId + " has its center in chunk column X=9");
			helper.assertValueEqual(box.getCenter().getZ(), candidate.getBlockZ(9), templateId + " has its center in chunk column Z=9");
			helper.assertValueEqual(box.minY(), 70, templateId + " rests one block below the level ground surface");
			var variantRotations = rotations.computeIfAbsent(templateId, id -> EnumSet.noneOf(Rotation.class));
			if (variantRotations.add(piece.getRotation())) {
				assertBedPairsShareChunks(helper, templateId, piece);
			}
			samples.putIfAbsent(templateId, start);
			if (samples.size() == VARIANTS.size()
					&& rotations.values().stream().allMatch(seen -> seen.size() == Rotation.values().length)) break;
		}

		helper.assertValueEqual(samples.keySet(), VARIANTS.stream().map(Variant::id).collect(Collectors.toSet()), "All five variants actually start");
		for (Variant variant : VARIANTS) {
			helper.assertValueEqual(rotations.get(variant.id()), EnumSet.allOf(Rotation.class), variant.id() + " was checked in all four rotations");
			var start = samples.get(variant.id());
			var piece = onlyPiece(helper, start);
			var rebuilt = StructureStart.loadStaticStart(context, start.createTag(context, start.getChunkPos()), SEED);
			helper.assertTrue(rebuilt != null && rebuilt.isValid(), variant.id() + " reloads from structure-start NBT");
			var reloaded = onlyPiece(helper, rebuilt);
			helper.assertTrue(rebuilt.getStructure() == start.getStructure(), variant.id() + " keeps its locate ID after reload");
			helper.assertValueEqual(reloaded.getBoundingBox(), piece.getBoundingBox(), variant.id() + " reloads at the same bounds");
			helper.assertValueEqual(reloaded.getRotation(), piece.getRotation(), variant.id() + " keeps rotation after reload");
		}

		placeInFixture(helper, generator, samples.get(Veldar.id("outpost/courtyard")));
		helper.succeed();
	}

	@GameTest
	public void terrainAndDimensionRejectInvalidStarts(GameTestHelper helper) {
		var level = helper.getLevel();
		var registries = level.registryAccess();
		var set = registries.getOrThrow(OUTPOSTS);
		var noise = randomState(registries);
		var height = LevelHeightAccessor.create(-64, 384);
		var containers = PalettedContainerFactory.create(registries);
		var placement = (RandomSpreadStructurePlacement) set.value().placement();
		var candidate = placement.getPotentialStructureChunk(SEED, 0, 0);
		var dry = flat(registries, Terrain.DRY, set);
		var wet = flat(registries, Terrain.WET, set);
		var steep = flat(registries, Terrain.STEEP, set);

		for (var dimension : List.of(Level.NETHER, Level.END)) {
			assertNoStart(helper, dry, noise, new ProtoChunk(candidate, UpgradeData.EMPTY, height, containers, null), dimension);
		}
		for (var generator : List.of(wet, steep)) {
			assertNoStart(helper, generator, noise, new ProtoChunk(candidate, UpgradeData.EMPTY, height, containers, null), Level.OVERWORLD);
		}
		helper.succeed();
	}

	private static void assertNoStart(GameTestHelper helper, FlatLevelSource generator, RandomState noise, ProtoChunk chunk, ResourceKey<Level> dimension) {
		var level = helper.getLevel();
		var registries = level.registryAccess();
		var state = generator.createState(registries.lookupOrThrow(Registries.STRUCTURE_SET), noise, SEED);
		generator.createStructures(registries, state, level.structureManager(), chunk, level.getStructureTemplateManager(), dimension);
		helper.assertTrue(chunk.getAllStarts().isEmpty(), "Unexpected structure start in " + dimension.identifier()
			+ " on " + generator.getBaseHeight(chunk.getPos().getMiddleBlockX(), chunk.getPos().getMiddleBlockZ(), Heightmap.Types.WORLD_SURFACE_WG, chunk, noise));
	}

	private static FlatLevelSource flat(RegistryAccess registries, Terrain terrain, Holder<StructureSet> set) {
		var settings = new FlatLevelGeneratorSettings(Optional.of(HolderSet.direct(set)),
			registries.getOrThrow(Biomes.PLAINS), List.of());
		settings.getLayersInfo().add(new FlatLayerInfo(135, Blocks.STONE));
		settings.getLayersInfo().add(new FlatLayerInfo(1, Blocks.GRASS_BLOCK));
		if (terrain == Terrain.WET) settings.getLayersInfo().add(new FlatLayerInfo(1, Blocks.WATER));
		settings.updateLayers();
		return new FlatLevelSource(settings) {
			@Override
			public int getBaseHeight(int x, int z, Heightmap.Types type, LevelHeightAccessor height, RandomState state) {
				int base = super.getBaseHeight(x, z, type, height, state);
				// Step across every chunk center, so the exact rotated footprint spans both levels.
				return terrain == Terrain.STEEP && Math.floorMod(x, 16) < 8 ? base + OutpostStructure.MAX_RELIEF + 1 : base;
			}
		};
	}

	private static RandomState randomState(RegistryAccess registries) {
		var generator = (NoiseBasedChunkGenerator) WorldPresets.createNormalWorldDimensions(registries).overworld();
		return RandomState.create(registries.lookupOrThrow(Registries.NOISE), SEED, generator.generatorSettings().value());
	}

	private static TemplateStructurePiece onlyPiece(GameTestHelper helper, StructureStart start) {
		helper.assertTrue(start.isValid(), "Expected an accepted outpost start");
		helper.assertValueEqual(start.getPieces().size(), 1, "An outpost has one template piece");
		var piece = (TemplateStructurePiece) start.getPieces().getFirst();
		helper.assertValueEqual(BuiltInRegistries.STRUCTURE_PIECE.getKey(piece.getType()), Veldar.id("outpost"), "Registered outpost piece type");
		return piece;
	}

	private static void assertBedPairsShareChunks(GameTestHelper helper, Identifier id, TemplateStructurePiece piece) {
		var cells = snapshot(helper.getLevel().registryAccess(), piece.template().save(new CompoundTag()));
		for (var entry : cells.entrySet()) {
			var state = entry.getValue().state();
			if (!(state.getBlock() instanceof BedBlock) || state.getValue(BlockStateProperties.BED_PART) != BedPart.HEAD) continue;
			var localHead = entry.getKey();
			var localFoot = localHead.relative(state.getValue(BlockStateProperties.HORIZONTAL_FACING).getOpposite());
			var head = StructureTemplate.calculateRelativePosition(piece.placeSettings(), localHead).offset(piece.templatePosition());
			var foot = StructureTemplate.calculateRelativePosition(piece.placeSettings(), localFoot).offset(piece.templatePosition());
			helper.assertValueEqual(ChunkPos.containing(head), ChunkPos.containing(foot),
				id + " " + piece.getRotation() + " both bed halves must generate in the same chunk at " + head + " and " + foot);
		}
	}

	private static void placeInFixture(GameTestHelper helper, FlatLevelSource generator, StructureStart start) {
		var piece = onlyPiece(helper, start);
		var origin = helper.absolutePos(new BlockPos(1, 4, 1));
		var box = piece.getBoundingBox();
		piece.move(origin.getX() - box.minX(), origin.getY() - box.minY(), origin.getZ() - box.minZ());
		box = piece.getBoundingBox();
		var level = helper.getLevel();
		var shallowGap = origin.offset(2, -1, 2);
		for (var pos : BlockPos.betweenClosed(box.minX(), box.minY() - 1, box.minZ(), box.maxX(), box.minY() - 1, box.maxZ())) {
			if (!pos.equals(shallowGap)) level.setBlock(pos, Blocks.STONE.defaultBlockState(), Block.UPDATE_KNOWN_SHAPE);
		}
		level.setBlock(shallowGap.below(2), Blocks.STONE.defaultBlockState(), Block.UPDATE_KNOWN_SHAPE);
		for (int x = Math.floorDiv(box.minX(), 16); x <= Math.floorDiv(box.maxX(), 16); x++) {
			for (int z = Math.floorDiv(box.minZ(), 16); z <= Math.floorDiv(box.maxZ(), 16); z++) {
				var chunk = new ChunkPos(x, z);
				var bounds = new BoundingBox(chunk.getMinBlockX(), box.minY() - 3, chunk.getMinBlockZ(),
					chunk.getMaxBlockX(), box.maxY(), chunk.getMaxBlockZ());
				start.placeInChunk(level, level.structureManager(), generator, RandomSource.create(SEED), bounds, chunk);
			}
		}

		helper.assertTrue(level.getBlockState(shallowGap).is(Blocks.DIRT)
			&& level.getBlockState(shallowGap.below()).is(Blocks.DIRT), "The foundation fills a two-block gap down to solid ground");
		var feet = StructureTemplate.calculateRelativePosition(piece.placeSettings(), VARIANTS.get(3).towerFeet()).offset(piece.templatePosition());
		for (int dy = 0; dy < 3; dy++) {
			helper.assertTrue(level.getBlockState(feet.above(dy)).isAir(), "Placed tower retains its headroom at " + feet.above(dy));
		}
		int beds = 0;
		int lockers = 0;
		for (var pos : BlockPos.betweenClosed(box.minX(), box.minY(), box.minZ(), box.maxX(), box.maxY(), box.maxZ())) {
			var state = level.getBlockState(pos);
			if (state.getBlock() instanceof BedBlock && state.getValue(BlockStateProperties.BED_PART) == BedPart.HEAD) beds++;
			if (state.is(Blocks.BARREL) && level.getBlockEntity(pos) instanceof BarrelBlockEntity barrel) {
				int occupied = 0;
				for (int slot = 0; slot < barrel.getContainerSize(); slot++) {
					if (!barrel.getItem(slot).isEmpty()) occupied++;
				}
				if (occupied == 3) lockers++;
			}
		}
		helper.assertValueEqual(beds, 6, "Chunk clipping and rotation preserve the six real beds");
		helper.assertValueEqual(lockers, 6, "Chunk clipping and rotation preserve all six inventories");
	}

	private static Map<BlockPos, Cell> snapshot(RegistryAccess registries, CompoundTag saved) {
		var blocks = registries.lookupOrThrow(Registries.BLOCK);
		var palette = saved.getListOrEmpty("palette").stream()
			.map(value -> NbtUtils.readBlockState(blocks, value.asCompound().orElseThrow())).toList();
		Map<BlockPos, Cell> cells = new HashMap<>();
		for (var value : saved.getListOrEmpty("blocks")) {
			var block = value.asCompound().orElseThrow();
			var pos = block.getListOrEmpty("pos");
			cells.put(new BlockPos(pos.getInt(0).orElseThrow(), pos.getInt(1).orElseThrow(), pos.getInt(2).orElseThrow()),
				new Cell(palette.get(block.getInt("state").orElseThrow()), block.getCompoundOrEmpty("nbt")));
		}
		return cells;
	}

	private static void assertFoundation(GameTestHelper helper, Variant variant, Map<BlockPos, Cell> cells) {
		for (int x = 0; x < variant.width(); x++) {
			for (int z = 0; z < variant.depth(); z++) {
				var pos = new BlockPos(x, 0, z);
				helper.assertTrue(stateAt(cells, pos).isCollisionShapeFullBlock(EmptyBlockGetter.INSTANCE, pos),
					variant.id() + " has continuous solid foundations at " + pos);
			}
		}
	}

	private static void assertBunks(GameTestHelper helper, Variant variant, Map<BlockPos, Cell> cells) {
		int heads = 0;
		int feet = 0;
		int lockers = 0;
		for (var entry : cells.entrySet()) {
			var pos = entry.getKey();
			var cell = entry.getValue();
			var state = cell.state();
			helper.assertFalse(state.is(BlockTags.ALL_SIGNS), variant.id() + " has a gallery sign at " + pos);
			if (state.is(Blocks.BARREL) && cell.data().getListOrEmpty("Items").size() == 3) lockers++;
			if (!(state.getBlock() instanceof BedBlock)) continue;
			if (state.getValue(BlockStateProperties.BED_PART) == BedPart.FOOT) {
				feet++;
				continue;
			}
			heads++;
			var facing = state.getValue(BlockStateProperties.HORIZONTAL_FACING);
			helper.assertValueEqual(stateAt(cells, pos.relative(facing.getOpposite())), state.setValue(BlockStateProperties.BED_PART, BedPart.FOOT),
				variant.id() + " has a correctly paired bed at " + pos);
		}
		helper.assertValueEqual(heads, variant.beds(), variant.id() + " expected bed heads");
		helper.assertValueEqual(feet, variant.beds(), variant.id() + " expected bed feet");
		helper.assertValueEqual(lockers, variant.beds(), variant.id() + " has one stocked locker per bed");
	}

	private static void assertTowerClearance(GameTestHelper helper, Variant variant, Map<BlockPos, Cell> cells) {
		var pos = variant.towerFeet();
		if (pos == null) return;
		helper.assertFalse(stateAt(cells, pos.below()).isAir(), variant.id() + " has a tower floor");
		for (int dy = 0; dy < 3; dy++) {
			helper.assertTrue(stateAt(cells, pos.above(dy)).isAir(), variant.id() + " has three blocks of headroom in tower");
		}
		helper.assertFalse(stateAt(cells, pos.above(3)).isAir(), variant.id() + " has a roof over the tower");
	}

	private static BlockState stateAt(Map<BlockPos, Cell> cells, BlockPos pos) {
		var cell = cells.get(pos);
		return cell == null ? Blocks.AIR.defaultBlockState() : cell.state();
	}

	private record Variant(String path, int width, int depth, int beds, BlockPos towerFeet) {
		Identifier id() {
			return Veldar.id("outpost/" + path);
		}

		ResourceKey<Structure> key() {
			return ResourceKey.create(Registries.STRUCTURE, id());
		}
	}

	private record Cell(BlockState state, CompoundTag data) {}

	private enum Terrain { DRY, WET, STEEP }
}
