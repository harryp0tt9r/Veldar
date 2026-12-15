package dev.veldar.serpent;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.state.BlockState;

import dev.veldar.block.Columns;
import dev.veldar.block.PlacedBlocks;
import dev.veldar.item.VeldarTags;
import dev.veldar.path.PathCrawler;

/** Plans the whole passage before issuing the first cut, then validates each step against the live world. */
final class TunnelRoute {
	private static final int MAX_STEPS = 64;
	private static final int DETOUR_STEPS = 12;
	private static final int REJOIN_LOOKAHEAD = 8;
	private static final int BACKTRACK_STEPS = 4;
	private static final int MAX_DETOUR_HISTORIES = 512;
	private static final int[] HEIGHTS = {0, 1, -1};

	private record Node(BlockPos cell, @Nullable Node parent, List<BlockPos> cuts, int depth) {
		boolean cut(BlockPos pos) {
			for (Node node = this; node != null; node = node.parent()) {
				if (node.cuts().contains(pos)) return true;
			}
			return false;
		}

		boolean visits(BlockPos pos) {
			for (Node node = this; node != null; node = node.parent()) {
				if (node.cell().equals(pos)) return true;
			}
			return false;
		}

		boolean floor(BlockPos pos) {
			for (Node node = this; node != null; node = node.parent()) {
				if (node.cell().below().equals(pos)) return true;
			}
			return false;
		}
	}

	/** Cut rock changes the available ground, and every tread adds a floor that subsequent steps must retain. */
	private record ExcavationState(BlockPos cell, Set<BlockPos> excavated, Set<BlockPos> floors) {
		static ExcavationState after(Node tail, Node commonPrefix) {
			Set<BlockPos> excavated = new HashSet<>();
			Set<BlockPos> floors = new HashSet<>();
			for (Node node = tail; node != commonPrefix; node = node.parent()) {
				excavated.addAll(node.cuts());
				floors.add(node.cell().below());
			}
			return new ExcavationState(tail.cell(), excavated, floors);
		}
	}

	private final ServerPlayer player;
	private final ServerLevel level;
	private final BlockPos origin;
	private final BlockPos ore;
	private final Set<BlockPos> refused = new HashSet<>();
	private final Set<BlockPos> floors = new HashSet<>();
	private final List<BlockPos> confirmedPath = new ArrayList<>();
	private final ArrayDeque<BlockPos> passage = new ArrayDeque<>();
	private BlockPos confirmed;
	private int steps;
	private boolean planned;
	private boolean failed;
	private @Nullable Planning planning;

	TunnelRoute(ServerPlayer player, BlockPos origin, BlockPos ore) {
		this.player = player;
		this.level = player.level();
		this.origin = origin;
		this.ore = ore;
		this.confirmed = origin;
		floors.add(origin.below());
		confirmedPath.add(origin);
	}

	BlockPos origin() {
		return origin;
	}

	boolean needsPlan() {
		return !planned;
	}

	boolean failed() {
		return failed;
	}

	boolean arrived() {
		return planned && passage.isEmpty() && atOre(confirmed);
	}

	boolean prefixOpen() {
		BlockPos prior = null;
		for (BlockPos cell : confirmedPath) {
			if (!open(cell) || prior != null && !PathCrawler.clearsStep(level, prior, cell)) return false;
			prior = cell;
		}
		return true;
	}

	void replan() {
		planned = false;
		planning = null;
		passage.clear();
	}

	void avoid(BlockPos block) {
		refused.add(block);
		replan();
	}

	@Nullable List<BlockPos> liveStep() {
		if (passage.isEmpty() || !open(confirmed)) return null;
		return cuts(new Node(confirmed, null, List.of(), steps), passage.getFirst());
	}

	void advance() {
		confirmed = passage.removeFirst();
		floors.add(confirmed.below());
		confirmedPath.add(confirmed);
		steps++;
	}

	int plan(int allowance) {
		if (allowance <= 0) return 0;
		if (planning == null) planning = new Planning(false);
		int used = 0;
		while (used < allowance && !planned && !failed) {
			planning.step();
			used++;
		}
		return used;
	}

