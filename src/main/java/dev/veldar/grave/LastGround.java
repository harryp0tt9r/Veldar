package dev.veldar.grave;

import java.util.HashMap;
import java.util.Map;

import com.mojang.serialization.Codec;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;

import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.fabricmc.fabric.api.entity.event.v1.ServerEntityLevelChangeEvents;

import dev.veldar.Veldar;
import dev.veldar.scheduler.VeldarScheduler;

/**
 * The last solid ground of a player, per dimension (docs/dev/MASTER_POWERS.md «Glue», the void): the cell his feet were in
 * while he stood on something solid, written every 20 ticks and on landing after a change of dimension, kept in a saved
 * player attachment that a new life does not inherit. A void death moves him back there (VoidMove) so that the obelisk stands on
 * ground, and the module's placement ladder uses the same cell when its own search finds no floor.
 * <p>
 * Without a stored cell: the Overworld has its world spawn, the End the cell beside the arrival cell of the platform
 * (100, 50, 0), never on it (every arrival lands there), the Nether nothing but where he arrived (that is stored on landing).
 * Server thread only.
 */
public final class LastGround {
	public static final int PERIOD = 20;
	// Where everything that enters the End by a portal lands (EndPortalBlock: END_SPAWN_POINT), the cell the feet stand in
	public static final BlockPos END_ARRIVAL = new BlockPos(100, 50, 0);
	// The column beside it that the End falls back to: the cell above the first floor under (101, 50, 0), else that cell itself
	public static final BlockPos END_BESIDE = new BlockPos(101, 50, 0);

	// Dimension id -> the cell (BlockPos.asLong). Saved with the player, not copied on death
	public static final AttachmentType<Map<String, Long>> CELLS = AttachmentRegistry.create(Veldar.id("last_ground"),
		builder -> builder.persistent(Codec.unboundedMap(Codec.STRING, Codec.LONG)));

	private LastGround() {
	}

	public static void init() {
		VeldarScheduler.every(PERIOD, "last ground", server -> {
			for (ServerPlayer player : server.getPlayerList().getPlayers()) {
				try {
					remember(player);
				} catch (RuntimeException e) {
					Veldar.LOGGER.error("[Veldar] последняя земля игрока {}: запись не удалась", player.getPlainTextName(), e);
				}
			}
		});
		// Landing after a portal or a /tp: the arrival cell is where he can be put back to
		ServerEntityLevelChangeEvents.AFTER_PLAYER_CHANGE_LEVEL.register((player, origin, destination) -> remember(player));
	}

	/**
	 * Stores the player's cell when he stands on something solid. «On ground» comes about a tick early with the feet a block up
	 * (the Подхват notes it), so the block under the feet is looked at as well.
	 */
	public static boolean remember(ServerPlayer player) {
		if (!player.isAlive() || player.isSpectator() || player.isPassenger() || player.isInWater() || player.isInLava()) return false;
		ServerLevel level = player.level();
		BlockPos cell = player.blockPosition();
		if (!solidUnder(level, cell)) return false;
		return store(player, level, cell);
	}

	/**
	 * True when something solid is under the cell (its top face is a full one). The cell itself may be a carpet or a snow layer
	 * and the like: the module's placement takes the next free column then.
	 */
	static boolean solidUnder(ServerLevel level, BlockPos cell) {
		if (!level.hasChunkAt(cell) || cell.getY() <= level.getMinY() || cell.getY() >= level.getMaxY()) return false;
		BlockPos below = cell.below();
		return level.getBlockState(below).isFaceSturdy(level, below, Direction.UP);
	}

	/** Writes the cell for this dimension (a copy of the map; nothing is written when it is already there). */
	public static boolean store(ServerPlayer player, ServerLevel level, BlockPos cell) {
		String key = level.dimension().identifier().toString();
		long packed = cell.asLong();
		Map<String, Long> now = player.getAttached(CELLS);
		if (now != null && now.get(key) != null && now.get(key) == packed) return false;
		Map<String, Long> next = new HashMap<>(now != null ? now : Map.of());
		next.put(key, packed);
		player.setAttached(CELLS, Map.copyOf(next));
		return true;
	}

	/** The cell stored for this dimension, or null. */
	public static @Nullable BlockPos stored(ServerPlayer player, ServerLevel level) {
		Map<String, Long> cells = player.getAttached(CELLS);
		Long packed = cells == null ? null : cells.get(level.dimension().identifier().toString());
		return packed == null ? null : BlockPos.of(packed);
	}

	/** The stored cell, else the fallback of the dimension, else null: where a void death puts the player and his obelisk. */
	public static @Nullable BlockPos resolve(ServerPlayer player, ServerLevel level) {
		BlockPos stored = stored(player, level);
		return stored != null ? stored : fallback(level);
	}

	/**
	 * Overworld: the world spawn's column, one block above its surface (its chunk is loaded for it, as VoidRescue does for
	 * the item it brings back). End: the cell beside the arrival cell. Any other dimension: none.
	 */
	public static @Nullable BlockPos fallback(ServerLevel level) {
		if (level.dimension() == Level.END) return endBeside(level);
		if (level.dimension() != Level.OVERWORLD) return null;
		MinecraftServer server = level.getServer();
		BlockPos spawn = server.getRespawnData().pos();
		LevelChunk chunk = level.getChunk(SectionPos.blockToSectionCoord(spawn.getX()), SectionPos.blockToSectionCoord(spawn.getZ()));
		int top = chunk.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, spawn.getX() & 15, spawn.getZ() & 15);
		return new BlockPos(spawn.getX(), top + 1, spawn.getZ());
	}

	// The cell above the first solid block under the cell beside the arrival (the platform's floor), looked for in a loaded chunk only
	private static BlockPos endBeside(ServerLevel level) {
		if (!level.hasChunkAt(END_BESIDE)) return END_BESIDE;
		for (int y = END_BESIDE.getY(); y > END_BESIDE.getY() - 6; y--) {
			BlockPos cell = END_BESIDE.atY(y);
			if (solidUnder(level, cell)) return cell;
		}
		return END_BESIDE;
	}

	/**
	 * Whether a column whose lower cell is this one would take the End platform's arrival cell (it never may: every arrival lands
	 * there). The platform's floor lies one or two rows under the cell, so the column is looked at from the floor row to the cell.
	 */
	public static boolean blocksArrival(Identifier world, BlockPos lower) {
		return Level.END.identifier().equals(world) && lower.getX() == END_ARRIVAL.getX() && lower.getZ() == END_ARRIVAL.getZ()
			&& lower.getY() >= END_ARRIVAL.getY() - 2 && lower.getY() <= END_ARRIVAL.getY();
	}

	/** Tests: a player's stored cells forgotten. */
	public static void forget(ServerPlayer player) {
		player.removeAttached(CELLS);
	}
}
