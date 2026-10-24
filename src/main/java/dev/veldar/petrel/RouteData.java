package dev.veldar.petrel;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.LongStream;

import org.jspecify.annotations.Nullable;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import it.unimi.dsi.fastutil.longs.Long2LongLinkedOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2LongMap;
import it.unimi.dsi.fastutil.objects.ObjectIterator;

import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

import dev.veldar.Veldar;

/**
 * What the leggings of the Буревестник remember (docs/powers/storm_petrel.md «Торная дорога», docs/dev/powers/storm_petrel.md):
 * world data veldar:routes, one server-wide store in the world's data folder, a Route per pair of leggings keyed by the
 * artifact instance UUID. A route is a set of cells, a cell being a dimension and the block position a player stood on
 * (BlockPos.asLong), each with a count of 1 to 7 (the rules cap it at 6) and the game time of its last pass.
 * <p>
 * <b>Counting.</b> A pass gives a cell +1, but only when none was counted in the last passTicks (ten seconds): the walker
 * decides what an «entering» is, the store only keeps the ten-second rule. <b>Decay</b> is lazy: a cell loses one count for
 * every decayTicks since its last pass, worked out when it is read from the stored count and the time, so nothing runs for
 * it and a server that is off ages nothing (the clock is the overworld's game time). A cell whose count reached 0 reads as
 * absent, is replaced by the next pass and is swept out when the store is flushed. <b>The cap</b> is rules.cells() cells per
 * route: past it the cells passed least recently fall out first (a cell passed again moves to the end of its dimension's
 * order, so the front of each order is its oldest). <b>An owner change</b> halves every count once (floor; a cell that
 * reaches 0 drops out): the route remembers the owner it was last used for.
 * <p>
 * <b>Cost.</b> Cells sit in one insertion-ordered primitive map per dimension (Long2LongLinkedOpenHashMap, the value packs the
 * time and the count), so a lookup is two hash reads and the best of the 3x3x3 block round a player is 27 reads with no
 * allocation. The stored data is not touched by a lookup. Writes are batched: a change only notes that something is pending,
 * and flush (every minute and when the server stops) marks the data dirty, so the file is written at the next save and not on
 * every step. Server thread only.
 */
public final class RouteData extends SavedData {
	private static final int FORMAT = 1;
	// A cell's value: the game time of its last pass above three bits of count
	private static final int COUNT_BITS = 3;
	private static final long COUNT_MASK = (1L << COUNT_BITS) - 1;

	/** What one entering of a cell came to: the count the cell has now and whether this pass was counted (the ten-second rule). */
	public record Pass(int count, boolean counted) {
	}

	/** One cell as stored, for tests and tools: its place, its stored count (before decay) and the time of its last pass. */
	public record CellView(ResourceKey<Level> level, long pos, int count, long last) {
	}

	// The stored data of one dimension of one route: the positions and values in order, oldest first
	private record Block(Identifier dimension, long[] positions, long[] values) {
		private static final Codec<long[]> LONGS = Codec.LONG_STREAM.xmap(LongStream::toArray, LongStream::of);
		static final Codec<Block> CODEC = RecordCodecBuilder.create(i -> i.group(
			Identifier.CODEC.fieldOf("dim").forGetter(Block::dimension),
			LONGS.fieldOf("pos").forGetter(Block::positions),
			LONGS.fieldOf("val").forGetter(Block::values)
		).apply(i, Block::new));
	}

	private record Entry(UUID leggings, Optional<UUID> owner, List<Block> blocks) {
		static final Codec<Entry> CODEC = RecordCodecBuilder.create(i -> i.group(
			UUIDUtil.CODEC.fieldOf("id").forGetter(Entry::leggings),
			UUIDUtil.CODEC.optionalFieldOf("owner").forGetter(Entry::owner),
			Block.CODEC.listOf().optionalFieldOf("cells", List.of()).forGetter(Entry::blocks)
		).apply(i, Entry::new));
	}

