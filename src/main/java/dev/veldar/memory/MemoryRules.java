package dev.veldar.memory;

import java.util.EnumMap;
import java.util.Map;
import java.util.Optional;

import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponentGetter;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import dev.veldar.artifact.ArtifactGroup;
import dev.veldar.artifact.ArtifactMemory;
import dev.veldar.item.VeldarComponents;

/**
 * Which memory definition applies to a stack. Player artifacts use the group defaults (placeholders until 0.2/0.3);
 * masters get their own definitions with the master table (0.1.7).
 */
public final class MemoryRules {
	private static final Map<ArtifactGroup, MemoryDef> GROUP_DEFAULTS = new EnumMap<>(ArtifactGroup.class);

	static {
		group(ArtifactGroup.WEAPON, MemoryCounter.KILLS, 50, 500, 2500);
		group(ArtifactGroup.TOOL, MemoryCounter.BLOCKS_MINED, 500, 5000, 25000);
		group(ArtifactGroup.ARMOR, MemoryCounter.HITS_TAKEN, 100, 1000, 5000);
		group(ArtifactGroup.SPECIAL, MemoryCounter.USES, 10, 100, 500);
	}

	private MemoryRules() {
	}

	private static void group(ArtifactGroup group, String counter, int t1, int t2, int t3) {
		GROUP_DEFAULTS.put(group, new MemoryDef(counter, unitKey(counter), t1, t2, t3,
			"veldar.memory." + group.getSerializedName() + ".tier"));
	}

	public static String unitKey(String counter) {
		return "veldar.memory.unit." + counter;
	}

	public static MemoryDef groupDefault(ArtifactGroup group) {
		return GROUP_DEFAULTS.get(group);
	}

	public static Optional<MemoryDef> def(ItemStack stack) {
		if (stack.isEmpty()) return Optional.empty();
		return def(stack.typeHolder(), stack);
	}

	// The item and its components separately, for tooltip providers that see only the components
	public static Optional<MemoryDef> def(Holder<Item> item, DataComponentGetter components) {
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
