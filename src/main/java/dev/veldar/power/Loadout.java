package dev.veldar.power;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

import net.minecraft.resources.Identifier;

/**
 * The powers a player has from what is held and worn, resolved once and cached (LoadoutService). Entries are sorted by
 * key (X, Z, NONE), then priority (lower first), then slot (main hand, head, chest, legs, feet); the sort is stable, so
 * grants of one stack keep their table order on a tie.
 */
public record Loadout(List<LoadoutEntry> entries, long builtTick) {
	public static final Comparator<LoadoutEntry> ORDER = Comparator.comparing(LoadoutEntry::key)
		.thenComparingInt(LoadoutEntry::priority)
		.thenComparing(LoadoutEntry::slot);

	public static final Loadout EMPTY = new Loadout(List.of(), 0);

	public Loadout {
		List<LoadoutEntry> sorted = new ArrayList<>(entries);
		sorted.sort(ORDER);
		entries = List.copyOf(sorted);
	}

	public List<LoadoutEntry> entries(PowerKey key) {
		return entries.stream().filter(e -> e.key() == key).toList();
	}

	public List<LoadoutEntry> sounding() {
		return entries.stream().filter(LoadoutEntry::sounding).toList();
	}

	public Optional<LoadoutEntry> find(Identifier power) {
		return entries.stream().filter(e -> e.power().id().equals(power)).findFirst();
	}

	public boolean isEmpty() {
		return entries.isEmpty();
	}
}