	private final class Planning {
		private final List<BlockPos> line = directLine(confirmed);
		private Node tip = new Node(confirmed, null, List.of(), steps);
		private int next;
		private @Nullable Detour detour;
		private final boolean trackExcavation;

		Planning(boolean trackExcavation) {
			this.trackExcavation = trackExcavation;
		}

		void step() {
			if (atOre(tip.cell()) && (tip.parent() != null || open(tip.cell()))) {
				for (Node node = tip; node.parent() != null; node = node.parent()) passage.addFirst(node.cell());
				planned = true;
				return;
			}
			if (!open(confirmed)) {
				failed = true;
				return;
			}
			if (tip.depth() >= MAX_STEPS) {
				retryDetours();
				return;
			}
			if (detour != null) {
				searchDetour();
				return;
			}
			if (next < line.size()) {
				Node direct = extend(tip, line.get(next));
				if (direct != null) {
					tip = direct;
					next++;
					return;
				}
			}
			detour = new Detour(tip, next, 0);
		}

		private void searchDetour() {
			Node node = detour.queue.pollFirst();
			if (node == null) {
				Node earlier = detour.start.parent();
				if (earlier == null || detour.backtracked >= BACKTRACK_STEPS) retryDetours();
				else detour = new Detour(earlier, next, detour.backtracked + 1);
				return;
			}
			int rejoin = line.indexOf(node.cell());
			if (node != detour.start && (atOre(node.cell()) || rejoin >= next && rejoin < next + REJOIN_LOOKAHEAD)) {
				tip = node;
				next = rejoin + 1;
				detour = null;
				return;
			}
			if (node.depth() >= MAX_STEPS || node.depth() - detour.start.depth() >= DETOUR_STEPS) return;
			for (Direction direction : detour.directions) {
				for (int height : HEIGHTS) {
					BlockPos cell = node.cell().relative(direction).offset(0, height, 0);
					if (detour.visited.contains(cell) || trackExcavation && node.visits(cell)) continue;
					Node extension = extend(node, cell);
					if (extension != null && detour.admit(extension)) detour.queue.addLast(extension);
				}
			}
		}

		private void retryDetours() {
			// Most routes need just one visit per cell. If that search fails, allow visits with different excavation
			// histories and keep charging both searches against the same tick and order budgets.
			if (trackExcavation) failed = true;
			else planning = new Planning(true);
		}

		private final class Detour {
			private final ArrayDeque<Node> queue = new ArrayDeque<>();
			private final Set<BlockPos> visited = new HashSet<>();
			private final Set<ExcavationState> histories = new HashSet<>();
			private final List<Direction> directions = new ArrayList<>(4);

			private final Node start;
			private final int backtracked;

			Detour(Node start, int nextLine, int backtracked) {
				this.start = start;
				this.backtracked = backtracked;
				BlockPos through = nextLine < line.size() ? line.get(nextLine) : ore;
				Direction forward = Direction.getNearest(through.getX() - start.cell().getX(), 0,
					through.getZ() - start.cell().getZ(), Direction.NORTH);
				if (forward.getAxis().isHorizontal()) directions.add(forward);
				for (Direction direction : Direction.Plane.HORIZONTAL) {
					if (direction != forward) directions.add(direction);
				}
				for (Node node = tip; node != null; node = node.parent()) visited.add(node.cell());
				queue.add(start);
			}

			boolean admit(Node extension) {
				if (!trackExcavation) return visited.add(extension.cell());
				return histories.size() < MAX_DETOUR_HISTORIES && histories.add(ExcavationState.after(extension, start));
			}
		}
	}

	private @Nullable Node extend(Node from, BlockPos to) {
		var excavation = cuts(from, to);
		return excavation == null ? null : new Node(to, from, excavation, from.depth() + 1);
	}

