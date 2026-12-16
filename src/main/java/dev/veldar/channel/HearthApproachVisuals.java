package dev.veldar.channel;

import java.util.Collection;
import java.util.HashSet;
import java.util.Set;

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
	private static final Set<GlobalPos> SHOWN = new HashSet<>();

	private HearthApproachVisuals() {
	}

	static void init() {
		ServerChunkEvents.CHUNK_LOAD.register((level, chunk, generated) -> {
			MinecraftServer server = level.getServer();
			if (server.overworld() == null) return;
			GlobalPos point = HearthService.point(server).orElse(null);
			if (point != null && isInChunk(level, chunk, point) && !SHOWN.contains(point)) clearSavedGlow(chunk, point.pos());
		});
		ServerChunkEvents.CHUNK_UNLOAD.register((level, chunk) -> {
			SHOWN.removeIf(point -> {
				if (!isInChunk(level, chunk, point)) return false;
				clearSavedGlow(chunk, point.pos());
				return true;
			});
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
		if (SHOWN.isEmpty() && running.isEmpty()) return;
		Set<GlobalPos> next = new HashSet<>();
		for (Channel channel : running) {
			GlobalPos target = channel.columnTarget();
			if (target != null && (HearthService.point(server).filter(target::equals).isPresent()
					|| dev.veldar.data.HearthData.get(server).personal(channel.player().getUUID())
						.filter(b -> b.point().equals(target)).isPresent())) next.add(target);
		}
		SHOWN.removeIf(point -> {
			if (next.contains(point)) return false;
			set(server, point, false);
			return true;
		});
		for (GlobalPos point : next) if (!SHOWN.contains(point) && set(server, point, true)) SHOWN.add(point);
	}

	static void reset() {
		SHOWN.clear();
	}

	public static void expire(ServerLevel level, BlockPos pos, BlockState state) {
		GlobalPos point = GlobalPos.of(level.dimension(), pos);
		if (!SHOWN.contains(point)) {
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
