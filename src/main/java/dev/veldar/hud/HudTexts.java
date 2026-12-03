package dev.veldar.hud;

import java.util.List;

/**
 * Lang keys of the flask's settings (the client command /veldar hud, step 0.2.5: the lines the player reads when he sets
 * the corner, the number or the size) and of its line in the help. The names of the settings and of their values are the words
 * the player sees; the keys he types are the file's (HudConfig).
 */
public final class HudTexts {
	// The help's line for everyone
	public static final String HELP = "veldar.help.hud";
	// The names of the argument nodes of the command, which the client's usage line shows
	public static final String ARG_SETTING_NODE = "что";
	public static final String ARG_VALUE_NODE = "значение";
	// The placeholders of its command line, «<что> <значение>»
	public static final String ARG_SETTING = "veldar.help.arg.hud_setting";
	public static final String ARG_VALUE = "veldar.help.arg.hud_value";
	// Feedback of the command: the whole list, one setting changed, an unknown setting, a value that does not fit
	public static final String HEADER = "veldar.hud.header";
	public static final String LINE = "veldar.hud.line";
	public static final String SET = "veldar.hud.set";
	public static final String BAD_KEY = "veldar.hud.bad_key";
	public static final String BAD_VALUE = "veldar.hud.bad_value";
	public static final String NO_NUMBER = "veldar.hud.no_number";
	// Said after a setting that was taken but whose file could not be written
	public static final String NOT_SAVED = "veldar.hud.not_saved";
	// Said by the server when the command reaches it (a console, a command block): the settings live on the player's own client
	public static final String SERVER_SIDE = "veldar.hud.server_side";
	// The words for each setting (veldar.hud.key.<key>) and for each value (veldar.hud.value.<value>)
	public static final List<String> SETTINGS = List.of("corner", "offset_x", "offset_y", "text", "display", "reduce_motion", "scale");
	// What each setting takes, as the player may type it: the words of the file and the Russian ones that are taken for them; the
	// numbers (the offsets) take any whole number. The server completes them in the tree, the client reads them in HudConfig
	public static final java.util.Map<String, List<String>> WORDS = java.util.Map.of(
		"corner", List.of("bottom_right", "top_right", "bottom_left", "top_left", "левый_верхний", "левый_нижний", "правый_верхний", "правый_нижний"),
		"offset_x", List.of(),
		"offset_y", List.of(),
		"text", List.of("percent", "units", "off", "нет", "проценты", "числа"),
		"display", List.of("master_item", "always", "вещь", "всегда"),
		"reduce_motion", List.of("true", "false", "да", "нет", "вкл", "выкл"),
		"scale", List.of("auto", "1", "2", "авто"));
	public static final List<String> VALUES = List.of("bottom_right", "top_right", "bottom_left", "top_left", "percent", "units", "off",
		"master_item", "always", "true", "false", "auto");

	public static final List<String> KEYS;

	static {
		java.util.ArrayList<String> keys = new java.util.ArrayList<>(List.of(HELP, ARG_SETTING, ARG_VALUE, HEADER, LINE, SET, BAD_KEY, BAD_VALUE, NO_NUMBER, NOT_SAVED, SERVER_SIDE));
		for (String setting : SETTINGS) keys.add(key(setting));
		for (String value : VALUES) keys.add(value(value));
		KEYS = List.copyOf(keys);
	}

	private HudTexts() {
	}

	// «<что>» and «<значение>» as placeholders of the command line in the help
	public static net.minecraft.network.chat.Component argSetting() {
		return net.minecraft.network.chat.Component.translatable(ARG_SETTING);
	}

	public static net.minecraft.network.chat.Component argValue() {
		return net.minecraft.network.chat.Component.translatable(ARG_VALUE);
	}

	public static String key(String setting) {
		return "veldar.hud.key." + setting;
	}

	public static String value(String value) {
		return "veldar.hud.value." + value;
	}
}
