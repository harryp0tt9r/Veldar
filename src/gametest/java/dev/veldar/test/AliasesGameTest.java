package dev.veldar.test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.suggestion.Suggestion;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;

import net.fabricmc.fabric.api.gametest.v1.GameTest;

import dev.veldar.command.ArtifactTarget;
import dev.veldar.command.MasterAliases;
import dev.veldar.command.ParsedTarget;
import dev.veldar.command.TargetArgument;
import dev.veldar.command.TargetOrAllArgument;
import dev.veldar.master.MasterDef;
import dev.veldar.master.Masters;

/**
 * The words the target arguments take (§8.2): the 55 Skript alias keys (10_registry.sk:122-134), the ids, the legacy
 * Skript ids and the Russian names, normalised as Skript did; hand and all words; the Hearth's keys answer with its
 * own command; anything else lists what there is, when the command runs (a parse error that wide would not fit under
 * the chat box). Through MasterAliases, the argument types and the commands.
 */
public class AliasesGameTest {
	// The Skript alias keys of the 10 masters, as the spec's table lists them (already normalised)
	private static final Map<String, String> SKRIPT_KEYS = new LinkedHashMap<>();
	// The Skript keys of Последний Очаг, which is no master
	private static final List<String> HEARTH_KEYS = List.of("последнийочаг", "очаг", "tvedirii", "тведир2", "тведирii");

	static {
		keys("iron_heart", "железноесердце", "сердце", "bjorn", "bjornhell", "biornhel", "бьернхель", "бьорнхель", "бьерн", "бьорн");
		keys("night_hag", "ночница", "гальмир", "галмир");
		keys("storm_petrel", "буревестник", "стридар");
		keys("starfall", "звездопад", "fialm", "fyalm", "фьяльм", "фьялм", "фялм");
		keys("dry_wind", "суховей", "валгрим");
		keys("snake_tongue", "змееуст", "eyrvar", "eirwar", "эйрвар", "ейрвар");
		keys("great_serpent", "полоз", "durnir", "dyurnir", "diurnir", "dirnir", "darnir", "дюрнир", "дурнир");
		keys("windfall", "бурелом", "khrodvar", "xrodvar", "хродвар");
		keys("earth_rumble", "гулземли", "гул", "скарвель", "скарвел");
		keys("lodestar", "путеводнаязвезда", "путеводная", "tvedir", "tvediri", "тведир", "тведир1", "тведирi");
	}

	private static void keys(String path, String... keys) {
		for (String key : keys) SKRIPT_KEYS.put(key, path);
	}

