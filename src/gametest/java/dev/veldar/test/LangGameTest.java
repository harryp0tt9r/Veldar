package dev.veldar.test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.fabricmc.loader.api.FabricLoader;

import dev.veldar.Veldar;
import dev.veldar.artifact.ArtifactData;
import dev.veldar.artifact.ArtifactGroup;
import dev.veldar.artifact.Notch;
import dev.veldar.artifact.SocketState;
import dev.veldar.command.CommandTexts;
import dev.veldar.item.HearthBlockItem;
import dev.veldar.item.VeldarBlocks;
import dev.veldar.item.VeldarCreativeTab;
import dev.veldar.item.VeldarItems;
import dev.veldar.item.VeldarTags;
import dev.veldar.master.MasterDef;
import dev.veldar.master.Masters;
import dev.veldar.memory.MemoryDef;
import dev.veldar.memory.MemoryRules;
import dev.veldar.power.PowerDef;
import dev.veldar.power.Powers;
import dev.veldar.text.Texts;

// Both lang files hold the same Russian strings, with no Latin outside placeholders, and every key the code uses
public class LangGameTest {
	private static final Pattern PLACEHOLDER = Pattern.compile("%(\\d+\\$)?s");
	private static final Pattern LATIN = Pattern.compile("[A-Za-z]{2,}");
	// The long dash is never used in texts: a hyphen, colon or comma instead
	private static final int LONG_DASH = 0x2014;

	// Keys of the client tooltip (ArtifactTooltip), which server tests cannot load
	private static final List<String> TOOLTIP_KEYS = List.of(
		"veldar.tooltip.master", "veldar.tooltip.artifact", "veldar.tooltip.owner", "veldar.tooltip.allowed",
		"veldar.tooltip.nobody", "veldar.tooltip.twin", "veldar.tooltip.sockets", "veldar.tooltip.memory",
		"veldar.tooltip.notches", "veldar.tooltip.notch_line", "veldar.tooltip.notches_more");

	// In-game names of the masters, in table order
	private static final List<String> MASTER_NAMES = List.of("Железное Сердце", "Ночница", "Буревестник", "Звездопад", "Суховей",
		"Змееуст", "Полоз", "Бурелом", "Гул Земли", "Путеводная Звезда");

	@GameTest
	public void langIsRussian(GameTestHelper helper) {
		Map<String, String> ru = load(helper, "ru_ru");
		Map<String, String> en = load(helper, "en_us");
		helper.assertValueEqual(en, ru, Component.literal("en_us must hold the same Russian strings as ru_ru"));
		ru.forEach((key, value) -> {
			Matcher latin = LATIN.matcher(PLACEHOLDER.matcher(value).replaceAll(""));
			helper.assertFalse(latin.find(), "Latin in " + key + ": " + value);
			helper.assertFalse(value.indexOf(LONG_DASH) >= 0, "long dash in " + key);
		});
		for (String key : usedKeys()) {
			helper.assertTrue(ru.containsKey(key), "missing lang key " + key);
		}

		List<MasterDef> masters = Masters.all();
		helper.assertValueEqual(masters.size(), MASTER_NAMES.size(), Component.literal("master count"));
		for (int i = 0; i < masters.size(); i++) {
			MasterDef def = masters.get(i);
			// The name is the registered item's own lang key; the old per-stack key is gone
			helper.assertValueEqual(def.nameKey(), "item.veldar." + def.path(), Component.literal("name key of " + def.id()));
			helper.assertValueEqual(ru.getOrDefault(def.nameKey(), "(none)"), MASTER_NAMES.get(i), Component.literal("name of " + def.id()));
			// The table's own name, which commands take and suggest, is the lang file's
			helper.assertValueEqual(def.name(), MASTER_NAMES.get(i), Component.literal("table name of " + def.id()));
			helper.assertValueEqual(Component.translatable(def.item().getDescriptionId()).getString(), MASTER_NAMES.get(i),
				Component.literal("server-side item name of " + def.id()));
			helper.assertFalse(ru.containsKey(def.textKey()), "old name key " + def.textKey() + " still in the lang file");
			// The line count of the table matches the lang file: no line left out of the tooltip
			helper.assertTrue(ru.containsKey(def.textKey() + ".desc." + def.descLines()), "last description line of " + def.id());
			helper.assertFalse(ru.containsKey(def.textKey() + ".desc." + (def.descLines() + 1)), "extra description line of " + def.id());
			// Rendered with the server language: every placeholder filled, no lang key left raw. Keybinds resolve only on
			// the client (the server prints the raw mapping id), so the client test checks those lines
			for (Component line : def.description(Component::keybind)) {
				String text = line.getString();
				helper.assertFalse(text.contains("%") || text.contains("veldar.master") || text.contains("enchantment."),
					"description of " + def.id() + ": " + text);
			}
		}
		List<String> heart = render(Masters.byId(Veldar.id("iron_heart")).orElseThrow());
		helper.assertValueEqual(List.of(heart.get(0), heart.get(1), heart.get(3)),
			List.of("При здоровье ниже половины", "дарует Регенерацию I.", "Сопротивление II на 5 секунд."), Component.literal("Железное Сердце"));
		helper.assertTrue(heart.get(2).endsWith(": каменная кожа -"), "Z line: " + heart.get(2));
		helper.assertValueEqual(render(Masters.byId(Veldar.id("great_serpent")).orElseThrow()).get(3), "Спешку XV на 30 секунд.",
			Component.literal("Полоз level fifteen"));
		helper.assertValueEqual(render(Masters.byId(Veldar.id("earth_rumble")).orElseThrow()).get(1), "дарует Спешку III и Скорость I.",
			Component.literal("Гул Земли levels"));

		helper.assertValueEqual(ru.get(VeldarBlocks.LAST_HEARTH.getDescriptionId()), "Последний Очаг", Component.literal("hearth block name"));
		helper.assertValueEqual(ru.get(VeldarItems.LAST_HEARTH.getDescriptionId()), "Последний Очаг", Component.literal("hearth item name"));
		helper.assertValueEqual(ru.get(VeldarCreativeTab.TITLE_KEY), "Наследие Велдаров", Component.literal("tab title"));
		// Power names and the texts of cooldowns, stubs and memory (0.1.9), rendered on the server
		helper.assertValueEqual(PowerDef.name(Veldar.id("hearth_path")).getString(), "Путь к Очагу", Component.literal("power name"));
		helper.assertValueEqual(Component.translatable(Texts.COOLDOWN, "Раж", Texts.duration(1800)).getString(), "Раж: 1 мин 30 с",
			Component.literal("cooldown line"));
		// Key presses and the handshake (0.1.10): the names of the keys and their category, a key press notice
		helper.assertValueEqual(ru.get(Texts.KEY_CATEGORY), "Наследие Велдаров", Component.literal("key category"));
		helper.assertValueEqual(List.of(ru.get(Texts.KEY_RESERVE_1), ru.get(Texts.KEY_RESERVE_2), ru.get(Texts.KEY_RESERVE_3)),
			List.of("Запасная клавиша 1", "Запасная клавиша 2", "Запасная клавиша 3"), Component.literal("reserve keys"));
		helper.assertValueEqual(Component.translatable(Texts.TOGGLE_OFF, PowerDef.name(Veldar.id("storm_stride"))).getString(),
			"Поступь бури: выключено.", Component.literal("toggle line"));
		helper.succeed();
	}

