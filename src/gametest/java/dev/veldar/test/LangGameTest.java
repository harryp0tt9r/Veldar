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
import net.minecraft.resources.Identifier;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.fabricmc.loader.api.FabricLoader;

import dev.veldar.Veldar;
import dev.veldar.artifact.ArtifactData;
import dev.veldar.artifact.ArtifactGroup;
import dev.veldar.artifact.Notch;
import dev.veldar.artifact.SocketState;
import dev.veldar.channel.ChannelTexts;
import dev.veldar.command.CommandTexts;
import dev.veldar.item.HearthBlockItem;
import dev.veldar.grave.ObeliskTexts;
import dev.veldar.item.VeldarBlocks;
import dev.veldar.item.VeldarCreativeTab;
import dev.veldar.item.VeldarItems;
import dev.veldar.item.VeldarTags;
import dev.veldar.hud.HudTexts;
import dev.veldar.master.MasterDef;
import dev.veldar.master.Masters;
import dev.veldar.memory.MemoryDef;
import dev.veldar.memory.MemoryRules;
import dev.veldar.power.PowerDef;
import dev.veldar.power.PowerKind;
import dev.veldar.power.Powers;
import dev.veldar.rite.RiteTexts;
import dev.veldar.sign.Sign;
import dev.veldar.sign.SignIds;
import dev.veldar.text.Texts;
import eu.pb4.graves.GravesMod;
import eu.pb4.graves.menu.GraveMenu;
import eu.pb4.graves.registry.GravesRegistry;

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

	// The power each stage line of a master's description names (0.2.1: «Ступень N: <name>»; the full texts come in 0.2.14)
	private static final Map<String, List<String>> STAGE_POWERS = Map.ofEntries(
		Map.entry("iron_heart", List.of("tocsin", "bulwark", "surety")),
		Map.entry("night_hag", List.of("patrol", "wicket", "candle")),
		Map.entry("storm_petrel", List.of("beaten_path", "waymarks", "relay")),
		Map.entry("starfall", List.of("catch_fall", "leap", "star_road")),
		Map.entry("dry_wind", List.of("drought", "thirst", "census")),
		Map.entry("snake_tongue", List.of("chase", "adder", "atonement")),
		Map.entry("great_serpent", List.of("vein_heart", "bindweed", "wary")),
		Map.entry("windfall", List.of("berserk", "smoke", "once_human")),
		Map.entry("earth_rumble", List.of("trench", "pitfall", "radunitsa")),
		Map.entry("lodestar", List.of("hearth_path", "guide", "flare")));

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
		// The description of each master (0.2.1): one line per stage, naming the power of that stage by its lang name, and
		// that power is the master's own grant of that stage; no removed power is named
		for (MasterDef def : masters) {
			List<String> lines = render(def);
			List<String> ids = STAGE_POWERS.get(def.path());
			helper.assertValueEqual(lines.size(), 3, Component.literal("description lines of " + def.id()));
			for (int i = 0; i < 3; i++) {
				int stage = i + 1;
				Identifier power = Veldar.id(ids.get(i));
				helper.assertValueEqual(lines.get(i), "Ступень " + stage + ": " + ru.get(PowerDef.nameKey(power)), Component.literal("stage line " + stage + " of " + def.id()));
				helper.assertTrue(Powers.masterGrants(def.id()).stream().anyMatch(g -> g.power().equals(power) && g.minStage() == stage),
					power + " is a stage " + stage + " grant of " + def.id());
			}
		}
		for (String old : List.of("stone_skin", "last_stand", "gaze", "night_sight", "unseen", "dash", "storm_stride", "swift_step", "soft_landing",
				"withering", "third_strike", "mark", "volley", "second_ore", "frenzy", "trophy", "fell", "knack", "rumble", "listen")) {
			helper.assertFalse(ru.containsKey("veldar.power." + old), "the name of the removed power " + old + " is gone");
		}

		helper.assertValueEqual(ru.get(VeldarBlocks.LAST_HEARTH.getDescriptionId()), "Последний Очаг", Component.literal("hearth block name"));
		helper.assertValueEqual(ru.get(VeldarItems.LAST_HEARTH.getDescriptionId()), "Последний Очаг", Component.literal("hearth item name"));
		helper.assertValueEqual(ru.get(VeldarCreativeTab.TITLE_KEY), "Наследие Велдаров", Component.literal("tab title"));
		// Power names and the texts of cooldowns, stubs and memory (0.1.9), rendered on the server
		helper.assertValueEqual(PowerDef.name(Veldar.id("hearth_path")).getString(), "К огню", Component.literal("power name"));
		helper.assertValueEqual(Component.translatable(Texts.COOLDOWN, "Вьюн", Texts.duration(1800)).getString(), "Вьюн: 1 мин 30 с",
			Component.literal("cooldown line"));
		// Key presses and the handshake (0.1.10): the names of the keys and their category, a key press notice
		helper.assertValueEqual(ru.get(Texts.KEY_CATEGORY), "Наследие Велдаров", Component.literal("key category"));
		helper.assertValueEqual(List.of(ru.get(Texts.KEY_THIRD), ru.get(Texts.KEY_RESERVE_2), ru.get(Texts.KEY_RESERVE_3)),
			List.of("Третья способность", "Запасная клавиша 2", "Запасная клавиша 3"), Component.literal("H and the reserve keys"));
		// The mapping of H keeps the id of the first reserve key, so a binding saved before survives (0.2.4)
		helper.assertValueEqual(Texts.KEY_THIRD, "key.veldar.reserve_1", Component.literal("the id of the mapping of H"));
		// The toggle lines name the sign (Отвод is the sign of Искупление) and agree with the masculine names (0.2.4)
		helper.assertValueEqual(Component.translatable(Texts.TOGGLE_OFF, PowerDef.toggleName(Veldar.id("undercut"))).getString(),
			"Подруб: выключен", Component.literal("toggle line"));
		helper.assertValueEqual(Component.translatable(Texts.TOGGLE_ON, PowerDef.toggleName(Veldar.id("atonement"))).getString(),
			"Отвод: включён", Component.literal("toggle line of the sign, not the power"));
		helper.assertValueEqual(PowerDef.name(Veldar.id("atonement")).getString(), "Искупление", Component.literal("the power keeps its name"));
		// The reload notice (0.2.1) and the give stage range
		helper.assertValueEqual(Component.translatable(Texts.ADMIN_POWER_TABLE_ERRORS, 3).getString(), "Реестр сил: ошибок - 3, подробности в журнале.",
			Component.literal("power table notice"));
		helper.assertValueEqual(Component.translatable(CommandTexts.GIVE_STAGE_RANGE, 1, 3).getString(), "Выдать можно со ступенью от 1 до 3.",
			Component.literal("give stage range"));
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
		// The obelisk of the module veldar-graves: its block name and the view title
		keys.add(GravesRegistry.GRAVE_BLOCK.getDescriptionId());
		keys.add(GraveMenu.TITLE_KEY);
		keys.add(VeldarItems.LAST_HEARTH.getDescriptionId());
		for (int line = 1; line <= HearthBlockItem.DESC_LINES; line++) keys.add(HearthBlockItem.descKey(line));
		keys.add(VeldarCreativeTab.TITLE_KEY);
		keys.add(VeldarTags.ARTIFACT_IMMUNE.getTranslationKey());
		keys.add(VeldarTags.REPAIRS_MASTER.getTranslationKey());
		// Notices and admin reports of the registry and the access rules (0.1.8); powers, cooldowns, memory (0.1.9)
		keys.addAll(Texts.KEYS);
		// Commands and help (0.1.11); the Hearth's lines are in Texts.KEYS, the dimension names it shows here (0.1.13)
		keys.addAll(CommandTexts.KEYS);
		// The channel and «К огню» (0.2.13)
		keys.addAll(ChannelTexts.KEYS);
		keys.addAll(Texts.DIMENSION_KEYS);
		// The Ров: its refusals, its stop line and the words of its reasons (0.2.10)
		keys.addAll(Texts.TRENCH_KEYS);
		// The death obelisk's lines (0.2.7)
		keys.addAll(ObeliskTexts.KEYS);
		// The flask's settings, the Ether rite, the names of the signs (0.2.5)
		keys.addAll(HudTexts.KEYS);
		keys.addAll(RiteTexts.KEYS);
		keys.add(Notch.translationKey(Notch.AWAKENING));
		for (Identifier sign : SignIds.ALL) keys.add(Sign.nameKey(sign));
		for (PowerDef def : Powers.all()) {
			keys.add(PowerDef.nameKey(def.id()));
			// A toggle goes by its sign in the notice of the flip (0.2.4)
			if (def.kind() == PowerKind.TOGGLE) keys.add(PowerDef.toggleKey(def.id()));
		}
		return keys;
	}

	// The lang files of the mod and of its nested module veldar-graves (the obelisk's own keys), merged
	private static Map<String, String> load(GameTestHelper helper, String language) {
		Map<String, String> out = new TreeMap<>();
		readContainer(helper, Veldar.MOD_ID, Veldar.MOD_ID, language, out);
		readContainer(helper, "veldar-graves", GravesMod.ID, language, out);
		return out;
	}

	private static void readContainer(GameTestHelper helper, String container, String namespace, String language, Map<String, String> out) {
		String file = "assets/" + namespace + "/lang/" + language + ".json";
		Path path = FabricLoader.getInstance().getModContainer(container).orElseThrow().findPath(file).orElse(null);
		if (path == null) helper.fail("no " + file + " in " + container);
		try {
			JsonObject json = JsonParser.parseString(Files.readString(path, StandardCharsets.UTF_8)).getAsJsonObject();
			for (Map.Entry<String, JsonElement> e : json.entrySet()) out.put(e.getKey(), e.getValue().getAsString());
		} catch (IOException e) {
			throw new IllegalStateException(e);
		}
	}
}
