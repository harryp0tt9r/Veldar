package dev.veldar.hud;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;

import org.jspecify.annotations.Nullable;

import net.fabricmc.loader.api.FabricLoader;

import dev.veldar.Veldar;

/**
 * The player's own settings of the flask (docs/dev/MANA_CORE.md, «HUD: drop gauge», Config): a plain properties file in the
 * client's config folder, no screen. Keys: hud.corner (BOTTOM_RIGHT, TOP_RIGHT, BOTTOM_LEFT, TOP_LEFT), hud.offset_x and
 * hud.offset_y (GUI pixels), hud.text (percent, units, off), hud.display (master_item, always), hud.reduce_motion (true or
 * false: no blink, no pulse) and hud.scale (auto, 1, 2). A value that does not parse falls back to its default and a missing
 * or broken file is all defaults: nothing here ever throws at the game. The file is written when the command changes
 * something.
 * <p>
 * The command takes the keys without «hud.» and the values as the file spells them, case does not matter; the words the player
 * reads in Russian are accepted too (проценты, числа, нет, всегда, да).
 */
public record HudConfig(Corner corner, int offsetX, int offsetY, Text text, Display display, boolean reduceMotion, Scale scale) {
	public enum Corner {
		BOTTOM_RIGHT, TOP_RIGHT, BOTTOM_LEFT, TOP_LEFT;

		// The corners on the right put the number left of the flask; the ones on the left put it right of it
		public boolean right() {
			return this == BOTTOM_RIGHT || this == TOP_RIGHT;
		}

		public boolean bottom() {
			return this == BOTTOM_RIGHT || this == BOTTOM_LEFT;
		}
	}

	public enum Text {
		PERCENT, UNITS, OFF
	}

	public enum Display {
		MASTER_ITEM, ALWAYS
	}

	public enum Scale {
		AUTO, ONE, TWO
	}

	/** One setting of the command: its key and the words it takes (for a number setting, none). */
	public enum Setting {
		CORNER("corner", "bottom_right", "top_right", "bottom_left", "top_left"),
		OFFSET_X("offset_x"),
		OFFSET_Y("offset_y"),
		TEXT("text", "percent", "units", "off"),
		DISPLAY("display", "master_item", "always"),
		REDUCE_MOTION("reduce_motion", "true", "false"),
		SCALE("scale", "auto", "1", "2");

		private final String key;
		private final List<String> words;

		Setting(String key, String... words) {
			this.key = key;
			this.words = List.of(words);
		}

		public String key() {
			return key;
		}

		public List<String> words() {
			return words;
		}

		public boolean numeric() {
			return words.isEmpty();
		}

		public static Optional<Setting> byKey(String key) {
			String wanted = key.toLowerCase(Locale.ROOT);
			for (Setting setting : values()) {
				if (setting.key.equals(wanted)) return Optional.of(setting);
			}
			return Optional.empty();
		}
	}

	public static final HudConfig DEFAULT = new HudConfig(Corner.BOTTOM_RIGHT, 0, 0, Text.PERCENT, Display.MASTER_ITEM, false, Scale.AUTO);
	public static final int MAX_OFFSET = 1000;
	public static final String FILE = "veldar-hud.properties";

	// Russian words of the values, as the player reads them, onto the words of the file (per setting)
	private static final Map<Setting, Map<String, String>> ALIASES = Map.of(
		Setting.CORNER, Map.of("правый_нижний", "bottom_right", "правый_верхний", "top_right", "левый_нижний", "bottom_left", "левый_верхний", "top_left"),
		Setting.TEXT, Map.of("проценты", "percent", "числа", "units", "нет", "off"),
		Setting.DISPLAY, Map.of("вещь", "master_item", "всегда", "always"),
		Setting.REDUCE_MOTION, Map.of("да", "true", "нет", "false", "вкл", "true", "выкл", "false"),
		Setting.SCALE, Map.of("авто", "auto"));

	private static volatile HudConfig current = DEFAULT;
	private static volatile @Nullable Path file;

	/** The words that complete a setting in the command: the file's words and the Russian ones that are taken for them. */
	public static List<String> suggestions(Setting setting) {
		java.util.ArrayList<String> out = new java.util.ArrayList<>(setting.words());
		out.addAll(ALIASES.getOrDefault(setting, Map.of()).keySet().stream().sorted().toList());
		return out;
	}

	public HudConfig {
		offsetX = Math.max(-MAX_OFFSET, Math.min(MAX_OFFSET, offsetX));
		offsetY = Math.max(-MAX_OFFSET, Math.min(MAX_OFFSET, offsetY));
	}

	public static HudConfig current() {
		return current;
	}

	// ----- Reading and writing the file

	/** Where the file is: the client's config folder by default; a test points it elsewhere (null: the default again). */
	public static void useFile(@Nullable Path path) {
		file = path;
	}

	public static Path file() {
		Path chosen = file;
		return chosen != null ? chosen : FabricLoader.getInstance().getConfigDir().resolve(FILE);
	}

