package dev.veldar.block;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.state.BlockState;

/**
 * The seams where later steps close a block to the powers that break blocks through the node (BlockBreaker). A guard answers
 * with the lang key of the reason a block is closed (a Texts.TRENCH_* word), or null when it has nothing against it. Nothing
 * is registered yet: the obelisk of the death grave (0.2.7) registers an ALL guard, since no power breaks an obelisk, and the
 * Оберег zone (0.7) a ZONES guard, since the powers that cut whole columns (Ров, Обкоп, Западня) leave its circle alone and the
 * 3x3 digging does not. The Hearth's circle is checked by Columns itself.
 */
public final class BlockGuards {
	/** ALL: every power that breaks extra blocks (the 3x3 digging included); ZONES: only the ones that cut columns. */
	public enum Scope {
		ALL,
		ZONES
	}

	public interface Guard {
		@Nullable String closed(ServerLevel level, ServerPlayer player, BlockPos pos, BlockState state);
	}

	private record Entry(Scope scope, Guard guard) {
	}

	private static final List<Entry> GUARDS = new CopyOnWriteArrayList<>();

	private BlockGuards() {
	}

	public static void register(Scope scope, Guard guard) {
		GUARDS.add(new Entry(scope, guard));
	}

	/** Tests only: puts the guard back out. */
	public static void unregister(Guard guard) {
		GUARDS.removeIf(entry -> entry.guard == guard);
	}

	/** The reason the block is closed to every power of the node (ALL guards), null when none closes it. */
	public static @Nullable String closedToAll(ServerLevel level, ServerPlayer player, BlockPos pos, BlockState state) {
		return ask(false, level, player, pos, state);
	}

	/** The reason the block is closed to a power that cuts columns (ALL and ZONES guards), null when none closes it. */
	public static @Nullable String closedToColumns(ServerLevel level, ServerPlayer player, BlockPos pos, BlockState state) {
		return ask(true, level, player, pos, state);
	}

	private static @Nullable String ask(boolean zones, ServerLevel level, ServerPlayer player, BlockPos pos, BlockState state) {
		for (Entry entry : GUARDS) {
			if (entry.scope == Scope.ZONES && !zones) continue;
			String key = entry.guard.closed(level, player, pos, state);
			if (key != null) return key;
		}
		return null;
	}
}
