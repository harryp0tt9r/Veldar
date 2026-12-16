package dev.veldar.test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Function;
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
import dev.veldar.command.CommandTexts;
import dev.veldar.item.HearthBlockItem;
import dev.veldar.grave.ObeliskTexts;
import dev.veldar.item.VeldarBlocks;
import dev.veldar.item.VeldarCreativeTab;
import dev.veldar.item.VeldarItems;
import dev.veldar.item.VeldarTags;
import dev.veldar.hud.HudTexts;
import dev.veldar.master.MasterDef;
import dev.veldar.master.MasterHints;
import dev.veldar.master.Masters;
import dev.veldar.memory.MemoryDef;
import dev.veldar.memory.MemoryRules;
import dev.veldar.power.PowerDef;
import dev.veldar.power.PowerGrant;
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
		"veldar.tooltip.nobody", "veldar.tooltip.invalid", "veldar.tooltip.sockets", "veldar.tooltip.memory",
		"veldar.tooltip.notches", "veldar.tooltip.notch_line", "veldar.tooltip.notches_more");

	private static final List<String> CRUCIBLE_KEYS = List.of(
		"veldar.crucible.owner_only", "veldar.crucible.not_genuine", "veldar.crucible.wrong_stage",
		"veldar.crucible.reserve_low", "veldar.crucible.shards_low", "veldar.crucible.ether_low",
		"veldar.crucible.table_unavailable", "veldar.crucible.pedestal_missing", "veldar.crucible.offering_wrong",
		"veldar.crucible.pedestal_busy", "veldar.crucible.pedestal_busy_other", "veldar.crucible.crucible_busy",
		"veldar.crucible.started", "veldar.crucible.stopped", "veldar.crucible.aborted", "veldar.crucible.penalty",
		"veldar.crucible.penalty_unpaid", "veldar.crucible.title", "veldar.crucible.notch",
		"veldar.crucible.second_power", "veldar.crucible.recall", "veldar.crucible.calm_contract",
		"veldar.crucible.owner", "veldar.crucible.data", "veldar.crucible.reserve", "veldar.crucible.shards",
		"veldar.crucible.ether", "veldar.crucible.pedestals", "veldar.crucible.reward", "veldar.crucible.busy",
		"veldar.crucible.claim", "veldar.crucible.failed", "veldar.crucible.recall", "veldar.crucible.contract",
		"veldar.notch.learned_hand", "veldar.crucible.north", "veldar.crucible.east", "veldar.crucible.south",
		"veldar.crucible.west", "key.veldar.recall", "key.veldar.travel", "veldar.lodestar.hint",
		"veldar.lodestar.title", "veldar.lodestar.cancel", "veldar.lodestar.home", "veldar.lodestar.solo",
		"veldar.lodestar.hearth", "veldar.lodestar.anchor", "veldar.lodestar.unbound", "veldar.lodestar.unlit");

	private static final List<String> CRUCIBLE_REFUSAL_KEYS = List.of(
		"veldar.crucible.owner_only", "veldar.crucible.not_genuine", "veldar.crucible.wrong_stage",
		"veldar.crucible.reserve_low", "veldar.crucible.shards_low", "veldar.crucible.ether_low",
		"veldar.crucible.table_unavailable", "veldar.crucible.pedestal_missing", "veldar.crucible.offering_wrong",
		"veldar.crucible.pedestal_busy", "veldar.crucible.pedestal_busy_other", "veldar.crucible.crucible_busy",
		"veldar.crucible.owner", "veldar.crucible.data", "veldar.crucible.reserve", "veldar.crucible.shards",
		"veldar.crucible.ether", "veldar.crucible.pedestals", "veldar.crucible.reward", "veldar.crucible.busy",
		"veldar.crucible.claim");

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
		Map.entry("great_serpent", List.of("vein_heart", "bindweed", "wary", "tunnel")),
		Map.entry("windfall", List.of("berserk", "smoke", "once_human")),
		Map.entry("earth_rumble", List.of("trench", "earthworks", "radunitsa")),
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
		Map.of("jacinth", "яхонта", "serpentine", "змеевика", "rock_crystal", "хрусталя",
			"morion", "мориона", "amber", "янтаря").forEach((id, name) -> {
				helper.assertValueEqual(ru.get("block.veldar." + id + "_druse"), "Друза " + name, Component.literal(id));
				helper.assertValueEqual(ru.get("item.veldar." + id + "_shard"), "Осколок " + name, Component.literal(id));
			});
		// Power names and the time of a cooldown (0.1.9), rendered on the server
		helper.assertValueEqual(PowerDef.name(Veldar.id("hearth_path")).getString(), "К огню", Component.literal("power name"));
		helper.assertValueEqual(Texts.duration(1800).getString(), "1 мин 30 с", Component.literal("duration"));
		// Key presses and the handshake (0.1.10): the names of the keys and their category, 
		helper.assertValueEqual(ru.get(Texts.KEY_CATEGORY), "Наследие Велдаров", Component.literal("key category"));
		helper.assertValueEqual(ru.get(Texts.KEY_THIRD), "Третья способность", Component.literal("the name of the key of H"));
		helper.assertTrue(!ru.containsKey("key.veldar.reserve_2") && !ru.containsKey("key.veldar.reserve_3"), "the unused O and P keys are gone (0.2.14)");
		// The mapping of H keeps the id of the first reserve key, so a binding saved before survives (0.2.4)
		helper.assertValueEqual(Texts.KEY_THIRD, "key.veldar.reserve_1", Component.literal("the id of the mapping of H"));
		helper.assertValueEqual(PowerDef.name(Veldar.id("atonement")).getString(), "Искупление", Component.literal("the power keeps its name"));
		// The reload notice (0.2.1) and the give stage range
		helper.assertValueEqual(Component.translatable(Texts.ADMIN_POWER_TABLE_ERRORS, 3).getString(), "Реестр сил: ошибок - 3, подробности в журнале.",
			Component.literal("power table notice"));
		helper.assertValueEqual(Component.translatable(CommandTexts.GIVE_STAGE_RANGE, 1, 3).getString(), "Выдать можно со ступенью от 1 до 3.",
			Component.literal("give stage range"));
		helper.assertValueEqual(Component.translatable(CommandTexts.TUNE_DONE, "Суховей", "veldar-test:alpha").getString(),
			"Суховей: доводка veldar-test:alpha получена.", Component.literal("tuning success"));
		helper.assertValueEqual(Component.translatable(CommandTexts.TUNE_UNAVAILABLE, "Суховей", "veldar-test:zeta").getString(),
			"Суховей: доводка veldar-test:zeta недоступна на текущей ступени.", Component.literal("tuning unavailable"));
		for (String key : CRUCIBLE_REFUSAL_KEYS) {
			String text = Component.translatable(key, "30", "100").getString();
			helper.assertTrue(text.length() <= 55, key + " is longer than 55 characters: " + text);
		}
		helper.succeed();
	}

	/**
	 * The tooltip hints (0.2.14): one per power of each master's file, in the file's order, at the stage the file gives it (the
	 * client cannot read the file, so MasterHints holds the stages and this pins them); each at most three lines and four numbers,
	 * the same in both languages, every placeholder filled and no raw key; the stage decides which show.
	 */
	@GameTest
	public void hintsAreOnePerPowerWithinTheBudget(GameTestHelper helper) {
		Map<String, String> ru = load(helper, "ru_ru");
		Pattern number = Pattern.compile("\\d+(?:,\\d+)?");
		for (MasterDef def : Masters.all()) {
			List<Integer> fileStages = Powers.masterGrants(def.id()).stream().map(PowerGrant::minStage).toList();
			helper.assertValueEqual(MasterHints.stages(def.path()), fileStages, Component.literal("hint stages of " + def.id() + " follow the grants of its file"));
			for (int n = 1; n <= fileStages.size(); n++) {
				String key = MasterHints.key(def.path(), n);
				String text = ru.get(key);
				helper.assertTrue(text != null && !text.isBlank(), "hint " + key + " exists");
				helper.assertFalse(ru.containsKey(MasterHints.key(def.path(), fileStages.size() + 1)), "no extra hint of " + def.id());
				List<String> lines = MasterHints.split(text);
				helper.assertTrue(lines.size() <= MasterHints.MAX_LINES, key + " has " + lines.size() + " lines");
				helper.assertTrue(lines.stream().noneMatch(l -> l.isBlank() || l.length() > 56), key + " lines are short: " + lines);
				// Percent signs are doubled in a template; the numbers are counted in the text as it is read
				String shown = PLACEHOLDER.matcher(text.replace("%%", "%")).replaceAll("");
				Matcher digits = number.matcher(shown);
				int numbers = 0;
				while (digits.find()) numbers++;
				helper.assertTrue(numbers <= MasterHints.MAX_NUMBERS, key + " has " + numbers + " numbers: " + text);
			}
			// The stage decides which hints show: stage 0 none, stage 1 the stage 1 powers, stage 3 all of them
			Function<String, String> template = ru::get;
			helper.assertValueEqual(MasterHints.lines(def, 0, Component::literal, template).size(), 0, Component.literal("no hint at stage 0 of " + def.id()));
			for (int stage = 1; stage <= 3; stage++) {
				long expected = 0;
				for (int n = 1; n <= fileStages.size(); n++) {
					if (fileStages.get(n - 1) <= stage) expected += MasterHints.split(ru.get(MasterHints.key(def.path(), n))).size();
				}
				List<Component> shown = MasterHints.lines(def, stage, Component::literal, template);
				helper.assertValueEqual((long) shown.size(), expected, Component.literal("hint lines of " + def.id() + " at stage " + stage));
				for (Component line : shown) {
					String text = line.getString();
					helper.assertTrue(!text.contains("%%") && !text.contains("$s") && !text.contains("veldar.master"), "a hint line is filled, its percent signs single: " + text);
				}
			}
		}
		helper.succeed();
	}

	private static List<String> render(MasterDef def) {
		return def.description(Component::keybind).stream().map(Component::getString).toList();
	}

	static List<String> usedKeys() {
		List<String> keys = new ArrayList<>(TOOLTIP_KEYS);
		keys.addAll(CRUCIBLE_KEYS);
		keys.add(MasterDef.KEY_X);
		keys.add(MasterDef.KEY_Z);
		for (SocketState state : SocketState.values()) keys.add(state.translationKey());
		for (int stage = 0; stage <= 3; stage++) keys.add(ArtifactData.stageKey(stage));
		keys.add(Notch.translationKey(Notch.ISSUED));
		keys.add(Notch.translationKey(Notch.FRAMED));
		keys.add(Notch.translationKey(Notch.SMITH));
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
			for (int n = 1; n <= MasterHints.stages(master.path()).size(); n++) keys.add(MasterHints.key(master.path(), n));
			keys.add(master.memory().unitKey());
			for (int tier = 1; tier <= MemoryDef.MAX_TIER; tier++) keys.add(master.memory().tierKey(tier));
		}
		keys.add(VeldarBlocks.LAST_HEARTH.getDescriptionId());
		// The obelisk of the module veldar-graves: its block name and the view title
		keys.add(GravesRegistry.GRAVE_BLOCK.getDescriptionId());
		keys.add(GraveMenu.TITLE_KEY);
		keys.add(VeldarItems.LAST_HEARTH.getDescriptionId());
		keys.add(VeldarItems.VELADIUM_INGOT.getDescriptionId());
		keys.add(VeldarItems.WIDE_DIG_UPGRADE.getDescriptionId());
		for (int line = 1; line <= HearthBlockItem.DESC_LINES; line++) keys.add(HearthBlockItem.descKey(line));
		keys.add(VeldarCreativeTab.TITLE_KEY);
		keys.add(VeldarTags.ARTIFACT_IMMUNE.getTranslationKey());
		keys.add(VeldarTags.REPAIRS_MASTER.getTranslationKey());
		// Notices and admin reports of the registry and the access rules (0.1.8); powers, cooldowns, memory (0.1.9)
		keys.addAll(Texts.KEYS);
		// Commands and help (0.1.11); the Hearth's lines are in Texts.KEYS, the dimension names it shows here (0.1.13)
		keys.addAll(CommandTexts.KEYS);
		keys.addAll(Texts.DIMENSION_KEYS);
		// The death obelisk's lines (0.2.7)
		keys.addAll(ObeliskTexts.KEYS);
		// The flask's settings, the Ether rite, the names of the signs (0.2.5)
		keys.addAll(HudTexts.KEYS);
		keys.addAll(RiteTexts.KEYS);
		keys.add(Notch.translationKey(Notch.AWAKENING));
		for (Identifier sign : SignIds.ALL) keys.add(Sign.nameKey(sign));
		for (dev.veldar.sign.Feedback feedback : dev.veldar.sign.Feedback.values()) keys.add(Sign.nameKey(feedback.id));
		for (PowerDef def : Powers.all()) keys.add(PowerDef.nameKey(def.id()));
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