	@GameTest
	public void allSkriptKeysResolve(GameTestHelper helper) {
		helper.assertValueEqual(SKRIPT_KEYS.size() + HEARTH_KEYS.size(), 55, Component.literal("the Skript keys"));
		SKRIPT_KEYS.forEach((key, path) -> {
			expectMaster(helper, key, path);
			expectMaster(helper, key.toUpperCase(java.util.Locale.ROOT), path);
		});
		for (MasterDef def : Masters.all()) {
			expectMaster(helper, def.path(), def.path());
			expectMaster(helper, "veldar:" + def.path(), def.path());
			expectMaster(helper, def.path().toUpperCase(java.util.Locale.ROOT).replace('_', '-'), def.path());
			expectMaster(helper, def.legacyId(), def.path());
			expectMaster(helper, def.name(), def.path());
		}
		// Normalised like Skript: case, spaces, '-' and '_' and «ё»
		expectMaster(helper, "Бьёрнхель", "iron_heart");
		expectMaster(helper, "ЖЕЛЕЗНОЕ_сердце", "iron_heart");
		expectMaster(helper, "путеводная-звезда", "lodestar");
		expectMaster(helper, "Гул Земли", "earth_rumble");

		// Read from a command line: one word up to the space (Cyrillic too), or a quoted name of two words
		expectRead(helper, "Полоз Аня", "great_serpent", 5);
		expectRead(helper, "\"Путеводная Звезда\" Аня", "lodestar", 19);
		expectRead(helper, "'Гул Земли'", "earth_rumble", 11);
		expectRead(helper, "\"Железное Сердце\"", "iron_heart", 17);
		// Unquoted, a name of two words is two arguments: «Гул» is an alias of its own
		expectRead(helper, "Гул Земли", "earth_rumble", 3);

		// hand and all
		for (String hand : List.of("hand", "рука", "Рука", "вруке", "\"в руке\"", "HAND")) {
			helper.assertValueEqual(read(hand, false), ArtifactTarget.HELD, Component.literal(hand));
			helper.assertValueEqual(read(hand, true), ArtifactTarget.HELD, Component.literal(hand + " (or all)"));
		}
		for (String all : List.of("all", "все", "Всё", "ALL")) {
			helper.assertValueEqual(read(all, true), ArtifactTarget.ALL, Component.literal(all));
			helper.assertValueEqual(error(all, false), "Здесь нужна одна вещь, а не " + all + ".", Component.literal(all + " where one is needed"));
		}

		// The Hearth is no master: its keys name its own command with its real syntax, when the command runs
		List<String> hearth = new ArrayList<>(HEARTH_KEYS);
		hearth.addAll(List.of("tvedir2", "last_hearth", "veldar:last_hearth", "\"Последний Очаг\"", "Очаг"));
		for (String key : hearth) {
			helper.assertValueEqual(whenRun(key, false), "Последний Очаг выдаётся командой /veldar hearth give [ник].", Component.literal(key));
			helper.assertValueEqual(whenRun(key, true), "Последний Очаг выдаётся командой /veldar hearth give [ник].", Component.literal(key + " (or all)"));
		}

		// Anything else parses, and the command answers with what there is
		String ids = "iron_heart, night_hag, storm_petrel, starfall, dry_wind, snake_tongue, great_serpent, windfall, earth_rumble, lodestar";
		helper.assertValueEqual(whenRun("Меч", false), "Неизвестная вещь мастера: Меч. Доступны: " + ids + ", а также hand.", Component.literal("unknown"));
		helper.assertValueEqual(whenRun("\"Старый Меч\"", true), "Неизвестная вещь мастера: Старый Меч. Доступны: " + ids + ", а также hand, all.",
			Component.literal("unknown (or all)"));
		helper.assertValueEqual(whenRun("minecraft:great_serpent", false),
			"Неизвестная вещь мастера: minecraft:great_serpent. Доступны: " + ids + ", а также hand.", Component.literal("another namespace"));
		// Half-typed words of the approved forms («все», «рука») show no error while typed
		for (String partial : List.of("в", "вс", "р", "ру", "Меч")) {
			helper.assertValueEqual(read(partial, true), new ParsedTarget.Unknown(partial, true), Component.literal(partial + " parses"));
		}
		// No word at all is a parse error, and all where one thing is needed: it points at the start of the word
		helper.assertTrue(error("", false).startsWith("Неизвестная вещь мастера: . Доступны: "), "an empty word: " + error("", false));
		StringReader reader = new StringReader("give all");
		reader.setCursor(5);
		try {
			new TargetArgument().parse(reader);
			helper.fail("all parsed where one thing is needed");
		} catch (CommandSyntaxException e) {
			helper.assertTrue(e.getCursor() == 5 && "give all".equals(e.getInput()), "error context: " + e.getCursor() + " " + e.getInput());
		}

		// Through the commands
		MinecraftServer server = helper.getLevel().getServer();
		CommandSourceStack console = server.createCommandSourceStack();
		TestUtil.Reply info = TestUtil.command(server, console, "veldar info Бьёрнхель");
		helper.assertTrue(info.succeeded() && info.lines().getFirst().equals("[Наследие] Сведения: Железное Сердце"), "info by a Skript key: " + info);
		TestUtil.Reply quoted = TestUtil.command(server, console, "veldar info \"Путеводная Звезда\"");
		helper.assertTrue(quoted.succeeded() && quoted.lines().getFirst().equals("[Наследие] Сведения: Путеводная Звезда"), "quoted: " + quoted);
		// Answered when the command runs: one line, no parse context after it
		helper.assertValueEqual(TestUtil.command(server, console, "veldar info очаг"),
			new TestUtil.Reply(false, List.of("Последний Очаг выдаётся командой /veldar hearth give [ник].")), Component.literal("hearth"));
		helper.assertTrue(TestUtil.parses(server, console, "veldar info Меч"), "an unknown word parses");
		helper.assertValueEqual(TestUtil.command(server, console, "veldar info Меч"),
			new TestUtil.Reply(false, List.of("Неизвестная вещь мастера: Меч. Доступны: " + ids + ", а также hand.")), Component.literal("unknown"));
		helper.assertValueEqual(TestUtil.command(server, console, "veldar deny Меч " + TestUtil.known(server).name()),
			new TestUtil.Reply(false, List.of("Неизвестная вещь мастера: Меч. Доступны: " + ids + ", а также hand, all.")),
			Component.literal("unknown where all is taken"));
		helper.succeed();
	}

