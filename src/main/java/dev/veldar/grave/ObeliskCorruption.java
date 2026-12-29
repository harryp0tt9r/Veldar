package dev.veldar.grave;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.api.event.EventFactory;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;

import eu.pb4.graves.GravesApi;
import eu.pb4.graves.grave.Grave;
import eu.pb4.graves.grave.GraveState;
import eu.pb4.graves.registry.GraveBlockEntity;

import dev.veldar.fx.Mote;
import dev.veldar.block.Columns;
import dev.veldar.hearth.HearthService;
import dev.veldar.hearth.HearthStatus;
import dev.veldar.item.VeldarBlocks;
import dev.veldar.item.VeldarTags;
import dev.veldar.power.table.PowerTables;

public final class ObeliskCorruption {
	public interface ConversionCheck {
		boolean mayConvert(ServerLevel level, Grave grave, BlockPos pos, BlockState original);
	}

	public static final Event<ConversionCheck> MAY_CONVERT = EventFactory.createArrayBacked(ConversionCheck.class,
		checks -> (level, grave, pos, original) -> {
			for (ConversionCheck check : checks) {
				if (!check.mayConvert(level, grave, pos, original)) return false;
			}
			return true;
		});

	private static final int STEP_TICKS = 400;
	private static final int CATCH_UP_STEPS = 45;
	private static final int NEIGHBOR_CHECKS_PER_TICK = 256;
	private static final int SEARCH_SLICE = 32;
	private static final int TOTAL_CONVERSIONS = 400;
	private static final int CONTAINMENT_TICKS = 6000;
	private static final int FLOWER_REACH = 16;
	private static final int SHARED_BUDGET = 64;
	private static final int LAZY_RESTORE = 16;
	private static final int CRUCIBLE_STAIN_TICKS = 1200;
	private static final int CRUCIBLE_STAIN_LIMIT = 3;
	private static final int CRUCIBLE_CLEANSING_REACH = 4;
	private static final List<BlockPos> NEIGHBORS = neighbors();
	private static final Map<ServerLevel, Work> LOADED = new WeakHashMap<>();
	private static @Nullable MinecraftServer server;

	private ObeliskCorruption() {
	}

	private static final class Work {
		final Map<Long, LevelChunk> chunks = new HashMap<>();
		final Map<BlockPos, Long> flowerStart = new HashMap<>();
		final List<Grave> sources = new ArrayList<>();
		final LinkedHashMap<Long, Spread> spreading = new LinkedHashMap<>();
		int budget;
		long budgetTick = Long.MIN_VALUE;
		int lazyStart;
	}

	private static Work work(ServerLevel level) {
		return LOADED.computeIfAbsent(level, key -> new Work());
	}

	static void init() {
		GravesApi.setDefaultRootCheck(ObeliskCorruption::rootCheck);
		GravesApi.OBELISK_TICK.register((grave, level) -> {
			if (grave.isEngine() && (grave.getState() == GraveState.ROOTED || grave.getState() == GraveState.MEMORIAL)) {
				work(level).sources.add(grave);
			}
		});
		GravesApi.REMOVED.register((grave, reason) -> {
			if (server != null && grave.isEngine()) ObeliskCorruptionData.get(server).remove(grave.getId());
		});
		ServerLifecycleEvents.SERVER_STARTING.register(started -> server = started);
		ServerLifecycleEvents.SERVER_STOPPED.register(stopped -> {
			LOADED.clear();
			server = null;
		});
		ServerChunkEvents.CHUNK_LOAD.register((level, chunk, generated) -> {
			if (chunk.getAttached(ObeliskGround.CHUNK) != null) work(level).chunks.put(chunk.getPos().pack(), chunk);
		});
		ServerChunkEvents.CHUNK_UNLOAD.register((level, chunk) -> {
			Work work = work(level);
			work.chunks.remove(chunk.getPos().pack(), chunk);
			ObeliskGround record = chunk.getAttached(ObeliskGround.CHUNK);
			if (record != null) record.flowers().forEach(work.flowerStart::remove);
		});
		ServerTickEvents.END_LEVEL_TICK.register(ObeliskCorruption::tick);
	}