	/** Face-connected digital line. At an X/Z crossing take the closer grid boundary, then adjust staircase height. */
	private List<BlockPos> directLine(BlockPos start) {
		List<BlockPos> cells = new ArrayList<>();
		int dx = ore.getX() - start.getX();
		int dz = ore.getZ() - start.getZ();
		int x = Math.abs(dx);
		int z = Math.abs(dz);
		int width = x + z;
		int endY = Math.clamp(start.getY(), ore.getY() - 1, ore.getY());
		int dy = endY - start.getY();
		BlockPos cell = start;
		int ix = 0;
		int iz = 0;
		for (int i = 1; i <= width && !atOre(cell); i++) {
			boolean xStep = iz == z || ix < x && (2 * ix + 1) * z <= (2 * iz + 1) * x;
			int y = start.getY() + Math.clamp((int) Math.round((double) dy * i / Math.max(1, width - 1)), -i, i);
			cell = cell.offset(xStep ? Integer.signum(dx) : 0, Math.clamp(y - cell.getY(), -1, 1),
				xStep ? 0 : Integer.signum(dz));
			if (cell.equals(ore) || cell.above().equals(ore)) break;
			cells.add(cell);
			if (xStep) ix++;
			else iz++;
		}
		return cells;
	}

	private boolean atOre(BlockPos feet) {
		return !feet.equals(ore) && !feet.above().equals(ore)
			&& (feet.distManhattan(ore) == 1 || feet.above().distManhattan(ore) == 1);
	}

	private boolean open(BlockPos feet) {
		return available(feet) && available(feet.above()) && support(feet.below())
			&& PathCrawler.isAir(level, feet) && PathCrawler.isAir(level, feet.above());
	}

	private @Nullable List<BlockPos> cuts(Node from, BlockPos to) {
		if (!available(to) || !available(to.above()) || from.cut(to.below()) || !support(to.below())) return null;
		List<BlockPos> cuts = new ArrayList<>(3);
		int dy = to.getY() - from.cell().getY();
		BlockPos clearance = dy > 0 ? from.cell().above(2) : to.above(2);
		if (dy != 0 && !clear(from, to, clearance, cuts)) return null;
		if (!clear(from, to, to.above(), cuts) || !clear(from, to, to, cuts)) return null;
		return cuts;
	}

	private boolean clear(Node from, BlockPos to, BlockPos pos, List<BlockPos> cuts) {
		if (!available(pos) || pos.equals(ore)) return false;
		BlockState state = PathCrawler.loadedBlock(level, pos);
		if (state == null || !state.getFluidState().isEmpty()) return false;
		if (state.isAir() || from.cut(pos)) return true;
		if (pos.equals(to.below()) || floors.contains(pos) || from.floor(pos) || !canCut(pos, state)) return false;
		cuts.add(pos);
		return true;
	}

	private boolean canCut(BlockPos pos, BlockState state) {
		if (refused.contains(pos) || !VeinWindow.NATURAL_WALL.contains(state.getBlock()) || PlacedBlocks.contains(level, pos)
			|| Columns.protectLoaded(level, player, pos, state) != null || state.is(VeldarTags.VEIN_ORES)
			|| state.is(VeldarTags.TRENCH_BUILT) || state.getDestroySpeed(level, pos) < 0) return false;
		for (Direction side : Direction.values()) {
			BlockPos near = pos.relative(side);
			BlockState adjacent = PathCrawler.loadedBlock(level, near);
			if (adjacent == null || side == Direction.UP && adjacent.getBlock() instanceof FallingBlock
				|| !adjacent.getFluidState().isEmpty() || adjacent.hasBlockEntity()
				|| adjacent.is(VeldarTags.TRENCH_BUILT) || PlacedBlocks.contains(level, near)) return false;
		}
		return true;
	}

	private boolean support(BlockPos floor) {
		BlockState state = PathCrawler.loadedBlock(level, floor);
		return state != null && state.getFluidState().isEmpty() && !(state.getBlock() instanceof FallingBlock)
			&& state.isFaceSturdy(EmptyBlockGetter.INSTANCE, floor, Direction.UP) && available(floor);
	}

	private boolean available(BlockPos cell) {
		return Tunnel.inReach(player, origin, cell) && level.getWorldBorder().isWithinBounds(cell);
	}
}
