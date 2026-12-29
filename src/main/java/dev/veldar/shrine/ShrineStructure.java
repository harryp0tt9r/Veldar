package dev.veldar.shrine;

import java.util.List;
import java.util.Optional;
import java.util.function.Predicate;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import dev.veldar.Veldar;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.structure.BuiltinStructureSets;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.levelgen.structure.StructureType;
import net.minecraft.world.level.levelgen.structure.pieces.StructurePieceType;
import net.minecraft.world.level.levelgen.structure.placement.RandomSpreadStructurePlacement;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplateManager;

public final class ShrineStructure extends Structure {
	private static final int MAX_RELIEF = 4;
	private static final int TILE_SIZE = 16;
	private static final int VILLAGE_CLEARANCE = 4 * TILE_SIZE;
	private static final MapCodec<ShrineStructure> CODEC = RecordCodecBuilder.mapCodec(instance -> instance.group(
		settingsCodec(instance),
		Identifier.CODEC.fieldOf("template").forGetter(shrine -> shrine.template),
		BlockPos.CODEC.fieldOf("size").forGetter(shrine -> shrine.size),
		BlockPos.CODEC.fieldOf("entrance").forGetter(shrine -> shrine.entrance),
		Direction.CODEC.validate(direction -> direction.getAxis().isHorizontal()
			? DataResult.success(direction) : DataResult.error(() -> "Shrine approach must be horizontal")).fieldOf("approach_direction").forGetter(shrine -> shrine.approachDirection),
		Codec.intRange(0, 32).fieldOf("approach_apron").forGetter(shrine -> shrine.approachApron),
		BlockPos.CODEC.fieldOf("starter").forGetter(shrine -> shrine.starter),
		BlockPos.CODEC.fieldOf("boss").forGetter(shrine -> shrine.boss),
		BlockPos.CODEC.fieldOf("reward").forGetter(shrine -> shrine.reward),
		BlockPos.CODEC.fieldOf("gate").forGetter(shrine -> shrine.gate),
		BlockPos.CODEC.fieldOf("port").forGetter(shrine -> shrine.port),
		BlockPos.CODEC.fieldOf("lever_a").forGetter(shrine -> shrine.leverA),
		BlockPos.CODEC.fieldOf("lever_b").forGetter(shrine -> shrine.leverB),
		BlockPos.CODEC.listOf().fieldOf("tiles").forGetter(shrine -> shrine.tiles),
		BlockPos.CODEC.listOf().fieldOf("surface_samples").forGetter(shrine -> shrine.surfaceSamples)
	).apply(instance, ShrineStructure::new));
	private static final StructureType<ShrineStructure> TYPE = () -> CODEC;
	static final StructurePieceType PIECE = ShrinePiece::new;

	private final Identifier template;
	private final BlockPos size;
	private final BlockPos entrance;
	private final Direction approachDirection;
	private final int approachApron;
	private final BlockPos starter;
	private final BlockPos boss;
	private final BlockPos reward;
	private final BlockPos gate;
	private final BlockPos port;
	private final BlockPos leverA;
	private final BlockPos leverB;
	private final List<BlockPos> tiles;
	private final List<BlockPos> surfaceSamples;

	private ShrineStructure(StructureSettings settings, Identifier template, BlockPos size,
			BlockPos entrance, Direction approachDirection, int approachApron, BlockPos starter, BlockPos boss, BlockPos reward, BlockPos gate, BlockPos port,
			BlockPos leverA, BlockPos leverB, List<BlockPos> tiles, List<BlockPos> surfaceSamples) {
		super(settings);
		this.template = template;
		this.size = size;
		this.entrance = entrance;
		this.approachDirection = approachDirection;
		this.approachApron = approachApron;
		this.starter = starter;
		this.boss = boss;
		this.reward = reward;
		this.gate = gate;
		this.port = port;
		this.leverA = leverA;
		this.leverB = leverB;
		this.tiles = List.copyOf(tiles);
		this.surfaceSamples = List.copyOf(surfaceSamples);
	}