	public static GraveState rootCheck(Grave grave) {
		MinecraftServer running = server;
		if (running == null || !grave.isEngine() || grave.isKillerPlayer()
			|| !grave.getLocation().world().equals(ServerLevel.OVERWORLD.identifier())
			|| grave.getItems().stream().allMatch(entry -> entry.isEmpty())
			|| !enabled(ObeliskCorruptionData.get(running))) return GraveState.OPEN;

		BlockPos pos = grave.getLocation().blockPos();
		var hearth = HearthService.point(running);
		if (hearth.isPresent() && hearth.get().dimension().equals(ServerLevel.OVERWORLD)
			&& pos.distSqr(hearth.get().pos()) <= 48 * 48 && HearthService.status(running) instanceof HearthStatus.Valid) {
			return GraveState.OPEN;
		}
		int owner = 0;
		int dimension = 0;
		for (Grave other : GravesApi.getAllGraves()) {
			if (!other.getLocation().world().equals(grave.getLocation().world()) || other.getState() != GraveState.ROOTED) continue;
			if (pos.distSqr(other.getLocation().blockPos()) <= 24 * 24) return GraveState.OPEN;
			if (other.getOwnerId().equals(grave.getOwnerId())) owner++;
			dimension++;
		}
		return owner < 3 && dimension < 24 ? GraveState.ROOTED : GraveState.OPEN;
	}

	private static List<BlockPos> neighbors() {
		List<BlockPos> neighbors = new ArrayList<>(18);
		for (int x = -1; x <= 1; x++) {
			for (int y = -1; y <= 1; y++) {
				for (int z = -1; z <= 1; z++) {
					int axes = Math.abs(x) + Math.abs(y) + Math.abs(z);
					if (axes > 0 && axes <= 2) neighbors.add(new BlockPos(x, y, z));
				}
			}
		}
		return List.copyOf(neighbors);
	}

	private static @Nullable LevelChunk loaded(ServerLevel level, BlockPos pos) {
		return level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
	}

	public static boolean ticking(ServerLevel level, BlockPos pos) {
		return level.isInsideBuildHeight(pos.getY()) && loaded(level, pos) != null && level.shouldTickBlocksAt(ChunkPos.pack(pos));
	}

	private static ObeliskGround record(LevelChunk chunk) {
		ObeliskGround found = chunk.getAttached(ObeliskGround.CHUNK);
		return found == null ? ObeliskGround.EMPTY : found;
	}

	private static void record(ServerLevel level, LevelChunk chunk, ObeliskGround record) {
		Work work = work(level);
		if (record.ground().isEmpty() && record.flowers().isEmpty()) {
			chunk.removeAttached(ObeliskGround.CHUNK);
			work.chunks.remove(chunk.getPos().pack(), chunk);
		} else {
			chunk.setAttached(ObeliskGround.CHUNK, record);
			work.chunks.put(chunk.getPos().pack(), chunk);
		}
	}

	static void trackFlower(ServerLevel level, BlockPos pos, boolean present) {
		LevelChunk chunk = loaded(level, pos);
		if (chunk == null) return;
		record(level, chunk, record(chunk).withFlower(pos, present));
		if (!present) work(level).flowerStart.remove(pos);
	}

	public static void forgetGround(ServerLevel level, BlockPos pos) {
		LevelChunk chunk = loaded(level, pos);
		if (chunk == null) return;
		ObeliskGround data = record(chunk);
		if (data.ground().stream().anyMatch(cell -> cell.pos().equals(pos))) record(level, chunk, data.withoutCell(pos));
	}

	public static boolean blackened(BlockState state) {
		return BlackenedGround.isBlackened(state);
	}

