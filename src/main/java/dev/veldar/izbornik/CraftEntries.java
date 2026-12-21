package dev.veldar.izbornik;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.Item;

import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Stable journal nodes for the built-in recipes, independent of the server's datapacks. */
public final class CraftEntries {
	private static final String PREFIX = "menu.veldar.izbornik.craft.";
	private static final int CRAFT = 0;
	private static final int CRYSTALS = 2;

	private CraftEntries() {
	}

	public static List<Entry> create() {
		List<Page> pages = new ArrayList<>();
		pages.add(recipe(6, CRAFT, "magical_workbench", 0, -1, List.of(7, 16, 75), "workbench"));
		pages.add(recipe(7, CRAFT, "crystal_powder", 0, 6, List.of(16), "powder"));
		pages.add(recipe(8, CRAFT, "small_foundry", 0, -1, List.of(9), "foundry"));
		pages.add(recipe(9, CRAFT, "veladium_ingot", 0, 8, List.of()));
		pages.add(recipe(37, CRAFT, "veladium_block", 0, 9, List.of(58), "alloy_block"));
		pages.add(recipe(10, CRAFT, "crucible", 0, 9, List.of(50)));
		pages.add(recipe(16, CRAFT, "izbornik_crystal_powder", Knowledge.LEAVES | Knowledge.LOGS
			| Knowledge.PLANKS | Knowledge.CRYSTAL, 3, List.of(7), "bonus"));
		pages.add(recipe(17, CRAFT, "izbornik", 0, -1, List.of(18, 6, 8)));
		pages.add(recipe(18, CRAFT, "research_table", 0, 17, List.of(0, 2), "research"));
		pages.add(alternate(recipe(19, CRYSTALS, "cleansing_flower", 0, -1, List.of()), "cleansing_flower_from_wick"));
		pages.add(recipe(20, CRYSTALS, "ether_infusion", 0, -1, List.of(), "infusion"));
		pages.add(recipe(21, CRAFT, "veladium_helmet", Knowledge.POWDER | Knowledge.VELADIUM, 9, List.of(), "armor"));
		pages.add(recipe(22, CRAFT, "veladium_chestplate", Knowledge.POWDER | Knowledge.VELADIUM, 9, List.of(), "armor"));
		pages.add(recipe(23, CRAFT, "veladium_leggings", Knowledge.POWDER | Knowledge.VELADIUM, 9, List.of(), "armor"));
		pages.add(recipe(24, CRAFT, "veladium_boots", Knowledge.POWDER | Knowledge.VELADIUM, 9, List.of(), "armor"));

		crystal(pages, 11, 25, 30, "rock_crystal", List.of(3, 113));
		crystal(pages, 12, 26, 31, "morion", List.of());
		crystal(pages, 13, 27, 32, "amber", List.of());
		crystal(pages, 14, 28, 33, "jacinth", List.of());
		crystal(pages, 15, 29, 34, "serpentine", List.of());
		var charger = resource("/data/veldar/veldar/crystal_charger.json");
		pages.add(alternate(recipe(35, CRYSTALS, "crystal_charger", 0, -1, List.of(25), "charger"), "crystal_charger_from_lens"));
		pages.add(new Page(36, CRYSTALS, "veldar:cut_jacinth", 0, 25,
			List.of(tr("charging", charger.get("charge_ticks").getAsInt(), charger.get("ether_centi").getAsInt())),
			Set.of(), List.of(35)));
		return link(pages);
	}

	private static void crystal(List<Page> pages, int shard, int cut, int svetets, String kind, List<Integer> additionalLinks) {
		pages.add(new Page(shard, CRYSTALS, "veldar:" + kind + "_shard", 0, -1,
			List.of(tr("source." + kind), tr("druse")), Set.of(), additionalLinks));
		pages.add(recipe(cut, CRYSTALS, "cut_" + kind, Knowledge.CUTTING, shard, List.of()));
		pages.add(recipe(svetets, CRYSTALS, kind + "_svetets", 0, -1, List.of(shard, 54), "svetets"));
	}

	private record Page(int id, int branch, String item, int requires, int parent,
		List<Component> lines, Set<String> inputs, List<Integer> related) {
	}

	private static List<Entry> link(List<Page> pages) {
		Map<Integer, Set<Integer>> links = new LinkedHashMap<>();
		for (Page page : pages) links.put(page.id, new LinkedHashSet<>(page.related));
		for (Page page : pages) {
			for (Page input : pages) {
				if (page.id != input.id && (page.inputs.contains(input.item) || page.parent == input.id)) {
					links.get(page.id).add(input.id);
					links.get(input.id).add(page.id);
				}
			}
		}
		List<Entry> entries = new ArrayList<>();
		for (Page page : pages) {
			Item icon = item(page.item);
			Component title = switch (page.id) {
				case 16 -> tr("bonus_title");
				case 36 -> tr("charging_title");
				default -> icon.getDefaultInstance().getHoverName();
			};
			entries.add(new Entry(page.id, page.branch, icon, title, page.lines,
				List.copyOf(links.get(page.id)), page.requires, page.parent));
		}
		return List.copyOf(entries);
	}

