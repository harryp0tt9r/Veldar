package dev.veldar.outpost;

import java.util.Optional;
import java.util.OptionalInt;
import java.util.function.Predicate;

import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.QuartPos;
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
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.levelgen.structure.StructureType;
import net.minecraft.world.level.levelgen.structure.pieces.StructurePieceType;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplateManager;

import dev.veldar.Veldar;
import dev.veldar.worldgen.TerrainTransition;

public final class OutpostStructure extends Structure {
	public static final int MAX_RELIEF = 4;
	private static final MapCodec<OutpostStructure> CODEC = RecordCodecBuilder.mapCodec(instance -> instance.group(
		settingsCodec(instance),
		Identifier.CODEC.fieldOf("template").forGetter(OutpostStructure::templateId),
		BlockPos.CODEC.fieldOf("entrance").forGetter(outpost -> outpost.entrance)
	).apply(instance, OutpostStructure::new));
	private static final StructureType<OutpostStructure> TYPE = () -> CODEC;
	static final StructurePieceType PIECE = OutpostPiece::new;

	private final Identifier templateId;
	private final BlockPos entrance;

	private OutpostStructure(StructureSettings settings, Identifier templateId, BlockPos entrance) {
		super(settings);
		this.templateId = templateId;
		this.entrance = entrance;
	}

	public static void init() {
		Registry.register(BuiltInRegistries.STRUCTURE_TYPE, Veldar.id("outpost"), TYPE);
		Registry.register(BuiltInRegistries.STRUCTURE_PIECE, Veldar.id("outpost"), PIECE);
	}

	public Identifier templateId() {
		return templateId;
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
		var template = context.structureTemplateManager().get(templateId).orElse(null);
		if (template == null || template.getSize().getY() < 3) {
			return Optional.empty();
		}
		var size = template.getSize();
		BlockPos pivot = new BlockPos(size.getX() / 2, 0, size.getZ() / 2);
		// Local (9, 9) keeps both halves of every bunk in the same chunk in all four rotations.
		BlockPos center = context.chunkPos().getMiddleBlockPosition(0).offset(1, 0, 1);
		BlockPos origin = center.subtract(pivot);
		Rotation rotation = Rotation.getRandom(context.random());
		var settings = OutpostPiece.settings(rotation, pivot);
		BoundingBox footprint = template.getBoundingBox(settings, origin);
		BlockPos approach = StructureTemplate.transform(entrance, Mirror.NONE, rotation, pivot).offset(origin);
		OptionalInt elevation = dryElevation(context, footprint, center);
		if (elevation.isEmpty()) {
			return Optional.empty();
		}
		int ground = elevation.getAsInt();
		int foundation = ground - 1;
		if (context.heightAccessor().isOutsideBuildHeight(foundation - 1)
				|| context.heightAccessor().isOutsideBuildHeight(foundation + size.getY() - 1)) {
			return Optional.empty();
		}
		var transition = TerrainTransition.plan(footprint, ground, (x, z) -> drySurface(context, x, z));
		if (transition.isEmpty() || !isWalkableApproach(context, footprint, approach, rotation, ground, transition.get())) {
			return Optional.empty();
		}
		BlockPos position = origin.atY(foundation);
		return Optional.of(new GenerationStub(center.atY(ground), pieces -> pieces.addPiece(
			new OutpostPiece(context.structureTemplateManager(), templateId, settings, position, transition.get()))));
	}

	private static OptionalInt dryElevation(GenerationContext context, BoundingBox footprint, BlockPos center) {
		int minX = footprint.minX() - 1;
		int maxX = footprint.maxX() + 1;
		int minZ = footprint.minZ() - 1;
		int maxZ = footprint.maxZ() + 1;
		int low = drySurface(context, center.getX(), center.getZ());
		if (low == TerrainTransition.NO_DRY_SURFACE) {
			return OptionalInt.empty();
		}
		int high = low;
		// Reject obvious slopes and coastlines before scanning the full footprint.
		for (int x : new int[] {minX, maxX}) {
			for (int z : new int[] {minZ, maxZ}) {
				int surface = drySurface(context, x, z);
				if (surface == TerrainTransition.NO_DRY_SURFACE) {
					return OptionalInt.empty();
				}
				low = Math.min(low, surface);
				high = Math.max(high, surface);
			}
		}
		if (high - low > MAX_RELIEF) {
			return OptionalInt.empty();
		}
		// Check land relief first. Only flat candidates need the second noise scan for water.
		int[][] surfaces = new int[maxX - minX + 1][maxZ - minZ + 1];
		for (int x = minX; x <= maxX; x++) {
			for (int z = minZ; z <= maxZ; z++) {
				int surface = surface(context, x, z, Heightmap.Types.WORLD_SURFACE_WG);
				surfaces[x - minX][z - minZ] = surface;
				low = Math.min(low, surface);
				high = Math.max(high, surface);
				if (high - low > MAX_RELIEF) {
					return OptionalInt.empty();
				}
			}
		}
		int ground = low + (high - low) / 2;
		if (!isAllowedBiome(context, footprint, ground)) {
			return OptionalInt.empty();
		}
		// The one-block apron must also be dry so water cannot flow into a lowered edge.
		for (int x = minX; x <= maxX; x++) {
			for (int z = minZ; z <= maxZ; z++) {
				if (surfaces[x - minX][z - minZ] != surface(context, x, z, Heightmap.Types.OCEAN_FLOOR_WG)) {
					return OptionalInt.empty();
				}
			}
		}
		return OptionalInt.of(ground);
	}

	private static int drySurface(GenerationContext context, int x, int z) {
		int surface = surface(context, x, z, Heightmap.Types.WORLD_SURFACE_WG);
		int floor = surface(context, x, z, Heightmap.Types.OCEAN_FLOOR_WG);
		return surface == floor ? surface : TerrainTransition.NO_DRY_SURFACE;
	}

	private static int surface(GenerationContext context, int x, int z, Heightmap.Types type) {
		return context.chunkGenerator().getFirstOccupiedHeight(x, z, type, context.heightAccessor(), context.randomState());
	}

	private static boolean isWalkableApproach(GenerationContext context, BoundingBox footprint, BlockPos approach,
			Rotation rotation, int grade, TerrainTransition transition) {
		Direction across = rotation.rotate(Direction.EAST);
		Direction outward = rotation.rotate(Direction.SOUTH);
		for (int width = -1; width <= 1; width++) {
			BlockPos start = approach.relative(across, width);
			int previous = grade;
			for (int step = 0; step < 3; step++) {
				BlockPos pos = start.relative(outward, step);
				int surface = transition.heightAt(footprint, grade, pos.getX(), pos.getZ(),
					(x, z) -> drySurface(context, x, z));
				if (surface == TerrainTransition.NO_DRY_SURFACE || Math.abs(previous - surface) > 1) {
					break;
				}
				if (step == 2) {
					return true;
				}
				previous = surface;
			}
		}
		return false;
	}

	private static boolean isAllowedBiome(GenerationContext context, BoundingBox footprint, int ground) {
		int y = QuartPos.fromBlock(ground);
		for (int x = QuartPos.fromBlock(footprint.minX()); x <= QuartPos.fromBlock(footprint.maxX()); x++) {
			for (int z = QuartPos.fromBlock(footprint.minZ()); z <= QuartPos.fromBlock(footprint.maxZ()); z++) {
				if (!context.validBiome().test(context.biomeResolver().getNoiseBiome(x, y, z))) {
					return false;
				}
			}
		}
		return true;
	}
}