	private static List<LevelChunk> chunksNear(Work work, BlockPos center, int radius) {
		List<LevelChunk> chunks = new ArrayList<>();
		for (int x = (center.getX() - radius) >> 4; x <= (center.getX() + radius) >> 4; x++) {
			for (int z = (center.getZ() - radius) >> 4; z <= (center.getZ() + radius) >> 4; z++) {
				LevelChunk chunk = work.chunks.get(ChunkPos.pack(x, z));
				if (chunk != null) chunks.add(chunk);
			}
		}
		return chunks;
	}

	private static List<ObeliskGround.Cell> cells(Work work, Grave grave) {
		List<ObeliskGround.Cell> found = new ArrayList<>();
		for (LevelChunk chunk : chunksNear(work, grave.getLocation().blockPos(), 12)) {
			for (ObeliskGround.Cell cell : record(chunk).ground()) {
				if (!cell.fromCrucible() && cell.grave() == grave.getId()) found.add(cell);
			}
		}
		return found;
	}

	public static double distanceSquared(Grave grave, Vec3 point) {
		return Vec3.atCenterOf(grave.getLocation().blockPos()).distanceToSqr(point);
	}

	public static int blackenedCount(ServerLevel level, Grave grave) {
		return cells(work(level), grave).size();
	}

	/** Strongest powered source still associated with blackened ground in loaded chunks. */
	public static int activePowerNear(ServerLevel level, Vec3 point, double radius) {
		if (!enabled(ObeliskCorruptionData.get(level.getServer()))) return 0;
		int power = 0;
		for (Grave grave : GravesApi.getGravesNear(level.dimension().identifier(), point.x, point.y, point.z, radius)) {
			if (!grave.isEngine() || grave.isRemoved() || grave.getState() != GraveState.ROOTED
				|| grave.getPower() <= power || distanceSquared(grave, point) > radius * radius
				|| !ticking(level, grave.getLocation().blockPos()) || blackenedCount(level, grave) == 0) continue;
			power = grave.getPower();
		}
		return power;
	}

	public static int furthest(ServerLevel level, Grave grave) {
		BlockPos base = grave.getLocation().blockPos();
		return cells(work(level), grave).stream().mapToInt(cell ->
			Math.max(Math.abs(cell.pos().getX() - base.getX()), Math.abs(cell.pos().getZ() - base.getZ()))).max().orElse(0);
	}

	public static boolean contained(ServerLevel level, Grave grave) {
		return ObeliskCorruptionData.get(level.getServer()).source(grave.getId()).containedTicks() >= CONTAINMENT_TICKS;
	}

	private static long column(BlockPos pos) {
		return ChunkPos.pack(pos.getX(), pos.getZ());
	}

	public static void fence(ServerLevel level, Grave grave, List<BlockPos> columns) {
		ObeliskCorruptionData data = ObeliskCorruptionData.get(level.getServer());
		var source = data.source(grave.getId());
		Set<Long> added = new LinkedHashSet<>(source.fence());
		for (BlockPos pos : columns) added.add(column(pos));
		data.put(new ObeliskCorruptionData.Source(grave.getId(), source.conversions(), source.containedTicks(), source.worked(), List.copyOf(added)));
	}

	public static void fenceTrench(ServerLevel level, BlockPos line, List<BlockPos> columns, int reach) {
		for (Grave grave : GravesApi.getGravesNear(level.dimension().identifier(), line.getX() + 0.5, line.getY() + 0.5, line.getZ() + 0.5, reach + 4)) {
			if (grave.getState() != GraveState.ROOTED || !grave.isEngine()) continue;
			List<BlockPos> near = columns.stream().filter(pos -> distanceSquared(grave, Vec3.atCenterOf(pos)) <= reach * reach).toList();
			if (!near.isEmpty()) fence(level, grave, near);
		}
	}

