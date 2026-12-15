package dev.veldar.master;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;

import static java.util.Map.entry;

/**
 * The hints of the item tooltip (0.2.14): one entry per power of the master's file, in the file's order, in the lang keys
 * veldar.master.&lt;path&gt;.hint.&lt;n&gt;. A hint shows once the item's stage has reached the power's stage; its text may hold up
 * to three lines separated by «|» and carries at most four numbers (docs/MASTER_POWERS.md, the budget of a hint). The stages
 * here are the min_stage of the grants in data/veldar/veldar/master_powers, which the client cannot read; a server game test
 * pins the two together. The arguments of a hint: %1$s the X key, %2$s the Z key, %3$s the H key.
 */
public final class MasterHints {
	/** Lang key of the H mapping (it keeps the id of the first reserve key, so a saved binding survives). */
	public static final String KEY_H = "key.veldar.reserve_1";
	public static final int MAX_LINES = 3;
	public static final int MAX_NUMBERS = 4;

	private static final Map<String, List<Integer>> STAGES = Map.ofEntries(
		entry("iron_heart", List.of(1, 1, 2, 3)),
		entry("night_hag", List.of(1, 2, 3)),
		entry("storm_petrel", List.of(1, 2, 3)),
		entry("starfall", List.of(1, 2, 3)),
		entry("dry_wind", List.of(1, 2, 3)),
		entry("snake_tongue", List.of(1, 2, 3)),
		entry("great_serpent", List.of(1, 2, 3)),
		entry("windfall", List.of(1, 2, 3)),
		entry("earth_rumble", List.of(1, 1, 1, 2, 3)),
		entry("lodestar", List.of(1, 2, 3)));

	private MasterHints() {
	}

	/** The stage each hint of the master needs, in the order of its powers; empty for an unknown master. */
	public static List<Integer> stages(String path) {
		return STAGES.getOrDefault(path, List.of());
	}

	public static String key(String path, int n) {
		return "veldar.master." + path + ".hint." + n;
	}

	/**
	 * The lines to show under the stage lines for an item of this stage: the hints of the powers that sound at it, a line for each
	 * line of a hint. keyName turns a mapping's lang key into its argument, as MasterDef.description takes it. Fresh components on
	 * every call; the text is read from the game's language.
	 */
	public static List<Component> lines(MasterDef def, int stage, Function<String, Component> keyName) {
		return lines(def, stage, keyName, key -> Language.getInstance().getOrDefault(key));
	}

	/** As lines, the templates looked up by template (the lang file itself in a test). */
	public static List<Component> lines(MasterDef def, int stage, Function<String, Component> keyName, Function<String, String> template) {
		List<Component> out = new ArrayList<>();
		List<Integer> stages = stages(def.path());
		for (int n = 1; n <= stages.size(); n++) {
			if (stages.get(n - 1) > stage) continue;
			// A line of a hint is a template of its own: the arguments are numbered, so each line takes them without the others
			for (String line : split(template.apply(key(def.path(), n)))) {
				out.add(Component.translatableWithFallback(LINE_KEY, line, keyName.apply(MasterDef.KEY_X), keyName.apply(MasterDef.KEY_Z),
					keyName.apply(KEY_H)));
			}
		}
		return out;
	}

	/** The lines of a hint's text, split at «|». */
	public static List<String> split(String text) {
		return List.of(text.split("\\|"));
	}

	// No such key exists: the line is always its fallback
	private static final String LINE_KEY = "veldar.hint.line";
}