	private static Page recipe(int id, int branch, String recipe, int knowledge, int parent,
			List<Integer> related, String... notes) {
		JsonObject json = resource("/data/veldar/recipe/" + recipe + ".json");
		JsonObject result = json.getAsJsonObject("result");
		String item = result.get("id").getAsString();
		List<Component> lines = new ArrayList<>();
		Set<String> inputs = new LinkedHashSet<>();
		lines.add(tr("result", count(result), item(item).getDefaultInstance().getHoverName()));
		switch (json.get("type").getAsString()) {
			case "minecraft:crafting_shaped" -> {
				lines.add(tr("crafting_table"));
				Map<String, Integer> counts = new LinkedHashMap<>();
				for (JsonElement row : json.getAsJsonArray("pattern")) {
					String pattern = row.getAsString();
					lines.add(Component.literal(String.join(" ", pattern.replace(' ', '·').split(""))));
					for (char symbol : pattern.toCharArray()) {
						if (symbol != ' ') counts.merge(String.valueOf(symbol), 1, Integer::sum);
					}
				}
				JsonObject key = json.getAsJsonObject("key");
				counts.forEach((symbol, quantity) -> lines.add(tr("legend", symbol, quantity,
					ingredient(key.get(symbol).getAsString(), inputs))));
			}
			case "minecraft:crafting_shapeless" -> {
				lines.add(tr("shapeless"));
				addGroup(json, "ingredients", lines, inputs);
			}
			case "veldar:magical_workbench" -> {
				lines.add(tr("magic_station"));
				inputs.add("veldar:magical_workbench");
				if (!json.has("materials")) lines.add(tr("empty_grid"));
				addGroup(json, "materials", lines, inputs);
				addGroup(json, "crystals", lines, inputs);
				lines.add(tr("ether", java.math.BigDecimal.valueOf(json.get("ether_centi").getAsInt(), 2)
					.stripTrailingZeros().toPlainString()));
			}
			case "veldar:foundry" -> {
				lines.add(tr("foundry_station", json.get("cook_ticks").getAsInt()));
				inputs.add("veldar:small_foundry");
				addGroup(json, "ingredients", lines, inputs);
			}
			default -> throw new IllegalStateException("Unsupported Izbornik recipe type: " + recipe);
		}
		for (String note : notes) lines.add(tr(note));
		return new Page(id, branch, item, knowledge, parent, List.copyOf(lines), inputs, related);
	}

	private static Page alternate(Page primary, String recipeId) {
		Page alternative = recipe(primary.id, primary.branch, recipeId, primary.requires, primary.parent, primary.related);
		List<Component> lines = new ArrayList<>(primary.lines);
		lines.add(tr("alternate_recipe"));
		lines.addAll(alternative.lines);
		Set<String> inputs = new LinkedHashSet<>(primary.inputs);
		inputs.addAll(alternative.inputs);
		return new Page(primary.id, primary.branch, primary.item, primary.requires, primary.parent,
			List.copyOf(lines), inputs, primary.related);
	}

	private static void addGroup(JsonObject recipe, String field, List<Component> lines, Set<String> inputs) {
		if (!recipe.has(field)) return;
		Map<String, Integer> quantities = new LinkedHashMap<>();
		for (JsonElement value : recipe.getAsJsonArray(field)) {
			if (value.isJsonObject()) {
				JsonObject stack = value.getAsJsonObject();
				lines.add(tr(field, count(stack), ingredient(stack.get("ingredient").getAsString(), inputs)));
			} else {
				quantities.merge(value.getAsString(), 1, Integer::sum);
			}
		}
		quantities.forEach((id, quantity) -> lines.add(tr(field, quantity, ingredient(id, inputs))));
	}

	private static Component ingredient(String id, Set<String> inputs) {
		if (!id.startsWith("#")) {
			inputs.add(id);
			return item(id).getDefaultInstance().getHoverName();
		}
		Identifier tag = Identifier.parse(id.substring(1));
		if (tag.getNamespace().equals("veldar")) {
			for (JsonElement value : resource("/data/veldar/tags/item/" + tag.getPath() + ".json").getAsJsonArray("values")) {
				String tagged = value.isJsonObject() ? value.getAsJsonObject().get("id").getAsString() : value.getAsString();
				inputs.add(tagged);
			}
		}
		if (tag.getNamespace().equals("minecraft")) return tr("tag." + tag.getPath());
		return Component.translatableWithFallback("tag.item." + tag.getNamespace() + "." + tag.getPath().replace('/', '.'),
			id);
	}

	private static int count(JsonObject object) {
		return object.has("count") ? object.get("count").getAsInt() : 1;
	}

	private static Item item(String id) {
		return BuiltInRegistries.ITEM.get(Identifier.parse(id)).orElseThrow().value();
	}

	private static JsonObject resource(String path) {
		var stream = CraftEntries.class.getResourceAsStream(path);
		if (stream == null) throw new IllegalStateException("Missing Izbornik resource: " + path);
		try (var reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
			return JsonParser.parseReader(reader).getAsJsonObject();
		} catch (IOException e) {
			throw new IllegalStateException("Cannot read Izbornik resource: " + path, e);
		}
	}

	private static Component tr(String key, Object... args) {
		return Component.translatable(PREFIX + key, args);
	}
}