	/** Counts edited blocks across the dig job and every corruption job in the same world tick. */
	public static boolean reserveBudget(ServerLevel level, int changes) {
		Work work = work(level);
		long now = level.getGameTime();
		if (work.budgetTick != now) {
			work.budgetTick = now;
			work.budget = SHARED_BUDGET;
		}
		if (work.budget < changes) return false;
		work.budget -= changes;
		return true;
	}

	private static void tick(ServerLevel level) {
		Work work = work(level);
		if (work.sources.isEmpty() && work.chunks.isEmpty() && work.spreading.isEmpty()) return;
		ObeliskCorruptionData data = ObeliskCorruptionData.get(level.getServer());
		boolean enabled = enabled(data);
		for (Grave grave : work.sources) {
			if (!grave.isRemoved() && enabled) process(level, work, data, grave);
		}
		work.sources.clear();
		if (enabled) spread(level, work, data);
		else work.spreading.clear();
		restoreLazy(level, work, enabled);
	}

	private static boolean enabled(ObeliskCorruptionData data) {
		return data.enabled() && PowerTables.server().rules().corruptionEnabled();
	}

	private static void process(ServerLevel level, Work work, ObeliskCorruptionData data, Grave grave) {
		BlockPos base = grave.getLocation().blockPos();
		List<ObeliskGround.Cell> cells = cells(work, grave);
		if (grave.getState() == GraveState.MEMORIAL) {
			cells.sort(Comparator.comparingDouble((ObeliskGround.Cell cell) -> cell.pos().distSqr(base)).reversed());
			for (int i = 0; i < Math.min(4, cells.size()); i++) restore(level, cells.get(i));
			return;
		}
		if (grave.getPower() <= 0) {
			cleanse(level, grave);
			return;
		}
		int radius = radius(grave.getPower());
		cells.stream().filter(cell -> !inRange(base, cell.pos(), radius))
			.max(Comparator.comparingDouble(cell -> cell.pos().distSqr(base))).ifPresent(cell -> restore(level, cell));
		if (!ticking(level, base)) return;
		var source = data.source(grave.getId());
		long now = level.getGameTime();
		if (!workingPlayer(level, base)) {
			pauseSpread(work, data, source, now);
			return;
		}

		List<BlockPos> flowers = flowers(level, work, grave);
		if (!flowers.isEmpty()) {
			pauseSpread(work, data, source, now);
			pulseFlowers(level, work, grave, cells, flowers);
			return;
		}
		if (source.conversions() >= TOTAL_CONVERSIONS || (source.worked() != 0 && now - source.worked() < STEP_TICKS)) return;
		long stepTime = source.worked() == 0 ? now : Math.max(source.worked() + STEP_TICKS, now - (long) (CATCH_UP_STEPS - 1) * STEP_TICKS);
		work.spreading.computeIfAbsent(grave.getId(), id -> new Spread(grave, base, radius, Set.copyOf(source.fence()), cells, stepTime, now));
	}

	private static void pauseSpread(Work work, ObeliskCorruptionData data, ObeliskCorruptionData.Source source, long now) {
		work.spreading.remove(source.id());
		if (source.worked() != 0 && now - source.worked() >= STEP_TICKS) {
			data.put(new ObeliskCorruptionData.Source(source.id(), source.conversions(), source.containedTicks(), now, source.fence()));
		}
	}

	private static boolean workingPlayer(ServerLevel level, BlockPos base) {
		Vec3 center = Vec3.atCenterOf(base);
		for (ServerPlayer player : level.players()) {
			GameType mode = player.gameMode.getGameModeForPlayer();
			if (player.isAlive() && (mode == GameType.SURVIVAL || mode == GameType.ADVENTURE)
				&& player.position().distanceToSqr(center) <= 128 * 128) return true;
		}
		return false;
	}

	private static int radius(int power) {
		return power >= 67 ? 12 : power >= 34 ? 8 : 4;
	}

	private static boolean inRange(BlockPos base, BlockPos pos, int radius) {
		int x = pos.getX() - base.getX();
		int z = pos.getZ() - base.getZ();
		return x * x + z * z <= radius * radius && Math.abs(pos.getY() - base.getY()) <= 4;
	}

