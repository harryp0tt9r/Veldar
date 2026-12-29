package dev.veldar.outpost;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.Identifier;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.ServerLevelAccessor;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.TemplateStructurePiece;
import net.minecraft.world.level.levelgen.structure.pieces.StructurePieceSerializationContext;
import net.minecraft.world.level.levelgen.structure.templatesystem.LiquidSettings;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplateManager;

public final class OutpostPiece extends TemplateStructurePiece {
	private static final int UPDATE_FLAGS = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;

	OutpostPiece(StructureTemplateManager templates, Identifier id, StructurePlaceSettings settings, BlockPos origin) {
		super(OutpostStructure.PIECE, 0, templates, id, id.toString(), settings, origin);
	}

	OutpostPiece(StructurePieceSerializationContext context, CompoundTag tag) {
		super(OutpostStructure.PIECE, tag, context.structureTemplateManager(), id -> settings(
			tag.read("Rotation", Rotation.CODEC).orElse(Rotation.NONE),
			tag.read("Pivot", BlockPos.CODEC).orElse(BlockPos.ZERO)));
	}

	static StructurePlaceSettings settings(Rotation rotation, BlockPos pivot) {
		return new StructurePlaceSettings().setRotation(rotation).setRotationPivot(pivot)
			.setIgnoreEntities(true).setKnownShape(true).setLiquidSettings(LiquidSettings.IGNORE_WATERLOGGING);
	}

	@Override
	protected void addAdditionalSaveData(StructurePieceSerializationContext context, CompoundTag tag) {
		super.addAdditionalSaveData(context, tag);
		tag.store("Rotation", Rotation.CODEC, getRotation());
		tag.store("Pivot", BlockPos.CODEC, placeSettings.getRotationPivot());
	}

	@Override
	public void postProcess(WorldGenLevel level, StructureManager structures, ChunkGenerator generator,
			RandomSource random, BoundingBox writable, ChunkPos chunk, BlockPos reference) {
		// Each chunk uses its own clip box, leaving the saved piece and its settings untouched.
		var settings = placeSettings.copy().setBoundingBox(writable);
		if (template.placeInWorld(level, templatePosition, reference, settings, random, UPDATE_FLAGS)) {
			fillUnderFoundation(level, writable);
		}
	}

	private void fillUnderFoundation(WorldGenLevel level, BoundingBox writable) {
		BoundingBox box = getBoundingBox();
		int start = box.minY() - 1;
		int minY = Math.max(start - OutpostStructure.MAX_RELIEF, writable.minY());
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		for (int x = Math.max(box.minX(), writable.minX()); x <= Math.min(box.maxX(), writable.maxX()); x++) {
			for (int z = Math.max(box.minZ(), writable.minZ()); z <= Math.min(box.maxZ(), writable.maxZ()); z++) {
				for (int y = Math.min(start, writable.maxY()); y >= minY; y--) {
					pos.set(x, y, z);
					if (level.getBlockState(pos).isFaceSturdy(level, pos, Direction.UP)) {
						break;
					}
					level.setBlock(pos, Blocks.DIRT.defaultBlockState(), UPDATE_FLAGS);
				}
			}
		}
	}

	@Override
	protected void handleDataMarker(String marker, BlockPos pos, ServerLevelAccessor level,
			RandomSource random, BoundingBox box) {
		// The supplied templates contain only ordinary blocks and block entities.
	}
}
