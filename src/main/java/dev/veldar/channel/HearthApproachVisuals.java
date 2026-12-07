package dev.veldar.channel;

import java.util.Collection;
import java.util.Objects;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.SectionPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents;

import dev.veldar.hearth.HearthService;
import dev.veldar.item.HearthBlock;
import dev.veldar.item.VeldarBlocks;
import dev.veldar.power.Ambience;

/** The model follows the union of live columns. Rendering only touches chunks already present. */
public final class HearthApproachVisuals {
	private static final int EXPIRY_CHECK = 40;
	private static @Nullable GlobalPos shown;

	private HearthApproachVisuals() {
	}

	static void init() {
		ServerChunkEvents.CHUNK_LOAD.register((level, chunk, generated) -> {
			MinecraftServer server = level.getServer();
			if (server.overworld() == null) return;
			GlobalPos point = HearthService.point(server).orElse(null);
			if (point != null && isInChunk(level, chunk, point) && !Objects.equals(shown, point)) clearSavedGlow(chunk, point.pos());
		});
		ServerChunkEvents.CHUNK_UNLOAD.register((level, chunk) -> {
			GlobalPos point = shown;
			if (point == null || !isInChunk(level, chunk, point)) return;
			clearSavedGlow(chunk, point.pos());
			shown = null;
		});
	}

	private static boolean isInChunk(ServerLevel level, LevelChunk chunk, @Nullable GlobalPos point) {
		return point != null && point.dimension().equals(level.dimension())
			&& chunk.getPos().x() == SectionPos.blockToSectionCoord(point.pos().getX())
			&& chunk.getPos().z() == SectionPos.blockToSectionCoord(point.pos().getZ());
	}

	private static void clearSavedGlow(LevelChunk chunk, BlockPos pos) {
		BlockState state = chunk.getBlockState(pos);
		if (state.is(VeldarBlocks.LAST_HEARTH) && state.getValue(HearthBlock.APPROACHING)) {
			chunk.setBlockState(pos, state.setValue(HearthBlock.APPROACHING, false), Block.UPDATE_KNOWN_SHAPE);
		}
	}

	static void update(MinecraftServer server, Collection<Channel> running) {
		if (shown == null && running.isEmpty()) return;
		GlobalPos next = null;
		for (Channel channel : running) {
			GlobalPos target = channel.columnTarget();
			if (target != null && HearthService.point(server).filter(target::equals).isPresent()) {
				next = target;
				break;
			}
		}
		if (Objects.equals(shown, next)) return;

		if (shown != null) set(server, shown, false);
		shown = next != null && set(server, next, true) ? next : null;
	}

	static void reset() {
		shown = null;
	}

	public static void expire(ServerLevel level, BlockPos pos, BlockState state) {
		GlobalPos point = GlobalPos.of(level.dimension(), pos);
		if (!point.equals(shown) || !HearthService.isPoint(level, pos)) {
			level.setBlock(pos, state.setValue(HearthBlock.APPROACHING, false), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
		} else {
			level.scheduleTick(pos, state.getBlock(), EXPIRY_CHECK);
		}
	}

	private static boolean set(MinecraftServer server, GlobalPos point, boolean active) {
		ServerLevel level = server.getLevel(point.dimension());
		if (level == null) return false;
		BlockPos pos = point.pos();
		LevelChunk loaded = level.getChunkSource().getChunkNow(SectionPos.blockToSectionCoord(pos.getX()), SectionPos.blockToSectionCoord(pos.getZ()));
		if (loaded == null) return false;
		BlockState state = loaded.getBlockState(pos);
		if (!state.is(VeldarBlocks.LAST_HEARTH)) return false;
		if (state.getValue(HearthBlock.APPROACHING) != active) {
			level.setBlock(pos, state.setValue(HearthBlock.APPROACHING, active), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
		}
		// If the chunk unloads before the last traveller leaves, the stored tick clears the visual on its next simulation tick.
		if (active) {
			if (!level.getBlockTicks().hasScheduledTick(pos, state.getBlock())) level.scheduleTick(pos, state.getBlock(), EXPIRY_CHECK);
			Ambience.HEARTH_APPROACH.playAt(level, Vec3.atCenterOf(pos));
		}
		return true;
	}
}
