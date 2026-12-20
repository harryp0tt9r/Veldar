package dev.veldar.power;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import net.minecraft.resources.Identifier;
import net.minecraft.world.item.Item;

import dev.veldar.artifact.ArtifactData;

/**
 * The powers a player has from what is held and worn, resolved once and cached (LoadoutService). Entries are sorted by
 * key (X, Z, H, NONE), then priority (lower first), then slot (main hand, off hand, head, chest, legs, feet); the sort is stable, so
 * grants of one stack keep their table order on a tie. Instances are what the build saw in each slot: the instance of an
 * artifact in its own slot, also of one without grants, and no key for a slot without one, so a slot that gained or lost
 * an artifact since can be told (LoadoutService.verified).
 */
public record Loadout(List<LoadoutEntry> entries, Map<PowerSlot, UUID> instances, long builtTick,
		Map<PowerSlot, HeldArtifact> artifacts) {
	public record HeldArtifact(Item item, ArtifactData data) {
	}

	public static final Comparator<LoadoutEntry> ORDER = Comparator.comparing(LoadoutEntry::key)
		.thenComparingInt(LoadoutEntry::priority)
		.thenComparing(LoadoutEntry::slot);

	public static final Loadout EMPTY = new Loadout(List.of(), Map.of(), 0);

	public Loadout {
		List<LoadoutEntry> sorted = new ArrayList<>(entries);
		sorted.sort(ORDER);
		entries = List.copyOf(sorted);
		instances = Map.copyOf(instances);
		artifacts = Map.copyOf(artifacts);
	}

	public Loadout(List<LoadoutEntry> entries, Map<PowerSlot, UUID> instances, long builtTick) {
		this(entries, instances, builtTick, Map.of());
	}

	// A loadout that saw only the instances of its own entries
	public Loadout(List<LoadoutEntry> entries, long builtTick) {
		this(entries, seen(entries), builtTick);
	}

	private static Map<PowerSlot, UUID> seen(List<LoadoutEntry> entries) {
		Map<PowerSlot, UUID> seen = new EnumMap<>(PowerSlot.class);
		for (LoadoutEntry entry : entries) seen.putIfAbsent(entry.slot(), entry.instance());
		return seen;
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
