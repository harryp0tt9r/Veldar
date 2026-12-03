package dev.veldar.test;

import java.util.List;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.ParseResults;
import com.mojang.brigadier.suggestion.Suggestion;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.GameType;

import net.fabricmc.fabric.api.entity.FakePlayer;
import net.fabricmc.fabric.api.gametest.v1.GameTest;

import dev.veldar.hud.HudTexts;

/**
 * The server's side of the flask's settings command (0.2.5): /veldar hud is in the tree for everyone (the client answers it, the
 * server only knows it), the chat box completes the settings and then the words of the one typed, and a line that does reach the
 * server says where the settings live. The vocabulary the server completes is the one the client reads (the client test
 * compares the two).
 */
public class HudSettingsGameTest {
	private static List<String> suggestions(MinecraftServer server, CommandSourceStack source, String line) {
		CommandDispatcher<CommandSourceStack> dispatcher = server.getCommands().getDispatcher();
		ParseResults<CommandSourceStack> parse = dispatcher.parse(line, source);
		return dispatcher.getCompletionSuggestions(parse).join().getList().stream().map(Suggestion::getText).toList();
	}

	/** A plain player's lines parse to the end: no setting, a setting, a setting and a word (Russian ones too, and a negative number). */
	@GameTest
	public void everyoneMayTypeTheCommand(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		CommandSourceStack plain = p.createCommandSourceStack();
		for (String line : List.of("veldar hud", "veldar hud text", "veldar hud text units", "veldar hud text числа", "veldar hud offset_x -5", "veldar hud corner top_right",
				"veldar hud scale auto", "veldar hud nosuch whatever")) {
			helper.assertTrue(TestUtil.parses(server, plain, line), line + " parses for a plain player");
		}
		helper.assertFalse(TestUtil.parses(server, plain, "veldar hud text"+" "), "a space with nothing after the setting is not a value: parses only to the setting");
		helper.succeed();
	}

	/** A line that reaches the server (a console, a command block) is told the settings are the player's own, and fails. */
	@GameTest
	public void aLineThatReachesTheServerSaysWhereTheSettingsLive(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		CommandSourceStack plain = p.createCommandSourceStack();
		String expected = "[Наследие] Настройки флакона хранятся у игрока и меняются в самой игре: /veldar hud <что> <значение>.";
		for (String line : List.of("veldar hud", "veldar hud text", "veldar hud text units")) {
			TestUtil.Reply reply = TestUtil.command(server, plain, line);
			helper.assertFalse(reply.succeeded(), line + " does nothing on the server");
			helper.assertTrue(reply.lines().contains(expected), line + ": " + reply.lines());
		}
		helper.succeed();
	}

	/** The chat box completes the settings and then the words of the one typed. */
	@GameTest
	public void theTreeCompletesTheSettingsAndTheirWords(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		CommandSourceStack plain = p.createCommandSourceStack();
		helper.assertValueEqual(suggestions(server, plain, "veldar hud ").stream().sorted().toList(), HudTexts.SETTINGS.stream().sorted().toList(), Component.literal("the settings"));
		helper.assertValueEqual(suggestions(server, plain, "veldar hud te"), List.of("text"), Component.literal("a part of a setting"));
		for (String setting : HudTexts.SETTINGS) {
			helper.assertValueEqual(suggestions(server, plain, "veldar hud " + setting + " ").stream().sorted().toList(), HudTexts.WORDS.get(setting).stream().sorted().toList(),
				Component.literal("the words of " + setting));
		}
		helper.assertValueEqual(suggestions(server, plain, "veldar hud text pe"), List.of("percent"), Component.literal("a part of a word"));
		helper.assertValueEqual(suggestions(server, plain, "veldar hud nosuch "), List.of(), Component.literal("a setting that is not one has no words"));
		helper.assertTrue(HudTexts.WORDS.keySet().containsAll(HudTexts.SETTINGS) && HudTexts.WORDS.size() == HudTexts.SETTINGS.size(), "a vocabulary for every setting");
		helper.assertTrue(HudTexts.WORDS.get("offset_x").isEmpty() && HudTexts.WORDS.get("offset_y").isEmpty(), "the offsets take numbers, not words");
		helper.succeed();
	}
}
