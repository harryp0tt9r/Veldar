package dev.veldar.test;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import net.minecraft.ChatFormatting;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.TextColor;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;

import net.fabricmc.fabric.api.entity.FakePlayer;
import net.fabricmc.fabric.api.gametest.v1.GameTest;

import dev.veldar.artifact.ArtifactMemory;
import dev.veldar.artifact.Artifacts;
import dev.veldar.item.VeldarComponents;
import dev.veldar.memory.MemoryCounter;
import dev.veldar.memory.MemoryDef;
import dev.veldar.memory.MemoryRules;
import dev.veldar.memory.MemoryService;
import dev.veldar.memory.MemoryService.Result;

// Memory writes (§5.6): tiers of the primary counter announced once per rise, saturation, the access gate, group defaults
public class MemoryGameTest {
	private static int ores(ItemStack stack) {
		return Artifacts.memory(stack).get(MemoryCounter.ORES_MINED);
	}

	@GameTest
	public void bumpAndTiers(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			ItemStack pick = TestUtil.master(helper, "great_serpent", p.nameAndId());
			p.setItemSlot(EquipmentSlot.MAINHAND, pick);
			MemoryDef def = TestUtil.def("great_serpent").memory();
			helper.assertValueEqual(List.of(def.counter(), def.t1(), def.t2(), def.t3()), List.<Object>of(MemoryCounter.ORES_MINED, 100, 1000, 5000),
				Component.literal("Полоз memory"));
			// Steps to just below and onto each threshold: one announcement per tier, none in between
			int[][] steps = {{99, 0}, {1, 1}, {899, 1}, {1, 2}, {3999, 2}, {1, 3}, {100, 3}};
			List<Result> results = new ArrayList<>();
			for (int[] step : steps) {
				results.add(MemoryService.bump(p, EquipmentSlot.MAINHAND, MemoryCounter.ORES_MINED, step[0]));
				helper.assertValueEqual(MemoryRules.tier(p.getMainHandItem()), step[1], Component.literal("tier after +" + step[0]));
			}
			helper.assertValueEqual(results, List.of(Result.BUMPED, Result.TIER_UP, Result.BUMPED, Result.TIER_UP, Result.BUMPED, Result.TIER_UP,
				Result.BUMPED), Component.literal("one announcement per rise"));
			helper.assertValueEqual(ores(p.getMainHandItem()), 5100, Component.literal("counted in place"));
			helper.assertTrue(p.getMainHandItem() == pick, "the live stack itself");

			// Another counter is kept but announces nothing
			helper.assertValueEqual(MemoryService.bump(p, EquipmentSlot.MAINHAND, MemoryCounter.KILLS, 5000), Result.BUMPED,
				Component.literal("not the primary counter"));
			helper.assertValueEqual(Artifacts.memory(pick).get(MemoryCounter.KILLS), 5000, Component.literal("other counter"));

			// Two tiers at once: one announcement, of the highest tier
			pick.set(VeldarComponents.MEMORY, ArtifactMemory.EMPTY);
			helper.assertValueEqual(MemoryService.bump(p, EquipmentSlot.MAINHAND, MemoryCounter.ORES_MINED, 1000), Result.TIER_UP,
				Component.literal("0 to tier 2"));
			helper.assertValueEqual(MemoryService.announcement(pick, def, 2).getString(), "[Наследие] Полоз: Глубина открывается легче.",
				Component.literal("announcement line"));

			// Saturation, and no negative memory (D22)
			pick.set(VeldarComponents.MEMORY, ArtifactMemory.EMPTY.set(MemoryCounter.ORES_MINED, Integer.MAX_VALUE - 5));
			helper.assertValueEqual(MemoryService.bump(p, EquipmentSlot.MAINHAND, MemoryCounter.ORES_MINED, 10), Result.BUMPED,
				Component.literal("up to the top"));
			helper.assertValueEqual(ores(pick), Integer.MAX_VALUE, Component.literal("saturated"));
			helper.assertValueEqual(MemoryService.bump(p, EquipmentSlot.MAINHAND, MemoryCounter.ORES_MINED, 10), Result.UNCHANGED,
				Component.literal("already at the top"));
			helper.assertValueEqual(MemoryService.bump(p, EquipmentSlot.MAINHAND, MemoryCounter.ORES_MINED, -10), Result.UNCHANGED,
				Component.literal("negative amount"));
			helper.assertValueEqual(ores(pick), Integer.MAX_VALUE, Component.literal("unchanged"));
		}, "great_serpent");
		helper.succeed();
	}

	/**
	 * What a rise looks like to the players: the holder gets one light purple action bar line and the resonance, a player
	 * next to them hears nothing, and a bump within a tier shows and sounds nothing.
	 */
	@GameTest
	public void announcedToHolderOnly(GameTestHelper helper) {
		TestUtil.Connected holder = TestUtil.connect(helper);
		TestUtil.Connected near = TestUtil.connect(helper);
		try {
			TestUtil.withMasters(helper, () -> {
				ServerPlayer p = holder.player();
				helper.assertTrue(near.player().distanceTo(p) < 1F, "the other player stands next to the holder");
				ItemStack pick = TestUtil.master(helper, "great_serpent", p.nameAndId());
				p.setItemSlot(EquipmentSlot.MAINHAND, pick);
				holder.sent();
				near.sent();

				helper.assertValueEqual(MemoryService.bump(p, EquipmentSlot.MAINHAND, MemoryCounter.ORES_MINED, 99), Result.BUMPED,
					Component.literal("within tier 0"));
				List<Object> quiet = holder.sent();
				helper.assertValueEqual(actionBar(quiet), List.of(), Component.literal("no line within a tier"));
				helper.assertValueEqual(sounds(quiet), List.of(), Component.literal("no sound within a tier"));

				helper.assertValueEqual(MemoryService.bump(p, EquipmentSlot.MAINHAND, MemoryCounter.ORES_MINED, 1), Result.TIER_UP,
					Component.literal("tier 1"));
				List<Object> sent = holder.sent();
				helper.assertValueEqual(actionBar(sent), List.of("[Наследие] Полоз: Камень узнаёт эту кирку."), Component.literal("one action bar line"));
				Component line = TestUtil.Connected.only(sent, ClientboundSystemChatPacket.class).stream().filter(ClientboundSystemChatPacket::overlay)
					.findFirst().orElseThrow().content();
				List<TextColor> colors = new ArrayList<>();
				line.visit((style, text) -> {
					if (text.contains("Камень")) colors.add(style.getColor());
					return Optional.empty();
				}, Style.EMPTY);
				helper.assertValueEqual(colors, List.of(TextColor.fromLegacyFormat(ChatFormatting.LIGHT_PURPLE)), Component.literal("light purple"));
				helper.assertValueEqual(sounds(sent), List.of("minecraft:block.amethyst_block.resonate 0.8 0.9"), Component.literal("the resonance"));
				helper.assertValueEqual(sounds(near.sent()), List.of(), Component.literal("heard by the holder only"));
			}, "great_serpent");
		} finally {
			holder.leave();
			near.leave();
		}
		helper.succeed();
	}

	private static List<String> actionBar(List<Object> sent) {
		return TestUtil.Connected.only(sent, ClientboundSystemChatPacket.class).stream().filter(ClientboundSystemChatPacket::overlay)
			.map(packet -> packet.content().getString()).toList();
	}

	private static List<String> sounds(List<Object> sent) {
		return TestUtil.Connected.only(sent, ClientboundSoundPacket.class).stream()
			.map(packet -> packet.getSound().value().location() + " " + packet.getVolume() + " " + packet.getPitch()).toList();
	}

	// Only the player the artifact answers to: a stranger, a twin, a blank, a plain item and an empty slot count nothing
	@GameTest
	public void gated(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			ItemStack foreign = TestUtil.master(helper, "great_serpent", TestUtil.player());
			p.setItemSlot(EquipmentSlot.MAINHAND, foreign);
			helper.assertValueEqual(MemoryService.bump(p, EquipmentSlot.MAINHAND, MemoryCounter.ORES_MINED, 100), Result.REFUSED,
				Component.literal("stranger"));
			helper.assertValueEqual(ores(foreign), 0, Component.literal("stranger's bump not counted"));

			ItemStack twin = TestUtil.master(helper, "night_hag", p.nameAndId());
			TestUtil.master(helper, "night_hag", p.nameAndId());
			p.setItemSlot(EquipmentSlot.HEAD, twin);
			helper.assertValueEqual(MemoryService.bump(p, EquipmentSlot.HEAD, MemoryCounter.MINUTES_WORN, 60), Result.REFUSED, Component.literal("twin"));
			helper.assertValueEqual(Artifacts.memory(twin).get(MemoryCounter.MINUTES_WORN), 0, Component.literal("twin's bump not counted"));

			ItemStack framed = TestUtil.framed(helper, Items.DIAMOND_SWORD, TestUtil.player());
			p.setItemSlot(EquipmentSlot.MAINHAND, framed);
			helper.assertValueEqual(MemoryService.bump(p, EquipmentSlot.MAINHAND, MemoryCounter.KILLS, 50), Result.REFUSED,
				Component.literal("someone else's player artifact"));
			helper.assertValueEqual(Artifacts.memory(framed).get(MemoryCounter.KILLS), 0, Component.literal("not counted"));

			p.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(TestUtil.def("great_serpent").item()));
			helper.assertValueEqual(MemoryService.bump(p, EquipmentSlot.MAINHAND, MemoryCounter.ORES_MINED, 1), Result.NOT_ARTIFACT,
				Component.literal("blank master"));
			helper.assertFalse(p.getMainHandItem().has(VeldarComponents.MEMORY), "nothing written on the blank");
			p.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.NETHERITE_PICKAXE));
			helper.assertValueEqual(MemoryService.bump(p, EquipmentSlot.MAINHAND, MemoryCounter.ORES_MINED, 1), Result.NOT_ARTIFACT,
				Component.literal("plain pickaxe"));
			p.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
			helper.assertValueEqual(MemoryService.bump(p, EquipmentSlot.MAINHAND, MemoryCounter.ORES_MINED, 1), Result.NOT_ARTIFACT,
				Component.literal("empty hand"));
		}, "great_serpent", "night_hag");
		helper.succeed();
	}

	// Player artifacts count with the group defaults: a framed sword kills 50/500/2500, a framed helmet hits 100/1000/5000
	@GameTest
	public void groupDefaults(GameTestHelper helper) {
		FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		ItemStack sword = TestUtil.framed(helper, Items.NETHERITE_SWORD, p.nameAndId());
		MemoryDef def = MemoryRules.def(sword).orElseThrow();
		helper.assertValueEqual(List.of(def.counter(), def.t1(), def.t2(), def.t3()), List.<Object>of(MemoryCounter.KILLS, 50, 500, 2500),
			Component.literal("weapon defaults"));
		p.setItemSlot(EquipmentSlot.MAINHAND, sword);
		helper.assertValueEqual(MemoryService.bump(p, EquipmentSlot.MAINHAND, MemoryCounter.KILLS, 49), Result.BUMPED, Component.literal("49 kills"));
		helper.assertValueEqual(MemoryService.bump(p, EquipmentSlot.MAINHAND, MemoryCounter.KILLS, 1), Result.TIER_UP, Component.literal("50 kills"));
		helper.assertValueEqual(MemoryRules.tier(sword), 1, Component.literal("sword tier"));
		helper.assertValueEqual(MemoryService.announcement(sword, def, 1).getString(), "[Наследие] " + sword.getHoverName().getString()
			+ ": Помнит первую победу.", Component.literal("group tier line"));

		ItemStack helmet = TestUtil.framed(helper, Items.NETHERITE_HELMET, p.nameAndId());
		p.setItemSlot(EquipmentSlot.HEAD, helmet);
		helper.assertValueEqual(MemoryService.bump(p, EquipmentSlot.HEAD, MemoryCounter.HITS_TAKEN, 100), Result.TIER_UP, Component.literal("100 hits"));
		helper.assertValueEqual(Artifacts.memory(helmet).get(MemoryCounter.HITS_TAKEN), 100, Component.literal("helmet hits"));
		helper.succeed();
	}

	// The command's write: no announcement, negatives become 0, the tier comes back
	@GameTest
	public void setWithoutAnnouncement(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			ItemStack pick = TestUtil.master(helper, "great_serpent", p.nameAndId());
			helper.assertValueEqual(MemoryService.set(pick, MemoryCounter.ORES_MINED, 1000), 2, Component.literal("tier after set"));
			helper.assertValueEqual(ores(pick), 1000, Component.literal("set value"));
			helper.assertValueEqual(MemoryService.set(pick, MemoryCounter.ORES_MINED, -5), 0, Component.literal("tier after a negative set"));
			helper.assertValueEqual(ores(pick), 0, Component.literal("no negative memory"));
			// The next bump from 0 announces as usual
			p.setItemSlot(EquipmentSlot.MAINHAND, pick);
			helper.assertValueEqual(MemoryService.bump(p, EquipmentSlot.MAINHAND, MemoryCounter.ORES_MINED, 100), Result.TIER_UP,
				Component.literal("bump after set"));
		}, "great_serpent");
		helper.succeed();
	}
}
