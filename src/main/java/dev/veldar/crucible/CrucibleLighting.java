package dev.veldar.crucible;

import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.chunk.LevelChunk;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents;

public final class CrucibleLighting {
	public static final BooleanProperty RITUAL_LIT = BooleanProperty.create("ritual_lit");

	private CrucibleLighting() {
	}

	public static void init() {
		ServerChunkEvents.CHUNK_LOAD.register((level, chunk, generated) -> {
			// A rite never resumes after its block entities unload. Saved light can outlast an abrupt stop.
			for (BlockPos pos : chunk.getBlockEntitiesPos()) {
				BlockState state = chunk.getBlockState(pos);
				if (isLit(state)) chunk.setBlockState(pos, state.setValue(RITUAL_LIT, false), Block.UPDATE_KNOWN_SHAPE);
			}
		});
	}

	public static void set(ServerLevel level, BlockPos pos, boolean lit) {
		LevelChunk chunk = level.getChunkSource().getChunkNow(SectionPos.blockToSectionCoord(pos.getX()),
			SectionPos.blockToSectionCoord(pos.getZ()));
		if (chunk == null) return;
		BlockState state = chunk.getBlockState(pos);
		if (state.hasProperty(RITUAL_LIT) && isLit(state) != lit) {
			level.setBlock(pos, state.setValue(RITUAL_LIT, lit), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
		}
	}

	public static boolean isLit(BlockState state) {
		return state.getOptionalValue(RITUAL_LIT).orElse(false);
	}
}