	public static void init() {
		Registry.register(BuiltInRegistries.STRUCTURE_TYPE, Veldar.id("shrine"), TYPE);
		Registry.register(BuiltInRegistries.STRUCTURE_PIECE, Veldar.id("shrine"), PIECE);
		ShrineShutter.init();
	}

	@Override
	public StructureType<?> type() {
		return TYPE;
	}

	@Override
	public StructureStart generate(Holder<Structure> structure, ResourceKey<Level> dimension, RegistryAccess registries,
			ChunkGenerator generator, BiomeSource biomes, Climate.Sampler sampler, RandomState randomState,
			StructureTemplateManager templates, long seed, ChunkPos chunk, int references,
			LevelHeightAccessor height, Predicate<Holder<Biome>> validBiome) {
		if (!Level.OVERWORLD.equals(dimension)) {
			return StructureStart.INVALID_START;
		}
		return super.generate(structure, dimension, registries, generator, biomes, sampler, randomState,
			templates, seed, chunk, references, height, validBiome);
	}

	@Override
	protected Optional<GenerationStub> findGenerationPoint(GenerationContext context) {
		if (!context.couldValidBiomeExistOnTopOfChunkCenter()) {
			return Optional.empty();
		}
		Rotation rotation = Rotation.getRandom(context.random());
		for (int direction = 0; direction < 4; direction++) {
			Optional<GenerationStub> placement = fit(context, rotation);
			if (placement.isPresent()) {
				return placement;
			}
			rotation = rotation.getRotated(Rotation.CLOCKWISE_90);
		}
		return Optional.empty();
	}

	private Optional<GenerationStub> fit(GenerationContext context, Rotation rotation) {
		// Rotate the full author map around a chunk-aligned center. Align rotated tiles to writable chunks.
		BlockPos center = context.chunkPos().getWorldPosition();
		BlockPos middle = new BlockPos((size.getX() / 32) * TILE_SIZE, 0, (size.getZ() / 32) * TILE_SIZE);
		BlockPos origin = center.subtract(rotate(middle, rotation)).offset(rotationShift(rotation));
		BlockPos approach = origin.offset(rotate(entrance, rotation));
		int grade = drySurface(context, approach);
		if (grade == Integer.MIN_VALUE) {
			return Optional.empty();
		}
		for (BlockPos sample : surfaceSamples) {
			int ground = drySurface(context, origin.offset(rotate(sample, rotation)));
			if (ground == Integer.MIN_VALUE || Math.abs(grade - ground) > MAX_RELIEF) {
				return Optional.empty();
			}
		}
		if (nearVillageStart(context, origin, rotation, approach)) {
			return Optional.empty();
		}
		Direction outward = rotation.rotate(approachDirection);
		var profile = ShrineApproach.plan(approach.atY(grade).relative(outward, approachApron), outward,
			pos -> drySurface(context, pos));
		if (profile.isEmpty()) {
			return Optional.empty();
		}
		int base = grade - entrance.getY();
		if (context.heightAccessor().isOutsideBuildHeight(base)
				|| context.heightAccessor().isOutsideBuildHeight(base + size.getY() - 1)) {
			return Optional.empty();
		}
		BlockPos start = origin.atY(base);
		var links = new ShrinePiece.Links(
			start.offset(rotate(starter, rotation)), start.offset(rotate(boss, rotation)),
			start.offset(rotate(reward, rotation)), start.offset(rotate(gate, rotation)),
			start.offset(rotate(port, rotation)),
			start.offset(rotate(leverA, rotation)), start.offset(rotate(leverB, rotation)));
		return Optional.of(new GenerationStub(approach.atY(grade + 1), pieces -> {
			for (BlockPos tile : tiles) {
				BlockPos offset = new BlockPos(tile.getX() * TILE_SIZE, 0, tile.getZ() * TILE_SIZE);
				Identifier id = template.withSuffix("/" + tile.getX() + "_" + tile.getZ());
				pieces.addPiece(new ShrinePiece(context.structureTemplateManager(), id,
					rotation, start.offset(rotate(offset, rotation)), grade, links, profile.orElseThrow()));
			}
		}));
	}

