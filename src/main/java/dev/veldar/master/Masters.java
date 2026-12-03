package dev.veldar.master;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.Enchantments;

import dev.veldar.Veldar;
import dev.veldar.artifact.ArtifactGroup;
import dev.veldar.item.VeldarItems;
import dev.veldar.memory.MemoryRules;

/**
 * The code table of the 10 masters in Skript order (feeds all, lists and the creative tab). Built by bootstrap() from
 * onInitialize after VeldarItems registered the items; never builds an ItemStack. The views are immutable and safely
 * published, so tooltip threads may read them. 0.2 moves the table to data.
 */
public final class Masters {
	public static final int MAX_STAGE = 3;

	private static volatile List<MasterDef> all = List.of();
	private static volatile Map<Identifier, MasterDef> byId = Map.of();
	private static volatile Map<Item, MasterDef> byItem = Map.of();

	private Masters() {
	}

	public static synchronized void bootstrap() {
		if (!all.isEmpty()) return;
		List<MasterDef> defs = List.of(
			def("iron_heart", "bjornhel", "Железное Сердце", VeldarItems.IRON_HEART, ArtifactGroup.ARMOR, 4,
				List.of(Enchantments.PROTECTION, Enchantments.THORNS, Enchantments.UNBREAKING), List.of(4, 3, 3),
				"железноесердце", "сердце", "bjorn", "bjornhell", "biornhel", "бьернхель", "бьорнхель", "бьерн", "бьорн"),
			def("night_hag", "galmir", "Ночница", VeldarItems.NIGHT_HAG, ArtifactGroup.ARMOR, 7,
				List.of(Enchantments.PROTECTION, Enchantments.THORNS, Enchantments.AQUA_AFFINITY, Enchantments.UNBREAKING), List.of(4, 3, 1, 3),
				"ночница", "гальмир", "галмир"),
			def("storm_petrel", "stridar", "Буревестник", VeldarItems.STORM_PETREL, ArtifactGroup.ARMOR, 5,
				List.of(Enchantments.PROTECTION, Enchantments.SWIFT_SNEAK, Enchantments.THORNS, Enchantments.UNBREAKING), List.of(4, 3, 3, 3),
				"буревестник", "стридар"),
			def("starfall", "fjalm", "Звездопад", VeldarItems.STARFALL, ArtifactGroup.ARMOR, 3,
				List.of(Enchantments.PROTECTION, Enchantments.DEPTH_STRIDER, Enchantments.THORNS, Enchantments.UNBREAKING), List.of(4, 3, 3, 3),
				"звездопад", "fialm", "fyalm", "фьяльм", "фьялм", "фялм"),
			def("dry_wind", "valgrim", "Суховей", VeldarItems.DRY_WIND, ArtifactGroup.WEAPON, 4,
				List.of(Enchantments.SHARPNESS, Enchantments.SWEEPING_EDGE, Enchantments.FIRE_ASPECT, Enchantments.KNOCKBACK, Enchantments.LOOTING),
				List.of(5, 3, 2, 2, 3),
				"суховей", "валгрим"),
			def("snake_tongue", "eirvar", "Змееуст", VeldarItems.SNAKE_TONGUE, ArtifactGroup.WEAPON, 6,
				List.of(Enchantments.POWER, Enchantments.INFINITY, Enchantments.FLAME, Enchantments.PUNCH), List.of(5, 1, 1, 2),
				"змееуст", "eyrvar", "eirwar", "эйрвар", "ейрвар"),
			def("great_serpent", "dyrnir", "Полоз", VeldarItems.GREAT_SERPENT, ArtifactGroup.TOOL, 4,
				List.of(Enchantments.EFFICIENCY, Enchantments.FORTUNE), List.of(5, 3),
				"полоз", "durnir", "dyurnir", "diurnir", "dirnir", "darnir", "дюрнир", "дурнир"),
			def("windfall", "hrodvar", "Бурелом", VeldarItems.WINDFALL, ArtifactGroup.TOOL, 6,
				List.of(Enchantments.EFFICIENCY, Enchantments.SHARPNESS), List.of(5, 5),
				"бурелом", "khrodvar", "xrodvar", "хродвар"),
			def("earth_rumble", "skarvel", "Гул Земли", VeldarItems.EARTH_RUMBLE, ArtifactGroup.TOOL, 6,
				List.of(Enchantments.EFFICIENCY), List.of(5),
				"гулземли", "гул", "скарвель", "скарвел"),
			def("lodestar", "tvedir1", "Путеводная Звезда", VeldarItems.LODESTAR, ArtifactGroup.SPECIAL, 2,
				List.of(), List.of(),
				"путеводнаязвезда", "путеводная", "tvedir", "tvediri", "тведир", "тведир1", "тведирi"));
		Map<Identifier, MasterDef> index = new LinkedHashMap<>();
		Map<Item, MasterDef> items = new LinkedHashMap<>();
		for (MasterDef d : defs) {
			index.put(d.id(), d);
			items.put(d.item(), d);
		}
		byId = Map.copyOf(index);
		byItem = Map.copyOf(items);
		all = defs;
	}

	public static List<MasterDef> all() {
		return all;
	}

	public static Optional<MasterDef> byId(Identifier id) {
		return Optional.ofNullable(byId.get(id));
	}

	// The master whose registered item this is, with or without veldar:artifact on the stack
	public static Optional<MasterDef> byItem(Item item) {
		return Optional.ofNullable(byItem.get(item));
	}

	// Lowercase, without spaces, '-' and '_', «ё» as «е»: the Skript key normalisation (10_registry.sk:262-268)
	public static String normalise(String raw) {
		String s = raw.toLowerCase(Locale.ROOT).replace('ё', 'е');
		StringBuilder out = new StringBuilder(s.length());
		for (int i = 0; i < s.length(); i++) {
			char c = s.charAt(i);
			if (c != ' ' && c != '-' && c != '_') out.append(c);
		}
		return out.toString();
	}

	/**
	 * Aliases: the Skript alias keys plus the normalised Russian name. The master id is the item id: model(stage) and
	 * the lang name rely on it.
	 */
	private static MasterDef def(String path, String legacyId, String russianName, Item item, ArtifactGroup group, int descLines,
			List<ResourceKey<Enchantment>> enchantments, List<Integer> levels, String... skriptAliases) {
		Identifier id = Veldar.id(path);
		if (!id.equals(BuiltInRegistries.ITEM.getKey(item))) {
			throw new IllegalStateException("master " + id + " is registered as " + BuiltInRegistries.ITEM.getKey(item));
		}
		Map<ResourceKey<Enchantment>, Integer> map = new LinkedHashMap<>();
		for (int i = 0; i < enchantments.size(); i++) map.put(enchantments.get(i), levels.get(i));
		LinkedHashSet<String> aliases = new LinkedHashSet<>(List.of(skriptAliases));
		aliases.add(normalise(russianName));
		return new MasterDef(id, legacyId, russianName, new ArrayList<>(aliases), item, group, map, MemoryRules.master(id).orElseThrow(),
			MAX_STAGE, descLines);
	}
}