	private enum Candidate { BLOCKED, WAITING, AVAILABLE }

	private static Candidate candidate(ServerLevel level, Spread spread, BlockPos pos, Set<Long> fence) {
		if (!inRange(spread.base, pos, spread.radius) || fence.contains(column(pos)) || !level.getWorldBorder().isWithinBounds(pos)
			|| !level.isInsideBuildHeight(pos.getY()) || !level.isInsideBuildHeight(pos.getY() + 1)) return Candidate.BLOCKED;
		if (!ticking(level, pos)) return Candidate.WAITING;
		BlockState original = level.getBlockState(pos);
		if (!(original.is(VeldarTags.BLACKENS_TO_EARTH) || original.is(VeldarTags.BLACKENS_TO_STONE))
			|| original.hasBlockEntity() || !original.getFluidState().isEmpty()) return Candidate.BLOCKED;
		BlockState above = level.getBlockState(pos.above());
		return above.getFluidState().isEmpty() && (above.isAir() || above.canBeReplaced() || above.is(Blocks.SNOW))
			&& !Columns.inHearthZone(level, pos) && MAY_CONVERT.invoker().mayConvert(level, spread.grave, pos, original)
			? Candidate.AVAILABLE : Candidate.BLOCKED;
	}

	private static void spread(ServerLevel level, Work work, ObeliskCorruptionData data) {
		int checks = NEIGHBOR_CHECKS_PER_TICK;
		while (checks > 0 && !work.spreading.isEmpty()) {
			Spread spread = work.spreading.pollFirstEntry().getValue();
			Grave grave = spread.grave;
			if (grave.isRemoved() || grave.getState() != GraveState.ROOTED || grave.getPower() == 0 || !ticking(level, spread.base)
				|| !grave.getLocation().blockPos().equals(spread.base) || !workingPlayer(level, spread.base)) continue;
			checks -= spread.advance(level, Math.min(checks, SEARCH_SLICE));
			if (spread.complete()) finishSpread(level, work, data, spread);
			else work.spreading.putLast(grave.getId(), spread);
		}
	}

	private static void finishSpread(ServerLevel level, Work work, ObeliskCorruptionData data, Spread spread) {
		Grave grave = spread.grave;
		var source = data.source(grave.getId());
		long now = level.getGameTime();
		if (!flowers(level, work, grave).isEmpty()) {
			pauseSpread(work, data, source, now);
			return;
		}
		int conversions = source.conversions();
		int contained = 0;
		if (spread.best != null) {
			if (radius(grave.getPower()) != spread.radius || candidate(level, spread, spread.best, Set.copyOf(source.fence())) != Candidate.AVAILABLE
				|| !spread.originStillBlackened(level) || !convert(level, grave, spread.best)) return;
			conversions++;
		} else if (!spread.waiting) {
			int workingTicks = spread.started - spread.stepTime >= STEP_TICKS ? 20 : STEP_TICKS;
			contained = Math.min(CONTAINMENT_TICKS, source.containedTicks() + workingTicks);
		}
		data.put(new ObeliskCorruptionData.Source(grave.getId(), conversions, contained, spread.stepTime, source.fence()));
	}

	/** Searches the loaded frontier across ticks and keeps only the best candidate. */
	private static final class Spread {
		final Grave grave;
		final BlockPos base;
		final int radius;
		final Set<Long> fence;
		final List<ObeliskGround.Cell> cells;
		final long stepTime;
		final long started;
		int cell = -1;
		int neighbor;
		boolean waiting;
		@Nullable BlockPos best;
		ObeliskGround.@Nullable Cell bestOrigin;
		double bestDistance = Double.POSITIVE_INFINITY;
		long bestRank = Long.MAX_VALUE;