	public static final Codec<RouteData> CODEC = RecordCodecBuilder.create(i -> i.group(
		Codec.INT.optionalFieldOf("v").forGetter(data -> Optional.of(FORMAT)),
		Entry.CODEC.listOf().optionalFieldOf("routes", List.of()).forGetter(RouteData::entries)
	).apply(i, (version, entries) -> new RouteData(entries)));

	public static final SavedDataType<RouteData> TYPE = new SavedDataType<>(Veldar.id("routes"), RouteData::new, CODEC, null);

	private final Map<UUID, Route> routes = new HashMap<>();
	// Something changed since the data was last marked dirty
	private boolean pending;

	public RouteData() {
	}

	private RouteData(List<Entry> entries) {
		for (Entry entry : entries) {
			Route route = new Route(entry.leggings(), entry.owner());
			for (Block block : entry.blocks()) route.load(ResourceKey.create(Registries.DIMENSION, block.dimension()), block);
			routes.put(entry.leggings(), route);
		}
	}

	// The store of the server's world data, made when asked for (a world with no wearer never writes a file: see peek)
	public static RouteData get(MinecraftServer server) {
		return server.getDataStorage().computeIfAbsent(TYPE);
	}

	// The store if the world has one (loaded from its file when it has), null otherwise: nothing is made
	public static @Nullable RouteData peek(MinecraftServer server) {
		return server.getDataStorage().get(TYPE);
	}

	// ----- Routes

	/**
	 * The route of these leggings for this owner, made when there is none. A route that remembers another owner has every
	 * count halved first (floor, a cell at 0 drops out) and remembers this one: the leggings changed hands. The first sight
	 * of leggings only remembers the owner. now and decayTicks say what the counts are worth at the moment of the change.
	 */
	public Route route(UUID leggings, Optional<UUID> owner, long now, int decayTicks) {
		Route route = routes.get(leggings);
		if (route == null) {
			route = new Route(leggings, owner);
			routes.put(leggings, route);
			return route;
		}
		if (!route.owner.equals(owner)) {
			route.halve(now, decayTicks);
			route.owner = owner;
			pending = true;
		}
		return route;
	}

	// The route of these leggings, null when none is remembered
	public @Nullable Route find(UUID leggings) {
		return routes.get(leggings);
	}

	public int routeCount() {
		return routes.size();
	}

	// A route forgotten at once (tests; nothing in the game ends a route but decay)
	public boolean forget(UUID leggings) {
		boolean removed = routes.remove(leggings) != null;
		if (removed) pending = true;
		return removed;
	}

	// ----- Saving

	// Something changed and the data is not yet marked dirty
	public boolean pending() {
		return pending;
	}

	/**
	 * The batched write: cells that decayed to nothing and routes left empty are swept out, then the data is marked dirty if
	 * anything changed since the last flush (a route that never had a cell is no change). Called every minute and when the
	 * server stops. True when it was marked.
	 */
	public boolean flush(long now, int decayTicks) {
		for (Iterator<Route> routeIt = routes.values().iterator(); routeIt.hasNext();) {
			Route route = routeIt.next();
			if (route.sweep(now, decayTicks) > 0) pending = true;
			// A route with no cells is dropped quietly: one that just lost its last cells was marked by the sweep or the halving, and
			// one that never had any (an idle wearer's) changes nothing in the file
			if (route.size == 0) routeIt.remove();
		}
		if (!pending) return false;
		pending = false;
		setDirty();
		return true;
	}

	private List<Entry> entries() {
		List<Entry> out = new ArrayList<>(routes.size());
		for (Route route : routes.values()) {
			List<Block> blocks = new ArrayList<>(route.cells.size());
			route.cells.forEach((level, map) -> blocks.add(ofMap(level, map)));
			out.add(new Entry(route.id, route.owner, blocks));
		}
		return out;
	}

	// ----- One pair of leggings

	/** The cells of one pair of leggings. Obtained from route; changes mark the data pending. */
	public final class Route {
		private final UUID id;
		private Optional<UUID> owner;
		// One order per dimension, oldest pass first
		private final Map<ResourceKey<Level>, Long2LongLinkedOpenHashMap> cells = new LinkedHashMap<>();
		private int size;