	// Suggestions: the ids, hand (not under give), all (second class only), the Russian names, a name of two words in
	// quotes; each parses to a target
	@GameTest
	public void suggestions(GameTestHelper helper) {
		List<String> one = suggest("", false);
		List<String> any = suggest("", true);
		for (MasterDef def : Masters.all()) {
			helper.assertTrue(one.contains(def.path()), "id " + def.path());
			String name = def.name().contains(" ") ? "\"" + def.name() + "\"" : def.name();
			helper.assertTrue(one.contains(name), "name " + name);
		}
		helper.assertTrue(one.contains("hand") && !one.contains("all") && any.contains("all"), "hand and all: " + one + " / " + any);
		helper.assertTrue(one.contains("\"Путеводная Звезда\"") && one.contains("Полоз"), "quoted and plain names: " + one);
		helper.assertValueEqual(one.size(), Masters.all().size() * 2 + 1, Component.literal("ids, names and hand"));
		for (String suggestion : any) {
			helper.assertTrue(read(suggestion, true) instanceof ArtifactTarget, "suggestion " + suggestion + " names a target");
		}
		helper.assertValueEqual(suggest("Пут", false), List.of("\"Путеводная Звезда\""), Component.literal("typed Пут"));
		helper.assertValueEqual(suggest("\"гул", false), List.of("\"Гул Земли\""), Component.literal("typed a quote"));
		helper.assertValueEqual(suggest("heart", false), List.of("iron_heart"), Component.literal("after an underscore"));
		helper.assertValueEqual(suggest("ру", false), List.of(), Component.literal("рука is taken, not suggested"));
		helper.assertValueEqual(suggest("x", false), List.of(), Component.literal("nothing fits"));

		// The dispatcher asks the argument type, as the client does; give takes a master by name only, also under execute
		MinecraftServer server = helper.getLevel().getServer();
		List<String> masters = one.stream().filter(s -> !s.equals("hand")).toList();
		for (String command : List.of("veldar give ", "execute run veldar give ")) {
			List<String> give = dispatched(server, command);
			helper.assertTrue(give.containsAll(masters) && give.size() == masters.size(), command + "suggests the masters only: " + give);
		}
		helper.assertValueEqual(dispatched(server, "veldar owner "), one, Component.literal("owner suggests hand too"));
		helper.assertValueEqual(dispatched(server, "veldar info "), one, Component.literal("info suggests hand too"));
		helper.assertTrue(dispatched(server, "veldar allow ").contains("all"), "allow suggests all");
		helper.succeed();
	}

	private static void expectMaster(GameTestHelper helper, String raw, String path) {
		try {
			ArtifactTarget target = MasterAliases.resolve(raw, false);
			helper.assertValueEqual(target, new ArtifactTarget.Master(TestUtil.def(path)), Component.literal(raw));
			helper.assertValueEqual(MasterAliases.resolve(raw, true), target, Component.literal(raw + " (or all)"));
		} catch (CommandSyntaxException e) {
			helper.fail(raw + " does not resolve: " + e.getMessage());
		}
	}

	// Reads the target off the start of the line with the argument type; the cursor stops at the end of the word
	private static void expectRead(GameTestHelper helper, String line, String path, int cursor) {
		StringReader reader = new StringReader(line);
		try {
			helper.assertValueEqual(new TargetArgument().parse(reader), new ArtifactTarget.Master(TestUtil.def(path)), Component.literal(line));
			helper.assertValueEqual(reader.getCursor(), cursor, Component.literal(line + " cursor"));
			helper.assertValueEqual(new TargetOrAllArgument().parse(new StringReader(line)), new ArtifactTarget.Master(TestUtil.def(path)),
				Component.literal(line + " (or all)"));
		} catch (CommandSyntaxException e) {
			helper.fail(line + " does not parse: " + e.getMessage());
		}
	}

	private static ParsedTarget read(String line, boolean allowAll) {
		try {
			return MasterAliases.parse(new StringReader(line), allowAll);
		} catch (CommandSyntaxException e) {
			throw new AssertionError(line + ": " + e.getMessage(), e);
		}
	}

	// The message of the parse error the word gives
	private static String error(String line, boolean allowAll) {
		try {
			ParsedTarget target = MasterAliases.parse(new StringReader(line), allowAll);
			return "parsed as " + target;
		} catch (CommandSyntaxException e) {
			return message(e);
		}
	}

	// What the command answers for a word that parses but names no target (TargetArgument.get)
	private static String whenRun(String line, boolean allowAll) {
		ParsedTarget target = read(line, allowAll);
		if (!(target instanceof ParsedTarget.Unknown unknown)) return "parsed as " + target;
		return message(MasterAliases.unknown(unknown));
	}

	private static String message(CommandSyntaxException e) {
		return Component.empty().append((Component) e.getRawMessage()).getString();
	}

	private static List<String> suggest(String typed, boolean allowAll) {
		return MasterAliases.suggest(new SuggestionsBuilder(typed, 0), true, allowAll).join().getList().stream().map(Suggestion::getText).toList();
	}

	private static List<String> dispatched(MinecraftServer server, String command) {
		var dispatcher = server.getCommands().getDispatcher();
		return dispatcher.getCompletionSuggestions(dispatcher.parse(command, server.createCommandSourceStack())).join().getList().stream()
			.map(Suggestion::getText).toList();
	}
}