		Spread(Grave grave, BlockPos base, int radius, Set<Long> fence, List<ObeliskGround.Cell> cells, long stepTime, long started) {
			this.grave = grave;
			this.base = base;
			this.radius = radius;
			this.fence = fence;
			this.cells = cells;
			this.stepTime = stepTime;
			this.started = started;
		}

		boolean complete() {
			return cell >= cells.size();
		}

		int advance(ServerLevel level, int budget) {
			int used = 0;
			while (used < budget && !complete()) {
				var converted = cell < 0 ? null : cells.get(cell);
				BlockPos from = converted == null ? base : converted.pos();
				used++;
				if (neighbor == 0 && converted != null && (!ticking(level, from) || !converted.matches(level.getBlockState(from)))) {
					cell++;
					continue;
				}
				BlockPos pos = from.offset(NEIGHBORS.get(neighbor++));
				Candidate state = candidate(level, this, pos, fence);
				if (state == Candidate.WAITING) waiting = true;
				if (state == Candidate.AVAILABLE) consider(pos, converted, level.getSeed() ^ grave.getId());
				if (neighbor == NEIGHBORS.size()) {
					cell++;
					neighbor = 0;
				}
			}
			return used;
		}

		boolean originStillBlackened(ServerLevel level) {
			if (bestOrigin == null) return true;
			LevelChunk chunk = loaded(level, bestOrigin.pos());
			return chunk != null && record(chunk).ground().contains(bestOrigin) && bestOrigin.matches(chunk.getBlockState(bestOrigin.pos()));
		}

		private void consider(BlockPos pos, ObeliskGround.@Nullable Cell origin, long seed) {
			double distance = pos.distSqr(base);
			if (distance > bestDistance) return;
			long rank = RandomSource.create(seed ^ pos.asLong()).nextLong();
			if (distance < bestDistance || rank < bestRank) {
				best = pos;
				bestOrigin = origin;
				bestDistance = distance;
				bestRank = rank;
			}
		}
	}

	/** One short-lived stain on exposed ground. Original states live in the same chunk as the stain. */
	public static boolean stainFromCrucible(ServerLevel level, BlockPos centre, ServerPlayer owner) {
		if (!enabled(ObeliskCorruptionData.get(level.getServer()))) return false;
		int changed = 0;
		long expires = level.getGameTime() + CRUCIBLE_STAIN_TICKS;
		for (BlockPos candidate : BlockPos.withinManhattan(centre.below(), 6)) {
			int dx = candidate.getX() - centre.getX();
			int dz = candidate.getZ() - centre.getZ();
			int distance = dx * dx + dz * dz;
			if (distance < 4 || distance > 16 || Math.abs(candidate.getY() - (centre.getY() - 1)) > 1 || !ticking(level, candidate) || !level.isInsideBuildHeight(candidate.getY() + 1)
					|| !level.getWorldBorder().isWithinBounds(candidate) || !level.mayInteract(owner, candidate)
					|| Columns.inHearthZone(level, candidate) || !level.getBlockState(candidate.above()).isAir()) continue;
			BlockState original = level.getBlockState(candidate);
			if (!original.is(VeldarTags.BLACKENS_TO_EARTH) || original.hasBlockEntity() || !original.getFluidState().isEmpty()) continue;
			if (convert(level, new ObeliskGround.Cell(0, candidate.immutable(), original, false, expires))
					&& ++changed == CRUCIBLE_STAIN_LIMIT) break;
		}
		return changed > 0;
	}

	private static boolean convert(ServerLevel level, Grave grave, BlockPos pos) {
		BlockState source = level.getBlockState(pos);
		return convert(level, new ObeliskGround.Cell(grave.getId(), pos, source, source.is(VeldarTags.BLACKENS_TO_STONE), 0));
	}