	/** Reads the file into the current settings; a missing or unreadable file is all defaults. Returns what is current now. */
	public static HudConfig reload() {
		HudConfig loaded = read(file());
		current = loaded;
		return loaded;
	}

	/** The settings of a file; the defaults when it is missing, empty or unreadable, and per key when a value does not parse. */
	public static HudConfig read(Path path) {
		if (!Files.isRegularFile(path)) return DEFAULT;
		Properties properties = new Properties();
		try (BufferedReader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
			properties.load(reader);
		} catch (IOException | RuntimeException e) {
			Veldar.LOGGER.warn("[Veldar] настройки флакона не прочитаны ({}), взяты по умолчанию", e.getMessage());
			return DEFAULT;
		}
		return parse(properties);
	}

	/** From properties: every key on its own, a bad value is the default of that key. */
	public static HudConfig parse(Properties properties) {
		HudConfig config = DEFAULT;
		for (Setting setting : Setting.values()) {
			String value = properties.getProperty("hud." + setting.key());
			if (value == null) continue;
			HudConfig next = config.with(setting, value.strip());
			if (next != null) config = next;
		}
		return config;
	}

	// Whether the file was written
	private boolean write(Path path) {
		Properties properties = new Properties();
		for (Setting setting : Setting.values()) properties.setProperty("hud." + setting.key(), get(setting));
		try {
			Path parent = path.getParent();
			if (parent != null) Files.createDirectories(parent);
			Path temp = path.resolveSibling(path.getFileName() + ".tmp");
			try (BufferedWriter writer = Files.newBufferedWriter(temp, StandardCharsets.UTF_8)) {
				properties.store(writer, "Veldar flask settings, see /veldar hud");
			}
			Files.move(temp, path, StandardCopyOption.REPLACE_EXISTING);
			return true;
		} catch (IOException | RuntimeException e) {
			Veldar.LOGGER.warn("[Veldar] настройки флакона не записаны: {}", e.getMessage());
			return false;
		}
	}

	/** Makes these the current settings and writes the file; false when it could not be written (the settings hold until the game ends). */
	public boolean apply() {
		current = this;
		return write(file());
	}

	// ----- One setting

	// The word of the file for a setting of this config
	public String get(Setting setting) {
		return switch (setting) {
			case CORNER -> corner.name();
			case OFFSET_X -> Integer.toString(offsetX);
			case OFFSET_Y -> Integer.toString(offsetY);
			case TEXT -> text.name().toLowerCase(Locale.ROOT);
			case DISPLAY -> display.name().toLowerCase(Locale.ROOT);
			case REDUCE_MOTION -> Boolean.toString(reduceMotion);
			case SCALE -> switch (scale) {
				case AUTO -> "auto";
				case ONE -> "1";
				case TWO -> "2";
			};
		};
	}

	// The same word as the command takes it: lower case
	public String word(Setting setting) {
		return get(setting).toLowerCase(Locale.ROOT);
	}

	/**
	 * This config with one setting changed to what the player typed (the file's word or a Russian one, any case); null when the
	 * value does not fit the setting.
	 */
	public @Nullable HudConfig with(Setting setting, String input) {
		String word = input.strip().toLowerCase(Locale.ROOT);
		if (!setting.numeric()) {
			// «top-left» and «top left» for «top_left»; a minus sign belongs to the numbers
			word = word.replace('-', '_').replace(' ', '_');
			word = ALIASES.getOrDefault(setting, Map.of()).getOrDefault(word, word);
		}
		if (setting.numeric()) {
			int number;
			try {
				number = Integer.parseInt(word.startsWith("+") ? word.substring(1) : word);
			} catch (NumberFormatException e) {
				return null;
			}
			if (number < -MAX_OFFSET || number > MAX_OFFSET) return null;
			return setting == Setting.OFFSET_X ? new HudConfig(corner, number, offsetY, text, display, reduceMotion, scale)
				: new HudConfig(corner, offsetX, number, text, display, reduceMotion, scale);
		}
		if (!setting.words().contains(word)) return null;
		return switch (setting) {
			case CORNER -> new HudConfig(Corner.valueOf(word.toUpperCase(Locale.ROOT)), offsetX, offsetY, text, display, reduceMotion, scale);
			case TEXT -> new HudConfig(corner, offsetX, offsetY, Text.valueOf(word.toUpperCase(Locale.ROOT)), display, reduceMotion, scale);
			case DISPLAY -> new HudConfig(corner, offsetX, offsetY, text, Display.valueOf(word.toUpperCase(Locale.ROOT)), reduceMotion, scale);
			case REDUCE_MOTION -> new HudConfig(corner, offsetX, offsetY, text, display, Boolean.parseBoolean(word), scale);
			case SCALE -> new HudConfig(corner, offsetX, offsetY, text, display, reduceMotion,
				word.equals("auto") ? Scale.AUTO : word.equals("1") ? Scale.ONE : Scale.TWO);
			default -> null;
		};
	}
}
