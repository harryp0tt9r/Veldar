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
import dev.veldar.item.VeldarTags;
import dev.veldar.memory.MemoryDef;
import dev.veldar.memory.MemoryRules;

// Both lang files hold the same Russian strings, with no Latin outside placeholders, and every key the code uses
public class LangGameTest {
	private static final Pattern PLACEHOLDER = Pattern.compile("%(\\d+\\$)?s");
	private static final Pattern LATIN = Pattern.compile("[A-Za-z]{2,}");

	// Keys of the client tooltip (ArtifactTooltip), which server tests cannot load
	private static final List<String> TOOLTIP_KEYS = List.of(
		"veldar.tooltip.master", "veldar.tooltip.artifact", "veldar.tooltip.owner", "veldar.tooltip.allowed",
		"veldar.tooltip.nobody", "veldar.tooltip.twin", "veldar.tooltip.sockets", "veldar.tooltip.memory",
		"veldar.tooltip.notches", "veldar.tooltip.notch_line", "veldar.tooltip.notches_more");

	@GameTest
	public void langIsRussian(GameTestHelper helper) {
		Map<String, String> ru = load(helper, "ru_ru");
		Map<String, String> en = load(helper, "en_us");
		helper.assertValueEqual(ru, en, Component.literal("en_us must hold the same Russian strings as ru_ru"));
		ru.forEach((key, value) -> {
			Matcher latin = LATIN.matcher(PLACEHOLDER.matcher(value).replaceAll(""));
			helper.assertFalse(latin.find(), "Latin in " + key + ": " + value);
		});
		for (String key : usedKeys()) {
			helper.assertTrue(ru.containsKey(key), "missing lang key " + key);
		}
		helper.succeed();
	}

	static List<String> usedKeys() {
		List<String> keys = new ArrayList<>(TOOLTIP_KEYS);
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