	private boolean nearVillageStart(GenerationContext context, BlockPos origin, Rotation rotation, BlockPos approach) {
		var villageSet = context.registryAccess().get(BuiltinStructureSets.VILLAGES).orElse(null);
		if (villageSet == null || !(villageSet.value().placement() instanceof RandomSpreadStructurePlacement placement)) {
			return false;
		}
		int minX = approach.getX();
		int minZ = approach.getZ();
		int maxX = minX;
		int maxZ = minZ;
		// Lower reward galleries can extend far beyond the footprint visible on the surface.
		for (BlockPos sample : surfaceSamples) {
			BlockPos column = origin.offset(rotate(sample, rotation));
			minX = Math.min(minX, column.getX());
			minZ = Math.min(minZ, column.getZ());
			maxX = Math.max(maxX, column.getX());
			maxZ = Math.max(maxZ, column.getZ());
		}
		int spacing = placement.spacing();
		int firstX = Math.floorDiv((minX - VILLAGE_CLEARANCE) >> 4, spacing);
		int firstZ = Math.floorDiv((minZ - VILLAGE_CLEARANCE) >> 4, spacing);
		int lastX = Math.floorDiv((maxX + VILLAGE_CLEARANCE) >> 4, spacing);
		int lastZ = Math.floorDiv((maxZ + VILLAGE_CLEARANCE) >> 4, spacing);
		for (int x = firstX; x <= lastX; x++) {
			for (int z = firstZ; z <= lastZ; z++) {
				ChunkPos candidate = placement.getPotentialStructureChunk(context.seed(), x * spacing, z * spacing);
				int blockX = candidate.getMinBlockX();
				int blockZ = candidate.getMinBlockZ();
				if (blockX < minX - VILLAGE_CLEARANCE || blockX > maxX + VILLAGE_CLEARANCE
						|| blockZ < minZ - VILLAGE_CLEARANCE || blockZ > maxZ + VILLAGE_CLEARANCE) {
					continue;
				}
				for (var entry : villageSet.value().structures()) {
					Structure village = entry.structure().value();
					var villageContext = new GenerationContext(context.registryAccess(), context.chunkGenerator(),
						context.biomeSource(), context.climateSampler(), context.randomState(), context.structureTemplateManager(),
						context.seed(), candidate, context.heightAccessor(), village.biomes()::contains);
					// The vanilla stub validates the start pool and biome without expanding village pieces or loading chunks.
					if (village.findValidGenerationPoint(villageContext).isPresent()) {
						return true;
					}
				}
			}
		}
		return false;
	}

	private static BlockPos rotationShift(Rotation rotation) {
		return switch (rotation) {
			case NONE -> BlockPos.ZERO;
			case CLOCKWISE_90 -> new BlockPos(TILE_SIZE - 1, 0, 0);
			case CLOCKWISE_180 -> new BlockPos(TILE_SIZE - 1, 0, TILE_SIZE - 1);
			case COUNTERCLOCKWISE_90 -> new BlockPos(0, 0, TILE_SIZE - 1);
		};
	}

	static BlockPos rotate(BlockPos pos, Rotation rotation) {
		return StructureTemplate.transform(pos, Mirror.NONE, rotation, BlockPos.ZERO);
	}

	private static int drySurface(GenerationContext context, BlockPos pos) {
		int x = pos.getX();
		int z = pos.getZ();
		int floor = context.chunkGenerator().getFirstOccupiedHeight(x, z,
			Heightmap.Types.OCEAN_FLOOR_WG, context.heightAccessor(), context.randomState());
		int surface = context.chunkGenerator().getFirstOccupiedHeight(x, z,
			Heightmap.Types.WORLD_SURFACE_WG, context.heightAccessor(), context.randomState());
		return surface == floor ? surface : ShrineApproach.WET;
	}
}