		private Route(UUID id, Optional<UUID> owner) {
			this.id = id;
			this.owner = owner;
		}

		public UUID leggings() {
			return id;
		}

		public Optional<UUID> owner() {
			return owner;
		}

		// How many cells are remembered, expired ones not yet swept included
		public int size() {
			return size;
		}

		/**
		 * An on-foot player entered the cell at pos (BlockPos.asLong) of this dimension at game time now: +1 unless one was
		 * counted in the last rules.passTicks() (the count then stays as it is). The cell moves to the end of its order, and
		 * when the route is over rules.cells() the cells passed longest ago fall out.
		 */
		public Pass pass(ResourceKey<Level> level, long pos, long now, BeatenPathRules rules) {
			Long2LongLinkedOpenHashMap map = cells.computeIfAbsent(level, key -> newMap());
			long packed = map.get(pos);
			int current = effective(packed, now, rules.decayTicks());
			if (current > 0 && now >= lastOf(packed) && now - lastOf(packed) < rules.passTicks()) return new Pass(current, false);
			int next = Math.min(Math.min(rules.countMax(), BeatenPathRules.MAX_COUNT), current + 1);
			if (packed == 0L) size++;
			map.putAndMoveToLast(pos, pack(next, now));
			pending = true;
			while (size > rules.cells()) evictOldest();
			return new Pass(next, true);
		}

		// The count the cell has at game time now, after decay; 0 for a cell nobody passed or that decayed away
		public int count(ResourceKey<Level> level, long pos, long now, int decayTicks) {
			Long2LongLinkedOpenHashMap map = cells.get(level);
			return map == null ? 0 : effective(map.get(pos), now, decayTicks);
		}

		/**
		 * The best count in the 3x3 round the cell (x, z) and one block up and down (y - 1 to y + 1: slopes and stairs put
		 * the walked cell a block off). 27 reads, nothing allocated, nothing changed.
		 */
		public int best(ResourceKey<Level> level, int x, int y, int z, long now, int decayTicks) {
			Long2LongLinkedOpenHashMap map = cells.get(level);
			if (map == null || map.isEmpty()) return 0;
			int best = 0;
			for (int dy = -1; dy <= 1; dy++) {
				for (int dx = -1; dx <= 1; dx++) {
					for (int dz = -1; dz <= 1; dz++) {
						int count = effective(map.get(BlockPos.asLong(x + dx, y + dy, z + dz)), now, decayTicks);
						if (count > best) best = count;
					}
				}
			}
			return best;
		}

		// Every cell as stored, in the order of eviction within a dimension (tests)
		public List<CellView> view() {
			List<CellView> out = new ArrayList<>(size);
			cells.forEach((level, map) -> {
				ObjectIterator<Long2LongMap.Entry> it = map.long2LongEntrySet().fastIterator();
				while (it.hasNext()) {
					Long2LongMap.Entry entry = it.next();
					out.add(new CellView(level, entry.getLongKey(), countOf(entry.getLongValue()), lastOf(entry.getLongValue())));
				}
			});
			return out;
		}

		private void load(ResourceKey<Level> level, Block block) {
			Long2LongLinkedOpenHashMap map = cells.computeIfAbsent(level, key -> newMap());
			int n = Math.min(block.positions().length, block.values().length);
			for (int i = 0; i < n; i++) {
				long value = block.values()[i];
				if (countOf(value) == 0) continue;
				if (map.put(block.positions()[i], value) == 0L) size++;
			}
			if (map.isEmpty()) cells.remove(level);
		}

		// The cell passed longest ago, over every dimension, falls out
		private void evictOldest() {
			ResourceKey<Level> oldest = null;
			long oldestLast = 0L;
			for (Map.Entry<ResourceKey<Level>, Long2LongLinkedOpenHashMap> entry : cells.entrySet()) {
				Long2LongLinkedOpenHashMap map = entry.getValue();
				if (map.isEmpty()) continue;
				long last = lastOf(map.get(map.firstLongKey()));
				if (oldest == null || last < oldestLast) {
					oldest = entry.getKey();
					oldestLast = last;
				}
			}
			if (oldest == null) {
				size = 0;
				return;
			}
			Long2LongLinkedOpenHashMap map = cells.get(oldest);
			map.removeFirstLong();
			size--;
			if (map.isEmpty()) cells.remove(oldest);
		}

