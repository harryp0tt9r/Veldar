package dev.veldar.block;

import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;

import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;

import dev.veldar.Veldar;

/**
 * The ring of placed blocks (mixin M8, KB 93 §6.1): the last RING positions each player put a block at, so that a block
 * a player placed is not taken for a natural one. The Сердце жилы leaves a placed ore alone and charges nothing for it; the
 * memory counters will skip placed blocks too. Fabric has no event for a block placed by a player, so BlockItemMixin calls
 * placed from BlockItem.placeBlock when it returned true for a ServerPlayer.
 * <p>
 * The lookup spans every player (contains): a block placed by Аня is not pulled by Боря's pickaxe either. A position leaves
 * the ring when a player breaks its block (PlayerBlockBreakEvents.AFTER, in a phase after the default one, so the listeners
 * that ask contains in the same event still see it; the breaks of the block node are breaks too). A position the oldest of a
 * full ring pushes out is forgotten with it. Server memory only: a restart, or the stop of the server, forgets the lot (a
 * decision to review: a placed ore is a natural one again after a restart). Server thread only.
 */
public final class PlacedBlocks {
	// Positions kept per player
	public static final int RING = 256;
	// The phase of AFTER that runs after the default one
	private static final Identifier FORGET = Veldar.id("placed_forget");

	private record Spot(ResourceKey<Level> dimension, long pos) {
	}

	// Each player's positions, the oldest first; and who placed a position last
	private static final Map<UUID, LinkedHashSet<Spot>> RINGS = new HashMap<>();
	private static final Map<Spot, UUID> OWNERS = new HashMap<>();

	private PlacedBlocks() {
	}

	public static void init() {
		PlayerBlockBreakEvents.AFTER.addPhaseOrdering(Event.DEFAULT_PHASE, FORGET);
		PlayerBlockBreakEvents.AFTER.register(FORGET, (level, player, pos, state, blockEntity) -> forget(level, pos));
		ServerLifecycleEvents.SERVER_STOPPED.register(server -> clear());
		ServerLifecycleEvents.SERVER_STARTING.register(server -> clear());
	}

	/** The player placed a block at the position (BlockItemMixin). A position placed again moves to the end of the ring. */
	public static void placed(ServerPlayer player, Level level, BlockPos pos) {
		Spot spot = new Spot(level.dimension(), pos.asLong());
		LinkedHashSet<Spot> ring = RINGS.computeIfAbsent(player.getUUID(), id -> new LinkedHashSet<>());
		ring.remove(spot);
		ring.add(spot);
		OWNERS.put(spot, player.getUUID());
		Iterator<Spot> oldest = ring.iterator();
		while (ring.size() > RING && oldest.hasNext()) {
			Spot out = oldest.next();
			oldest.remove();
			// Only the last to place there owns the lookup: another player's later block stays
			OWNERS.remove(out, player.getUUID());
		}
	}

	/** Whether a player placed the block at this position and it has not been broken since. */
	public static boolean contains(Level level, BlockPos pos) {
		return !OWNERS.isEmpty() && OWNERS.containsKey(new Spot(level.dimension(), pos.asLong()));
	}

	/**
	 * A piston pushes the blocks at these positions one block in the direction (PistonBaseBlockMixin): the mark of each
	 * placed one goes with it, with its owner, so a placed ore stays a placed ore wherever it is pushed. A block that was
	 * not placed stays unmarked. All the old marks leave first and the new ones are set after, so a chain of pushed blocks
	 * does not wipe its own marks.
	 */
	public static void moved(Level level, List<BlockPos> from, Direction direction) {
		if (OWNERS.isEmpty()) return;
		Map<Spot, UUID> carried = new LinkedHashMap<>();
		for (BlockPos pos : from) {
			Spot spot = new Spot(level.dimension(), pos.asLong());
			UUID owner = OWNERS.get(spot);
			if (owner != null) carried.put(spot, owner);
		}
		carried.forEach((spot, owner) -> forget(level, BlockPos.of(spot.pos())));
		carried.forEach((spot, owner) -> {
			Spot next = new Spot(level.dimension(), BlockPos.of(spot.pos()).relative(direction).asLong());
			LinkedHashSet<Spot> ring = RINGS.computeIfAbsent(owner, id -> new LinkedHashSet<>());
			ring.remove(next);
			ring.add(next);
			OWNERS.put(next, owner);
		});
	}

	/** The position leaves the ring: its block was broken. */
	public static void forget(Level level, BlockPos pos) {
		if (OWNERS.isEmpty()) return;
		Spot spot = new Spot(level.dimension(), pos.asLong());
		UUID owner = OWNERS.remove(spot);
		if (owner == null) return;
		LinkedHashSet<Spot> ring = RINGS.get(owner);
		if (ring != null) ring.remove(spot);
	}

	/** Tests only: forgets one player's ring and the lookup entries he owns. */
	public static void release(UUID player) {
		LinkedHashSet<Spot> ring = RINGS.remove(player);
		if (ring == null) return;
		for (Spot spot : ring) OWNERS.remove(spot, player);
	}

	/** How many positions the player's ring holds. */
	public static int size(UUID player) {
		LinkedHashSet<Spot> ring = RINGS.get(player);
		return ring == null ? 0 : ring.size();
	}

	/** How many positions are in the lookup, all players together. */
	public static int total() {
		return OWNERS.size();
	}

	/** Forgets everything: the stop of the server, and tests. */
	public static void clear() {
		RINGS.clear();
		OWNERS.clear();
	}
}