	private static boolean convert(ServerLevel level, ObeliskGround.Cell cell) {
		BlockPos pos = cell.pos();
		LevelChunk chunk = loaded(level, pos);
		if (chunk == null || !reserveBudget(level, 1)) return false;
		BlockState source = cell.original();
		ObeliskGround snapshot = record(chunk);
		if (snapshot.ground().stream().anyMatch(existing -> existing.pos().equals(pos) && existing.matches(source))) return false;
		record(level, chunk, snapshot.withCell(cell));
		BlockState black = BlackenedGround.withOriginalSound(cell.stone() ? VeldarBlocks.BLACKENED_STONE : VeldarBlocks.BLACKENED_EARTH, source);
		if (level.setBlock(pos, black, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE)) return true;
		record(level, chunk, snapshot);
		return false;
	}

	private static boolean restore(ServerLevel level, ObeliskGround.Cell cell) {
		LevelChunk chunk = loaded(level, cell.pos());
		if (chunk == null) return false;
		ObeliskGround data = record(chunk);
		if (!data.ground().contains(cell)) return false;
		if (cell.matches(level.getBlockState(cell.pos()))) {
			if (!reserveBudget(level, 1) || !level.setBlock(cell.pos(), cell.original(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE)) return false;
		}
		forgetGround(level, cell.pos());
		return true;
	}

	private static void restoreLazy(ServerLevel level, Work work, boolean enabled) {
		List<LevelChunk> chunks = List.copyOf(work.chunks.values());
		if (chunks.isEmpty()) return;
		int start = Math.floorMod(work.lazyStart++, chunks.size());
		int examined = Math.min(16, chunks.size());
		int restored = 0;
		for (int i = 0; i < examined && restored < LAZY_RESTORE; i++) {
			LevelChunk chunk = chunks.get((start + i) % chunks.size());
			for (ObeliskGround.Cell cell : record(chunk).ground()) {
				if (cell.fromCrucible()) {
					boolean ready = !enabled || level.getGameTime() >= cell.crucibleUntil()
						|| !cell.matches(chunk.getBlockState(cell.pos())) || nearCrucibleCleansingFlower(level, work, cell.pos());
					if (ready && restore(level, cell) && ++restored >= LAZY_RESTORE) break;
					continue;
				}
				Grave grave = GravesApi.getGraveById(cell.grave()).orElse(null);
				if (!enabled || grave == null || grave.isRemoved() || !grave.getLocation().world().equals(level.dimension().identifier())
					|| (grave.getState() == GraveState.MEMORIAL && loaded(level, grave.getLocation().blockPos()) == null)
					|| !inRange(grave.getLocation().blockPos(), cell.pos(), 12)
					|| !cell.matches(chunk.getBlockState(cell.pos()))) {
					if (restore(level, cell) && ++restored >= LAZY_RESTORE) break;
				}
			}
			for (var started : record(chunk).flowerSources().entrySet()) {
				if (restored >= LAZY_RESTORE) break;
				Grave source = GravesApi.getGraveById(started.getValue()).orElse(null);
				if (enabled && source != null && !source.isRemoved() && source.getState() == GraveState.ROOTED && source.getPower() > 0) continue;
				BlockPos flower = started.getKey();
				if (!chunk.getBlockState(flower).is(VeldarBlocks.CLEANSING_FLOWER)) {
					trackFlower(level, flower, false);
				} else if (reserveBudget(level, 1)) {
					wither(level, flower);
					restored++;
				}
			}
		}
	}

	private static boolean nearCrucibleCleansingFlower(ServerLevel level, Work work, BlockPos ground) {
		for (LevelChunk chunk : chunksNear(work, ground, CRUCIBLE_CLEANSING_REACH)) {
			for (BlockPos flower : record(chunk).flowers()) {
				if (flower.distSqr(ground) <= CRUCIBLE_CLEANSING_REACH * CRUCIBLE_CLEANSING_REACH
						&& ticking(level, flower) && chunk.getBlockState(flower).is(VeldarBlocks.CLEANSING_FLOWER)) return true;
			}
		}
		return false;
	}

	private static List<BlockPos> flowers(ServerLevel level, Work work, Grave grave) {
		BlockPos base = grave.getLocation().blockPos();
		List<Grave> roots = GravesApi.getGravesNear(level.dimension().identifier(), base.getX() + 0.5, base.getY() + 0.5, base.getZ() + 0.5, 2 * FLOWER_REACH)
			.stream().filter(other -> other.getState() == GraveState.ROOTED && other.isEngine() && other.getPower() > 0).toList();
		List<BlockPos> found = new ArrayList<>();
		for (LevelChunk chunk : chunksNear(work, base, FLOWER_REACH)) {
			var plants = record(chunk);
			for (BlockPos flower : plants.flowers()) {
				if (flower.distSqr(base) > FLOWER_REACH * FLOWER_REACH || !ticking(level, flower)
					|| !level.getBlockState(flower).is(VeldarBlocks.CLEANSING_FLOWER)) continue;
				Long activeSource = plants.flowerSources().get(flower);
				if (activeSource != null) {
					if (activeSource == grave.getId()) found.add(flower);
					continue;
				}
				Grave assigned = roots.stream().min(Comparator.comparingDouble((Grave root) -> root.getLocation().blockPos().distSqr(flower))
					.thenComparingLong(Grave::getId)).orElse(grave);
				if (assigned == grave) found.add(flower);
			}
		}
		found.sort(Comparator.comparingDouble((BlockPos flower) -> flower.distSqr(base)).thenComparingLong(BlockPos::asLong));
		for (int i = 2; i < found.size(); i++) work.flowerStart.remove(found.get(i));
		return found.subList(0, Math.min(2, found.size()));
	}

	private static void pulseFlowers(ServerLevel level, Work work, Grave grave, List<ObeliskGround.Cell> cells, List<BlockPos> flowers) {
		long now = level.getGameTime();
		for (BlockPos flower : flowers) {
			long due = work.flowerStart.computeIfAbsent(flower, pos -> now + 200);
			if (now < due || !reserveBudget(level, 1)) continue;
			work.flowerStart.put(flower, now + 200);
			BlockState state = level.getBlockState(flower);
			int pulses = state.getValue(CleansingFlower.PULSES) + 1;
			cells.stream().filter(cell -> cell.pos().distSqr(flower) <= 64 && cell.matches(level.getBlockState(cell.pos())))
				.min(Comparator.comparingDouble(cell -> cell.pos().distSqr(flower))).ifPresent(cell -> restore(level, cell));
			int power = grave.getPower() - 1;
			if (pulses == 50 || power == 0) wither(level, flower);
			else {
				level.setBlock(flower, state.setValue(CleansingFlower.PULSES, pulses), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
				LevelChunk chunk = loaded(level, flower);
				if (chunk != null && !record(chunk).flowerSources().containsKey(flower)) {
					record(level, chunk, record(chunk).workingFlower(flower, grave.getId()));
				}
			}
			if (power > 0) {
				grave.setState(GraveState.ROOTED, power);
			} else {
				cleanse(level, grave);
				break;
			}
		}
	}

	private static void wither(ServerLevel level, BlockPos flower) {
		level.setBlock(flower, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
		level.sendParticles(Mote.Shape.ASH.of(0xc7e3d6, 1.1F), flower.getX() + 0.5, flower.getY() + 0.5, flower.getZ() + 0.5, 12, 0.2, 0.25, 0.2, 0.01);
	}

	public static void cleanse(ServerLevel level, Grave grave) {
		grave.setState(GraveState.MEMORIAL, 0);
		BlockPos at = grave.getLocation().blockPos();
		if (loaded(level, at) != null && level.getBlockEntity(at) instanceof GraveBlockEntity entity && entity.getGraveId() == grave.getId()) {
			entity.setGrave(grave);
		}
	}

	public static void stop(MinecraftServer server) {
		ObeliskCorruptionData.get(server).disable();
		for (Grave grave : GravesApi.getAllGraves()) {
			if (grave.getState() == GraveState.ROOTED && grave.isEngine()) cleanse(server.overworld(), grave);
		}
	}
}
