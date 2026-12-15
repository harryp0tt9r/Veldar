package dev.veldar.path;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.function.ToIntFunction;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.state.BlockState;

/** Bounded, synchronous search through loaded air that a walking, two-block-tall entity can reach. */
public final class PathCrawler {
	public static final int MAX_NODES = 4000;
	public static final int SEARCHES_PER_TICK = 4;
	private static final int[] STEP_HEIGHTS = {0, 1, -1};
	private static final Map<MinecraftServer, Budget> BUDGETS = new WeakHashMap<>();

	public record Route<T>(List<BlockPos> cells, T target) {
		public int length() {
			return cells.size() - 1;
		}
	}

	public record Search<T>(boolean busy, @Nullable Route<T> route) {
	}

	private record Node(BlockPos cell, @Nullable Node previous, int depth) {
	}

	private static final class Budget {
		int tick;
		int used;
	}

	private PathCrawler() {
	}

	/**
	 * `target` is evaluated at each reachable cell. With no priority function the first match wins.
	 * With a priority function the greatest score wins, with the shortest route breaking ties.
	 */
	public static <T> Search<T> search(ServerLevel level, BlockPos origin, int maxLength,
			Function<BlockPos, @Nullable T> target, @Nullable ToIntFunction<T> priority) {
		return search(level, origin, maxLength, () -> target, priority, found -> false);
	}

	/**
	 * Prepare a target under the same per-tick admission limit as the walk. A null preparation skips the walk.
	 * During the walk, keep the best fallback and stop at the first preferred endpoint.
	 */
	public static <T> Search<T> search(ServerLevel level, BlockPos origin, int maxLength,
			Supplier<@Nullable Function<BlockPos, @Nullable T>> prepare, @Nullable ToIntFunction<T> priority, Predicate<T> complete) {
		if (!admit(level.getServer())) return new Search<>(true, null);
		// Adjacent feet, head and lava checks overlap. Cache only for this synchronous search.
		var blocks = new Long2ObjectOpenHashMap<BlockState>();
		Function<BlockPos, @Nullable BlockState> read = cell -> {
			long key = cell.asLong();
			BlockState state = blocks.get(key);
			if (state != null) return state;
			state = loadedBlock(level, cell);
			if (state != null) blocks.put(key, state);
			return state;
		};
		if (!standable(level, read, origin)) return new Search<>(false, null);
		var target = prepare.get();
		if (target == null) return new Search<>(false, null);

		ArrayDeque<Node> pending = new ArrayDeque<>();
		Set<BlockPos> visited = new HashSet<>();
		Map<BlockPos, Boolean> footing = new HashMap<>();
		Node start = new Node(origin.immutable(), null, 0);
		pending.add(start);
		visited.add(start.cell());
		Node best = null;
		T bestTarget = null;
		int bestPriority = Integer.MIN_VALUE;

		while (!pending.isEmpty()) {
			Node node = pending.remove();
			T found = target.apply(node.cell());
			if (found != null) {
				if (priority == null || complete.test(found)) return new Search<>(false, route(node, found));
				int score = priority.applyAsInt(found);
				if (best == null || score > bestPriority) {
					best = node;
					bestTarget = found;
					bestPriority = score;
				}
			}
			if (node.depth() >= maxLength || visited.size() >= MAX_NODES) continue;
			for (Direction direction : Direction.Plane.HORIZONTAL) {
				BlockPos neighbor = node.cell().relative(direction);
				for (int height : STEP_HEIGHTS) {
					BlockPos next = neighbor.offset(0, height, 0);
					if (visited.size() >= MAX_NODES || visited.contains(next) || !clearsStep(read, node.cell(), next)) continue;
					if (!footing.computeIfAbsent(next, cell -> standable(level, read, cell))) continue;
					visited.add(next);
					pending.add(new Node(next, node, node.depth() + 1));
				}
			}
		}

		return new Search<>(false, best == null ? null : route(best, bestTarget));
	}

	private static boolean admit(MinecraftServer server) {
		Budget budget = BUDGETS.computeIfAbsent(server, unused -> new Budget());
		int now = server.getTickCount();
		if (budget.tick != now) {
			budget.tick = now;
			budget.used = 0;
		}
		if (budget.used >= SEARCHES_PER_TICK) return false;
		budget.used++;
		return true;
	}

	private static <T> Route<T> route(Node node, T target) {
		ArrayList<BlockPos> reverse = new ArrayList<>();
		for (Node part = node; part != null; part = part.previous()) reverse.add(part.cell());
		return new Route<>(List.copyOf(reverse.reversed()), target);
	}

	public static @Nullable BlockState loadedBlock(ServerLevel level, BlockPos cell) {
		if (!level.isInsideBuildHeight(cell.getY())) return null;
		var chunk = level.getChunkSource().getChunkNow(cell.getX() >> 4, cell.getZ() >> 4);
		return chunk == null ? null : chunk.getBlockState(cell);
	}

	public static boolean isAir(ServerLevel level, BlockPos cell) {
		return isAir(cellToRead -> loadedBlock(level, cellToRead), cell);
	}

	private static boolean isAir(Function<BlockPos, @Nullable BlockState> read, BlockPos cell) {
		BlockState state = read.apply(cell);
		return state != null && state.isAir();
	}

	public static boolean standable(ServerLevel level, BlockPos cell) {
		return standable(level, cellToRead -> loadedBlock(level, cellToRead), cell);
	}

	private static boolean standable(ServerLevel level, Function<BlockPos, @Nullable BlockState> read, BlockPos cell) {
		if (!level.getWorldBorder().isWithinBounds(cell)) return false;
		if (!isAir(read, cell) || !isAir(read, cell.above())) return false;
		BlockPos floor = cell.below();
		BlockState support = read.apply(floor);
		// Shape checks against an empty view cannot cross the loaded-chunk boundary.
		if (support == null || !support.isFaceSturdy(EmptyBlockGetter.INSTANCE, floor, Direction.UP)) return false;
		int top = Math.min(cell.getY() + 2, level.getMaxY());
		for (BlockPos around : BlockPos.betweenClosed(cell.getX() - 1, floor.getY(), cell.getZ() - 1,
				cell.getX() + 1, top, cell.getZ() + 1)) {
			BlockState nearby = read.apply(around);
			// A missing neighbor could contain lava. Reject the cell without asking Minecraft to load it.
			if (nearby == null || nearby.getFluidState().is(FluidTags.LAVA)) return false;
		}
		return true;
	}

	public static boolean clearsStep(ServerLevel level, BlockPos from, BlockPos to) {
		return clearsStep(cellToRead -> loadedBlock(level, cellToRead), from, to);
	}

	private static boolean clearsStep(Function<BlockPos, @Nullable BlockState> read, BlockPos from, BlockPos to) {
		int height = to.getY() - from.getY();
		if (height > 0) return isAir(read, from.above(2));
		if (height < 0) return isAir(read, to.above(2));
		return true;
	}
}
