package dev.veldar.memory;

import java.util.EnumMap;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponentGetter;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import dev.veldar.Veldar;
import dev.veldar.artifact.ArtifactData;
import dev.veldar.artifact.ArtifactGroup;
import dev.veldar.artifact.ArtifactMemory;
import dev.veldar.item.VeldarComponents;

/**
 * Which memory definition applies to a stack. Masters known to the table use their own definitions (Skript memory);
 * player artifacts and masters with an unknown id use the group defaults (placeholders until 0.2/0.3).
 */
public final class MemoryRules {
	private static final Map<ArtifactGroup, MemoryDef> GROUP_DEFAULTS = new EnumMap<>(ArtifactGroup.class);
	private static final Map<Identifier, MemoryDef> MASTERS = new HashMap<>();

	static {
		group(ArtifactGroup.WEAPON, MemoryCounter.KILLS, 50, 500, 2500);
		group(ArtifactGroup.TOOL, MemoryCounter.BLOCKS_MINED, 500, 5000, 25000);
		group(ArtifactGroup.ARMOR, MemoryCounter.HITS_TAKEN, 100, 1000, 5000);
		group(ArtifactGroup.SPECIAL, MemoryCounter.USES, 10, 100, 500);

		// Skript memory of the 10 masters: counter and thresholds; unit and tier lines are per master
		master("iron_heart", MemoryCounter.HITS_TAKEN, 100, 1000, 5000);
		master("night_hag", MemoryCounter.MINUTES_WORN, 60, 600, 3000);
		master("storm_petrel", MemoryCounter.MINUTES_TRAVELLED, 60, 600, 3000);
		master("starfall", MemoryCounter.FALLS_ABSORBED, 25, 250, 1000);
		master("dry_wind", MemoryCounter.KILLS, 50, 500, 2500);
		master("snake_tongue", MemoryCounter.ARROWS_LANDED, 50, 500, 2500);
		master("great_serpent", MemoryCounter.ORES_MINED, 100, 1000, 5000);
		master("windfall", MemoryCounter.TREES_FELLED, 25, 250, 1000);
		master("earth_rumble", MemoryCounter.GROUND_DUG, 500, 5000, 25000);
		master("lodestar", MemoryCounter.JOURNEYS, 10, 100, 500);
	}

	private MemoryRules() {
	}

	private static void group(ArtifactGroup group, String counter, int t1, int t2, int t3) {
		GROUP_DEFAULTS.put(group, new MemoryDef(counter, unitKey(counter), t1, t2, t3,
			"veldar.memory." + group.getSerializedName() + ".tier"));
	}

	private static void master(String path, String counter, int t1, int t2, int t3) {
		String prefix = "veldar.master." + path + ".memory";
		MASTERS.put(Veldar.id(path), new MemoryDef(counter, prefix + ".unit", t1, t2, t3, prefix + ".tier"));
	}

	public static String unitKey(String counter) {
		return "veldar.memory.unit." + counter;
	}

	public static MemoryDef groupDefault(ArtifactGroup group) {
		return GROUP_DEFAULTS.get(group);
	}

	// The memory of a master id from the table; empty for an id the table does not know
	public static Optional<MemoryDef> master(Identifier masterId) {
		return Optional.ofNullable(MASTERS.get(masterId));
	}

	// The master's own definition when the components carry a known master id
	public static Optional<MemoryDef> master(DataComponentGetter components) {
		ArtifactData data = components.get(VeldarComponents.ARTIFACT);
		return data == null ? Optional.empty() : data.master().flatMap(MemoryRules::master);
	}

	public static Optional<MemoryDef> def(ItemStack stack) {
		if (stack.isEmpty()) return Optional.empty();
		return def(stack.typeHolder(), stack);
	}

	// The item and its components separately, for tooltip providers that see only the components
	public static Optional<MemoryDef> def(Holder<Item> item, DataComponentGetter components) {
		Optional<MemoryDef> master = master(components);
		if (master.isPresent()) return master;
		return ArtifactGroup.of(item, components).map(GROUP_DEFAULTS::get);
	}

	public static int tier(ItemStack stack) {
		return def(stack).map(d -> d.tier(memory(stack).get(d.counter()))).orElse(0);
	}

	public static int tier(MemoryDef def, ArtifactMemory memory) {
		return def.tier(memory.get(def.counter()));
	}

	private static ArtifactMemory memory(DataComponentGetter components) {
		return components.getOrDefault(VeldarComponents.MEMORY, ArtifactMemory.EMPTY);
	}
}
