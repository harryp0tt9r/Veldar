package dev.veldar.shrine;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.Identifier;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.ServerLevelAccessor;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.TemplateStructurePiece;
import net.minecraft.world.level.levelgen.structure.pieces.StructurePieceSerializationContext;
import net.minecraft.world.level.levelgen.structure.templatesystem.BlockIgnoreProcessor;
import net.minecraft.world.level.levelgen.structure.templatesystem.LiquidSettings;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplateManager;

final class ShrinePiece extends TemplateStructurePiece {
	private static final int UPDATE_FLAGS = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
	private static final int MAX_GRADE = 5;
	private final int grade;
	private final Links links;
	private final Map<BlockPos, BlockPos> approach;

	ShrinePiece(StructureTemplateManager templates, Identifier id, Rotation rotation, BlockPos origin, int grade, Links links, List<BlockPos> approach) {
		super(ShrineStructure.PIECE, 0, templates, id, id.toString(), settings(rotation), origin);
		this.grade = grade;
		this.links = links;
		this.approach = approachColumns(approach);
	}

	ShrinePiece(StructurePieceSerializationContext context, CompoundTag tag) {
		super(ShrineStructure.PIECE, tag, context.structureTemplateManager(),
			id -> settings(tag.read("Rotation", Rotation.CODEC).orElse(Rotation.NONE)));
		this.grade = tag.getIntOr("Grade", templatePosition.getY());
		this.links = tag.read("Links", Links.CODEC).orElseThrow();
		this.approach = approachColumns(tag.read("Approach", BlockPos.CODEC.listOf()).orElse(List.of()));
	}

	private Map<BlockPos, BlockPos> approachColumns(List<BlockPos> profile) {
		return profile.stream().filter(getBoundingBox()::isInside)
			.collect(Collectors.toUnmodifiableMap(pos -> pos.atY(0), pos -> pos));
	}

	private static StructurePlaceSettings settings(Rotation rotation) {
		return new StructurePlaceSettings().setRotation(rotation).setKnownShape(true).setIgnoreEntities(false)
			.setLiquidSettings(LiquidSettings.IGNORE_WATERLOGGING).addProcessor(BlockIgnoreProcessor.STRUCTURE_BLOCK);
	}

	@Override
	protected void addAdditionalSaveData(StructurePieceSerializationContext context, CompoundTag tag) {
		super.addAdditionalSaveData(context, tag);
		tag.store("Rotation", Rotation.CODEC, getRotation());
		tag.putInt("Grade", grade);
		tag.store("Links", Links.CODEC, links);
		tag.store("Approach", BlockPos.CODEC.listOf(), List.copyOf(approach.values()));
	}

	@Override
	public void postProcess(WorldGenLevel level, StructureManager structures, ChunkGenerator generator,
			RandomSource random, BoundingBox writable, ChunkPos chunk, BlockPos reference) {
		var placement = placeSettings.copy().setBoundingBox(writable);
		for (var marker : template.filterBlocks(templatePosition, placement, Blocks.STRUCTURE_BLOCK)) {
			var column = marker.pos();
			if (!approach.containsKey(column.atY(0))) {
				blendColumn(level, generator, column, column.getY() - templatePosition.getY());
			}
		}
		for (BlockPos target : approach.values()) {
			if (writable.isInside(target)) {
				shapeColumn(level, target.getX(), target.getZ(), naturalGround(level, generator, target), target.getY());
			}
		}
		template.placeInWorld(level, templatePosition, reference, placement, random, UPDATE_FLAGS);
		if (writable.isInside(links.starter()) && getBoundingBox().isInside(links.starter())) {
			ShrineTrials.linkSite(level.getChunk(links.starter()), links.starter(), links.boss(), links.reward(), master(level));
		}
		if (writable.isInside(links.reward()) && getBoundingBox().isInside(links.reward())) {
			ShrineVault.place(level, links.reward(), master(level), false);
		}
		BlockPos controller = links.port().below();
		if (writable.isInside(controller) && getBoundingBox().isInside(controller)) {
			ShrineShutter.place(level, controller, links);
		}
	}

	private Identifier master(WorldGenLevel level) {
		return ShrineMasters.select(level.getLevel(), links.starter(), links.boss()).id();
	}

	private void blendColumn(WorldGenLevel level, ChunkGenerator generator, BlockPos mark, int distance) {
		int ground = naturalGround(level, generator, mark);
		var randomState = level.getLevel().getChunkSource().randomState();
		int surface = generator.getFirstOccupiedHeight(mark.getX(), mark.getZ(), Heightmap.Types.WORLD_SURFACE_WG, level, randomState);
		if (surface != ground || Math.abs(ground - grade) > MAX_GRADE) {
			return;
		}
		int target = Math.clamp(ground, grade - distance, grade + distance);
		shapeColumn(level, mark.getX(), mark.getZ(), ground, target);
	}

	private static int naturalGround(WorldGenLevel level, ChunkGenerator generator, BlockPos column) {
		return generator.getFirstOccupiedHeight(column.getX(), column.getZ(), Heightmap.Types.OCEAN_FLOOR_WG,
			level, level.getLevel().getChunkSource().randomState());
	}

	static void shapeColumn(LevelAccessor level, int x, int z, int ground, int target) {
		if (target == ground) {
			return;
		}
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		for (int y = ground + 1; y <= target; y++) {
			level.setBlock(pos.set(x, y, z), y == target ? sod(x, z) : Blocks.DIRT.defaultBlockState(), UPDATE_FLAGS);
		}
		if (target < ground) {
			for (int y = target + 1; y <= ground + 2; y++) {
				level.setBlock(pos.set(x, y, z), Blocks.AIR.defaultBlockState(), UPDATE_FLAGS);
			}
			level.setBlock(pos.set(x, target, z), sod(x, z), UPDATE_FLAGS);
		}
	}

	private static BlockState sod(int x, int z) {
		return Math.floorMod(31 * x ^ 17 * z, 7) == 0 ? Blocks.COARSE_DIRT.defaultBlockState() : Blocks.GRASS_BLOCK.defaultBlockState();
	}

	@Override
	protected void handleDataMarker(String marker, BlockPos pos, ServerLevelAccessor level, RandomSource random, BoundingBox box) {
	}

	record Links(BlockPos starter, BlockPos boss, BlockPos reward, BlockPos gate, BlockPos port, BlockPos leverA, BlockPos leverB) {
		static final Codec<Links> CODEC = RecordCodecBuilder.create(instance -> instance.group(
			BlockPos.CODEC.fieldOf("starter").forGetter(Links::starter),
			BlockPos.CODEC.fieldOf("boss").forGetter(Links::boss),
			BlockPos.CODEC.fieldOf("reward").forGetter(Links::reward),
			BlockPos.CODEC.fieldOf("gate").forGetter(Links::gate),
			BlockPos.CODEC.fieldOf("port").forGetter(Links::port),
			BlockPos.CODEC.fieldOf("lever_a").forGetter(Links::leverA),
			BlockPos.CODEC.fieldOf("lever_b").forGetter(Links::leverB)
		).apply(instance, Links::new));
	}
}
