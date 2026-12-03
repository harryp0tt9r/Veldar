package dev.veldar.mana;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import net.minecraft.resources.Identifier;

/**
 * The accounting of /veldar mana stats (0.2.14): per player and per power the hundredths of Ether spent (a key press
 * and every drop, less what a cancelled channel gave back), the ticks the passive spent weak, and per player the hundredths a
 * death obelisk drained (its own counter, never part of the spending). Server memory only,
 * cleared when the server stops. Also the wall-clock time of the last «ниже черты» line per power, which throttles that
 * line to once per real hour.
 */
public final class ManaStats {
	private static final Map<UUID, Map<Identifier, Long>> SPENT = new HashMap<>();
	private static final Map<UUID, Map<Identifier, Long>> WEAK_TICKS = new HashMap<>();
	private static final Map<UUID, Map<Identifier, Long>> WEAK_NOTICE = new HashMap<>();
	// Hundredths a place took from the flask (the death obelisk's drain): not a spend, so apart from SPENT
	private static final Map<UUID, Long> DRAINED = new HashMap<>();

	private ManaStats() {
	}

	static void spent(UUID player, Identifier power, long centi) {
		SPENT.computeIfAbsent(player, id -> new HashMap<>()).merge(power, centi, Long::sum);
	}

	// A refund of a channel's price (0.2.13): what was taken at its start is given back, so a cancelled channel counts as nothing spent
	static void refunded(UUID player, Identifier power, long centi) {
		Map<Identifier, Long> mine = SPENT.get(player);
		if (mine != null) mine.computeIfPresent(power, (id, spent) -> Math.max(0L, spent - centi));
	}

	static void drained(UUID player, long centi) {
		DRAINED.merge(player, centi, Long::sum);
	}

	static void weak(UUID player, Identifier power, long ticks) {
		WEAK_TICKS.computeIfAbsent(player, id -> new HashMap<>()).merge(power, ticks, Long::sum);
	}

	// True (and the time recorded) when no line went out for this power within the window, in milliseconds
	static boolean takeWeakNotice(UUID player, Identifier power, long nowMillis, long windowMillis) {
		Map<Identifier, Long> notices = WEAK_NOTICE.computeIfAbsent(player, id -> new HashMap<>());
		Long last = notices.get(power);
		if (last != null && nowMillis >= last && nowMillis - last < windowMillis) return false;
		notices.put(power, nowMillis);
		return true;
	}

	// Hundredths of Ether the player's power took, by key press and by drops
	public static long spentCenti(UUID player, Identifier power) {
		return SPENT.getOrDefault(player, Map.of()).getOrDefault(power, 0L);
	}

	// Hundredths the death obelisk's drain took from the player's flask since the server started (0.2.7); never in spentCenti
	public static long drainedCenti(UUID player) {
		return DRAINED.getOrDefault(player, 0L);
	}

	// Ticks the passive spent below its line (weak)
	public static long weakTicks(UUID player, Identifier power) {
		return WEAK_TICKS.getOrDefault(player, Map.of()).getOrDefault(power, 0L);
	}

	public static Map<Identifier, Long> spentBy(UUID player) {
		return Map.copyOf(SPENT.getOrDefault(player, Map.of()));
	}

	public static Map<Identifier, Long> weakTicksBy(UUID player) {
		return Map.copyOf(WEAK_TICKS.getOrDefault(player, Map.of()));
	}

	// The server stopped (and tests): nothing of this run survives
	public static void clear() {
		SPENT.clear();
		WEAK_TICKS.clear();
		WEAK_NOTICE.clear();
		DRAINED.clear();
	}

	// Tests: one player's accounting forgotten
	public static void forget(UUID player) {
		SPENT.remove(player);
		WEAK_TICKS.remove(player);
		WEAK_NOTICE.remove(player);
		DRAINED.remove(player);
	}
}
