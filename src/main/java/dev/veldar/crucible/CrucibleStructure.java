package dev.veldar.crucible;

import java.util.ArrayList;
import java.util.List;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;

import dev.veldar.item.VeldarBlocks;

public final class CrucibleStructure {
	private CrucibleStructure() {
	}

	public static List<PedestalBlockEntity> findPedestals(ServerLevel level, BlockPos center, CrucibleLayout layout) {
		List<PedestalBlockEntity> result = new ArrayList<>(layout.pedestals().size());
		for (BlockPos offset : layout.pedestals()) {
			if (!(loadedEntity(level, center.offset(offset)) instanceof PedestalBlockEntity pedestal)
				|| !pedestal.getBlockState().is(VeldarBlocks.PEDESTAL)) return List.of();
			result.add(pedestal);
		}
		return List.copyOf(result);
	}

	public static int stabilizerMask(ServerLevel level, BlockPos center) {
		int mask = 0;
		var corners = CrucibleLayout.LARGE.corners();
		for (int i = 0; i < corners.size(); i++) {
			BlockPos pos = center.offset(corners.get(i));
			LevelChunk chunk = loadedChunk(level, pos);
			if (chunk == null) return -1;
			if (chunk.getBlockState(pos).is(VeldarBlocks.CRUCIBLE_STABILIZER)) mask |= 1 << i;
		}
		return mask;
	}

	public static @Nullable BlockEntity loadedEntity(ServerLevel level, BlockPos pos) {
		LevelChunk chunk = loadedChunk(level, pos);
		if (chunk == null) return null;
		BlockEntity entity = chunk.getBlockEntity(pos, LevelChunk.EntityCreationType.CHECK);
		return entity != null && !entity.isRemoved() ? entity : null;
	}

	private static @Nullable LevelChunk loadedChunk(ServerLevel level, BlockPos pos) {
		return level.getChunkSource().getChunkNow(SectionPos.blockToSectionCoord(pos.getX()),
			SectionPos.blockToSectionCoord(pos.getZ()));
	}
}
