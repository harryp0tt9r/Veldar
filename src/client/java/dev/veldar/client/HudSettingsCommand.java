package dev.veldar.client;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentUtils;
import net.minecraft.ChatFormatting;

import net.fabricmc.fabric.api.client.message.v1.ClientSendMessageEvents;

import dev.veldar.hud.HudConfig;
import dev.veldar.hud.HudTexts;
import dev.veldar.text.Texts;

/**
 * /veldar hud [&lt;что&gt; [&lt;значение&gt;]]: the flask's settings (HudConfig), answered in the chat of the player's own client with
 * no round trip. Without a setting it lists them all; with one, its value; with a value, it is set and the file written.
 * <p>
 * <b>Why it is not a Fabric client command.</b> Fabric runs a client command first and lets the line go on to the server only
 * when the client tree says «unknown command» or «could not parse» (ClientCommandInternals.isIgnoredException; checked with
 * Brigadier 1.3.11). A client root /veldar with only «hud» under it answers every other /veldar line (help, give, allow...) with
 * «Incorrect argument for command» (dispatcherUnknownArgument), which is not ignored: the server would never hear them. A
 * catch-all argument that forwards the line works but logs an ambiguity warning at every login, and Fabric's merge of the client
 * tree into the server's drops the children of a root both trees have, so the settings would not even complete. So the
 * server's tree has the node (HudCommand: completions, no red, the help) and this class listens to the line as it is sent
 * (ClientSendMessageEvents.ALLOW_COMMAND, which runs before the packet), answers it and cancels the sending. Every other line goes
 * on untouched.
 */
public final class HudSettingsCommand {
	private HudSettingsCommand() {
	}

	public static void register() {
		ClientSendMessageEvents.ALLOW_COMMAND.register(command -> !handle(command));
	}

	/** Whether the line (without its slash) is /veldar hud ...; if it is, it is answered here. */
	public static boolean handle(String command) {
		String[] words = command.strip().split("\\s+", 4);
		if (words.length < 2 || !words[0].equals(Texts.CMD_ROOT) || !words[1].equals(Texts.CMD_HUD)) return false;
		String key = words.length > 2 ? words[2] : null;
		String value = words.length > 3 ? words[3].strip() : null;
		for (Component line : answer(HudConfig.current(), key, value)) say(line);
		return true;
	}

	/** What the command says for this line, and the setting changed when it was a good one. */
	public static List<Component> answer(HudConfig config, String key, String value) {
		List<Component> out = new ArrayList<>();
		if (key == null) {
			out.add(Component.translatable(HudTexts.HEADER));
			for (HudConfig.Setting setting : HudConfig.Setting.values()) out.add(Component.translatable(HudTexts.LINE, name(setting), valueName(config, setting)));
			return out;
		}
		Optional<HudConfig.Setting> found = HudConfig.Setting.byKey(key);
		if (found.isEmpty()) {
			out.add(red(Component.translatable(HudTexts.BAD_KEY, key, settings())));
			return out;
		}
		HudConfig.Setting setting = found.get();
		if (value == null || value.isEmpty()) {
			out.add(Component.translatable(HudTexts.SET, name(setting), valueName(config, setting)));
			return out;
		}
		HudConfig next = config.with(setting, value);
		if (next == null) {
			out.add(red(setting.numeric() ? Component.translatable(HudTexts.NO_NUMBER, name(setting), value)
				: Component.translatable(HudTexts.BAD_VALUE, name(setting), value, choices(setting))));
			return out;
		}
		boolean saved = next.apply();
		out.add(Component.translatable(HudTexts.SET, name(setting), valueName(next, setting)));
		if (!saved) out.add(red(Component.translatable(HudTexts.NOT_SAVED)));
		return out;
	}

	private static void say(Component line) {
		Minecraft.getInstance().gui.hud.getChat().addClientSystemMessage(line);
	}

	private static Component red(Component line) {
		return Component.empty().append(line).withStyle(ChatFormatting.RED);
	}

	// ----- The words

	private static Component name(HudConfig.Setting setting) {
		return Component.translatable(HudTexts.key(setting.key()));
	}

	// The value as the player reads it: numbers as they are, words from the lang file
	private static Component valueName(HudConfig config, HudConfig.Setting setting) {
		String word = config.word(setting);
		if (setting.numeric() || word.equals("1") || word.equals("2")) return Component.literal(word);
		return Component.translatable(HudTexts.value(word));
	}

	private static Component settings() {
		List<Component> names = new ArrayList<>();
		for (HudConfig.Setting setting : HudConfig.Setting.values()) names.add(Component.literal(setting.key()));
		return ComponentUtils.formatList(names, Component.literal(", "));
	}

	// The words a setting takes, as the player can type them: the file's and the Russian ones that are taken for them
	private static Component choices(HudConfig.Setting setting) {
		List<Component> words = new ArrayList<>();
		for (String word : HudConfig.suggestions(setting)) words.add(Component.literal(word));
		return ComponentUtils.formatList(words, Component.literal(", "));
	}
}