		/**
		 * Halves every count (floor), as the leggings changed hands: the decay owed so far is taken first, and the cell keeps
		 * the phase of its decay clock and the true time of its last pass (the stored count keeps the periods already owed on top
		 * of the half, so the next count is lost when it would have been). A cell at 0 drops out.
		 */
		private void halve(long now, int decayTicks) {
			for (Iterator<Map.Entry<ResourceKey<Level>, Long2LongLinkedOpenHashMap>> levels = cells.entrySet().iterator(); levels.hasNext();) {
				Long2LongLinkedOpenHashMap map = levels.next().getValue();
				ObjectIterator<Long2LongMap.Entry> it = map.long2LongEntrySet().fastIterator();
				while (it.hasNext()) {
					Long2LongMap.Entry entry = it.next();
					long packed = entry.getLongValue();
					int half = effective(packed, now, decayTicks) / 2;
					if (half == 0) {
						it.remove();
						size--;
					} else {
						// The periods owed are at most the stored count minus the half, so half + owed never exceeds the old count
						long gone = now - lastOf(packed);
						int owed = gone > 0 ? (int) (gone / decayTicks) : 0;
						entry.setValue(pack(half + owed, lastOf(packed)));
					}
				}
				if (map.isEmpty()) levels.remove();
			}
			pending = true;
		}

		// Drops the cells that decayed to nothing; how many went
		private int sweep(long now, int decayTicks) {
			int removed = 0;
			for (Iterator<Map.Entry<ResourceKey<Level>, Long2LongLinkedOpenHashMap>> levels = cells.entrySet().iterator(); levels.hasNext();) {
				Long2LongLinkedOpenHashMap map = levels.next().getValue();
				ObjectIterator<Long2LongMap.Entry> it = map.long2LongEntrySet().fastIterator();
				while (it.hasNext()) {
					if (effective(it.next().getLongValue(), now, decayTicks) == 0) {
						it.remove();
						size--;
						removed++;
					}
				}
				if (map.isEmpty()) levels.remove();
			}
			return removed;
		}
	}

	// ----- Values

	private static Long2LongLinkedOpenHashMap newMap() {
		Long2LongLinkedOpenHashMap map = new Long2LongLinkedOpenHashMap();
		// 0 is never a stored value (a stored count is at least 1), so it reads as «no such cell»
		map.defaultReturnValue(0L);
		return map;
	}

	private static long pack(int count, long last) {
		return (last << COUNT_BITS) | count;
	}

	private static int countOf(long packed) {
		return (int) (packed & COUNT_MASK);
	}

	private static long lastOf(long packed) {
		return packed >>> COUNT_BITS;
	}

	/**
	 * The count of a stored value at game time now: one less for every decayTicks since the last pass, never below 0. A
	 * clock that did not move or went back loses nothing.
	 */
	static int effective(long packed, long now, int decayTicks) {
		if (packed == 0L) return 0;
		int count = countOf(packed);
		long gone = now - lastOf(packed);
		if (gone < decayTicks) return count;
		long lost = gone / decayTicks;
		return lost >= count ? 0 : count - (int) lost;
	}

	private static Block ofMap(ResourceKey<Level> level, Long2LongLinkedOpenHashMap map) {
		long[] positions = new long[map.size()];
		long[] values = new long[map.size()];
		int i = 0;
		ObjectIterator<Long2LongMap.Entry> it = map.long2LongEntrySet().fastIterator();
		while (it.hasNext()) {
			Long2LongMap.Entry entry = it.next();
			positions[i] = entry.getLongKey();
			values[i] = entry.getLongValue();
			i++;
		}
		return new Block(level.identifier(), positions, values);
	}
}