	private static List<String> render(MasterDef def) {
		return def.description(Component::keybind).stream().map(Component::getString).toList();
	}

	static List<String> usedKeys() {
		List<String> keys = new ArrayList<>(TOOLTIP_KEYS);
		keys.add(MasterDef.KEY_X);
		keys.add(MasterDef.KEY_Z);
		for (SocketState state : SocketState.values()) keys.add(state.translationKey());
		for (int stage = 0; stage <= 3; stage++) keys.add(ArtifactData.stageKey(stage));
		keys.add(Notch.translationKey(Notch.ISSUED));
		keys.add(Notch.translationKey(Notch.FRAMED));
		keys.add(VeldarTags.FRAME_TWO.getTranslationKey());
		keys.add(VeldarTags.FRAME_THREE.getTranslationKey());
		for (ArtifactGroup group : ArtifactGroup.values()) {
			MemoryDef def = MemoryRules.groupDefault(group);
			keys.add(def.unitKey());
			for (int tier = 1; tier <= MemoryDef.MAX_TIER; tier++) keys.add(def.tierKey(tier));
		}
		for (MasterDef master : Masters.all()) {
			keys.add(master.nameKey());
			keys.addAll(master.descKeys());
			keys.add(master.memory().unitKey());
			for (int tier = 1; tier <= MemoryDef.MAX_TIER; tier++) keys.add(master.memory().tierKey(tier));
		}
		keys.add(VeldarBlocks.LAST_HEARTH.getDescriptionId());
		keys.add(VeldarItems.LAST_HEARTH.getDescriptionId());
		for (int line = 1; line <= HearthBlockItem.DESC_LINES; line++) keys.add(HearthBlockItem.descKey(line));
		keys.add(VeldarCreativeTab.TITLE_KEY);
		keys.add(VeldarTags.ARTIFACT_IMMUNE.getTranslationKey());
		keys.add(VeldarTags.REPAIRS_MASTER.getTranslationKey());
		// Notices and admin reports of the registry and the access rules (0.1.8); powers, cooldowns, memory (0.1.9)
		keys.addAll(Texts.KEYS);
		// Commands and help (0.1.11); the Hearth's lines are in Texts.KEYS, the dimension names it shows here (0.1.13)
		keys.addAll(CommandTexts.KEYS);
		keys.addAll(Texts.DIMENSION_KEYS);
		for (PowerDef def : Powers.all()) keys.add(PowerDef.nameKey(def.id()));
		return keys;
	}

	private static Map<String, String> load(GameTestHelper helper, String language) {
		String file = "assets/" + Veldar.MOD_ID + "/lang/" + language + ".json";
		Path path = FabricLoader.getInstance().getModContainer(Veldar.MOD_ID).orElseThrow().findPath(file).orElse(null);
		if (path == null) helper.fail("no " + file);
		try {
			JsonObject json = JsonParser.parseString(Files.readString(path, StandardCharsets.UTF_8)).getAsJsonObject();
			Map<String, String> out = new TreeMap<>();
			for (Map.Entry<String, JsonElement> e : json.entrySet()) out.put(e.getKey(), e.getValue().getAsString());
			return out;
		} catch (IOException e) {
			throw new IllegalStateException(e);
		}
	}
}
