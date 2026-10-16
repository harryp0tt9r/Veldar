package dev.veldar.command;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

import org.jspecify.annotations.Nullable;

import com.mojang.brigadier.Message;
import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.exceptions.DynamicCommandExceptionType;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;

import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.network.chat.Component;

import dev.veldar.Veldar;
import dev.veldar.master.MasterDef;
import dev.veldar.master.Masters;
import dev.veldar.text.Texts;

/**
 * The words a target argument takes (§8.2), resolved the way Skript did (10_registry.sk:262-293): normalised (lowercase,
 * no space, '-' or '_', «ё» as «е», an optional veldar:), then looked up among the ids, the legacy Skript ids, the
 * Skript alias keys and the Russian names of the table. Pure functions of the table, so the client parses and suggests
 * exactly as the server does.
 */
public final class MasterAliases {
	private static final String NAMESPACE = Veldar.MOD_ID + ":";
	private static final List<String> HAND = List.of(Texts.TARGET_HAND, "рука", "вруке");
	private static final List<String> ALL = List.of(Texts.TARGET_ALL, "все");
	// Последний Очаг: its id, its Skript id and Skript keys. It is a block with a command of its own (0.1.13)
	private static final List<String> HEARTH = List.of("last_hearth", "tvedir2", "последнийочаг", "очаг", "tvedirii", "тведир2",
		"тведирii");

	// Brigadier errors carry the Russian message itself
	private static final DynamicCommandExceptionType ERROR = new DynamicCommandExceptionType(message -> (Message) message);

	private static volatile @Nullable Map<String, MasterDef> keys;

	private MasterAliases() {
	}

	public static String normalise(String raw) {
		String s = raw.toLowerCase(Locale.ROOT);
		if (s.startsWith(NAMESPACE)) s = s.substring(NAMESPACE.length());
		return Masters.normalise(s);
	}

	/**
	 * Reads one target: a quoted string («"Гул Земли"») or everything up to the next space, since Brigadier's unquoted
	 * strings take no Cyrillic. A word that names nothing is Unknown, answered when the command runs; only all where one
	 * thing is needed, and no word at all, fail here, pointing at the start of the word.
	 */
	public static ParsedTarget parse(StringReader reader, boolean allowAll) throws CommandSyntaxException {
		int start = reader.getCursor();
		String raw = readWord(reader);
		try {
			ParsedTarget target = read(raw, allowAll);
			if (raw.isEmpty() && target instanceof ParsedTarget.Unknown unknown) throw unknown(unknown);
			return target;
		} catch (CommandSyntaxException e) {
			reader.setCursor(start);
			throw ERROR.createWithContext(reader, e.getRawMessage());
		}
	}

	public static String readWord(StringReader reader) throws CommandSyntaxException {
		if (reader.canRead() && StringReader.isQuotedStringStart(reader.peek())) return reader.readQuotedString();
		int start = reader.getCursor();
		while (reader.canRead() && reader.peek() != ' ') reader.skip();
		return reader.getString().substring(start, reader.getCursor());
	}

	// The target a word names, or the error it gets when the command runs
	public static ArtifactTarget resolve(String raw, boolean allowAll) throws CommandSyntaxException {
		return switch (read(raw, allowAll)) {
			case ArtifactTarget target -> target;
			case ParsedTarget.Unknown unknown -> throw unknown(unknown);
		};
	}

	// The target a word names, or Unknown; all where one thing is needed is refused at once
	private static ParsedTarget read(String raw, boolean allowAll) throws CommandSyntaxException {
		String key = normalise(raw);
		MasterDef def = keys().get(key);
		if (def != null) return new ArtifactTarget.Master(def);
		if (matches(HAND, key)) return ArtifactTarget.HELD;
		if (matches(ALL, key)) {
			if (allowAll) return ArtifactTarget.ALL;
			throw ERROR.create(Component.translatable(CommandTexts.ONE_TARGET, raw));
		}
		return new ParsedTarget.Unknown(raw, allowAll);
	}

	// Why a word names no master: the Hearth has a command of its own; anything else gets the list of what there is
	public static CommandSyntaxException unknown(ParsedTarget.Unknown unknown) {
		if (matches(HEARTH, normalise(unknown.raw()))) {
			return ERROR.create(Component.translatable(CommandTexts.HEARTH, Texts.cmd(Texts.CMD_HEARTH, Texts.CMD_GIVE)));
		}
		List<String> ids = Masters.all().stream().map(MasterDef::path).toList();
		String also = unknown.allowAll() ? Texts.TARGET_HAND + ", " + Texts.TARGET_ALL : Texts.TARGET_HAND;
		return ERROR.create(Component.translatable(CommandTexts.UNKNOWN_MASTER, unknown.raw(), String.join(", ", ids), also));
	}

	/**
	 * The ids with the master's name as the tooltip, hand (not under give), all (second class only), then the Russian
	 * names: a name of two words in quotes, so the suggestion parses as one argument. A suggestion fits when the typed
	 * text (quote or not) starts it or one of its parts after '_'.
	 */
	public static CompletableFuture<Suggestions> suggest(SuggestionsBuilder builder, boolean hand, boolean allowAll) {
		String typed = builder.getRemaining().toLowerCase(Locale.ROOT);
		String bare = !typed.isEmpty() && StringReader.isQuotedStringStart(typed.charAt(0)) ? typed.substring(1) : typed;
		for (MasterDef def : Masters.all()) offer(builder, bare, def.path(), Component.translatable(def.nameKey()));
		if (hand) offer(builder, bare, Texts.TARGET_HAND, Component.translatable(CommandTexts.SUGGEST_HAND));
		if (allowAll) offer(builder, bare, Texts.TARGET_ALL, Component.translatable(CommandTexts.SUGGEST_ALL));
		for (MasterDef def : Masters.all()) offer(builder, bare, def.name().contains(" ") ? "\"" + def.name() + "\"" : def.name(), null);
		return builder.buildFuture();
	}

	public static List<String> examples() {
		return List.of("great_serpent", "Полоз", "\"Гул Земли\"", Texts.TARGET_HAND);
	}

	private static void offer(SuggestionsBuilder builder, String typed, String candidate, @Nullable Message tooltip) {
		String plain = candidate.replace("\"", "").toLowerCase(Locale.ROOT);
		if (plain.startsWith(typed) || SharedSuggestionProvider.matchesSubStr(typed, plain)) builder.suggest(candidate, tooltip);
	}

	private static boolean matches(List<String> words, String key) {
		for (String word : words) {
			if (normalise(word).equals(key)) return true;
		}
		return false;
	}

	// Normalised key -> master; built once from the table (after Masters.bootstrap)
	static Map<String, MasterDef> keys() {
		Map<String, MasterDef> built = keys;
		if (built != null) return built;
		Map<String, MasterDef> out = new LinkedHashMap<>();
		for (MasterDef def : Masters.all()) {
			List<String> words = new ArrayList<>(List.of(def.path(), def.legacyId(), def.name()));
			words.addAll(def.aliases());
			for (String word : words) {
				MasterDef before = out.put(normalise(word), def);
				if (before != null && before != def) throw new IllegalStateException("alias " + word + " of " + def.id() + " and " + before.id());
			}
		}
		if (out.isEmpty()) throw new IllegalStateException("aliases asked before Masters.bootstrap");
		for (List<String> reserved : List.of(HAND, ALL, HEARTH)) {
			for (String word : reserved) {
				if (out.containsKey(normalise(word))) throw new IllegalStateException("alias " + word + " is reserved");
			}
		}
		keys = Map.copyOf(out);
		return keys;
	}
}
