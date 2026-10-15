package dev.veldar.data;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

import net.minecraft.resources.Identifier;

/**
 * The running cooldowns of one player: power id -> end in overworld game time. Immutable; CooldownService keeps one per
 * player UUID in server memory only (A57: never saved, gone when the server stops).
 */
public record CooldownState(Map<Identifier, Long> endGameTime) {
	public static final CooldownState EMPTY = new CooldownState(Map.of());

	public CooldownState {
		endGameTime = Map.copyOf(endGameTime);
	}

	// Ticks left at now, 0 when ready or never started
	public int remaining(Identifier power, long now) {
		Long end = endGameTime.get(power);
		return end == null || end <= now ? 0 : (int) Math.min(Integer.MAX_VALUE, end - now);
	}

	// The power ends at end; expired entries are dropped on the way
	public CooldownState with(Identifier power, long end, long now) {
		Map<Identifier, Long> next = new HashMap<>(pruned(now).endGameTime);
		next.put(power, end);
		return new CooldownState(next);
	}

	public CooldownState pruned(long now) {
		Map<Identifier, Long> next = new HashMap<>();
		endGameTime.forEach((power, end) -> {
			if (end > now) next.put(power, end);
		});
		return next.size() == endGameTime.size() ? this : new CooldownState(next);
	}

	// Power id -> ticks left, for every power still running at now
	public Map<Identifier, Integer> running(long now) {
		Map<Identifier, Integer> out = new LinkedHashMap<>();
		endGameTime.forEach((power, end) -> {
			if (end > now) out.put(power, remaining(power, now));
		});
		return out;
	}

	public boolean isEmpty() {
		return endGameTime.isEmpty();
	}
}
