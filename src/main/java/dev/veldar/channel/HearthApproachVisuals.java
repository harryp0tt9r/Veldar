package dev.veldar.channel;

import java.util.Collection;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.SectionPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;

import dev.veldar.hearth.HearthService;
import dev.veldar.item.HearthBlock;
import dev.veldar.item.VeldarBlocks;

/** The model follows the union of live columns. Rendering only touches chunks already present. */
public final class HearthApproachVisuals {
	private static @Nullable GlobalPos shown;

	private HearthApproachVisuals() {
	}

	static void update(MinecraftServer server, Collection<Channel> running) {
		if (shown == null && running.stream().noneMatch(channel -> channel.columnTarget() != null)) return;

		GlobalPos point = HearthService.point(server).orElse(null);
		GlobalPos next = point != null && running.stream().anyMatch(channel -> point.equals(channel.columnTarget())) ? point : null;
		if (shown != null && !shown.equals(next)) set(server, shown, false);
		if (next != null) set(server, next, true);
		shown = next;
	}

	static void reset() {
		shown = null;
	}

	public static void expire(ServerLevel level, BlockPos pos, BlockState state) {
		GlobalPos point = GlobalPos.of(level.dimension(), pos);
		if (!point.equals(shown) || !HearthService.isPoint(level, pos)) {
			level.setBlock(pos, state.setValue(HearthBlock.APPROACHING, false), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
		} else {
			level.scheduleTick(pos, state.getBlock(), 1);
		}
	}

	private static void set(MinecraftServer server, GlobalPos point, boolean active) {
		ServerLevel level = server.getLevel(point.dimension());
		if (level == null) return;
		BlockPos pos = point.pos();
		LevelChunk loaded = level.getChunkSource().getChunkNow(SectionPos.blockToSectionCoord(pos.getX()), SectionPos.blockToSectionCoord(pos.getZ()));
		if (loaded == null) return;
		BlockState state = loaded.getBlockState(pos);
		if (!state.is(VeldarBlocks.LAST_HEARTH)) return;
		if (state.getValue(HearthBlock.APPROACHING) != active) {
			level.setBlock(pos, state.setValue(HearthBlock.APPROACHING, active), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
		}
		// If the chunk unloads before the last traveller leaves, the stored tick clears the visual on its next simulation tick.
		if (active && !level.getBlockTicks().hasScheduledTick(pos, state.getBlock())) level.scheduleTick(pos, state.getBlock(), 1);
	}
}
