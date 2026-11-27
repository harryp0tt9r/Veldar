package dev.veldar.test;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.LevelBasedPermissionSet;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.level.GameType;

import net.fabricmc.fabric.api.entity.FakePlayer;
import net.fabricmc.fabric.api.gametest.v1.GameTest;

import dev.veldar.combat.CombatClock;
import dev.veldar.data.ManaGrowth;
import dev.veldar.data.VeldarAttachments;
import dev.veldar.mana.ManaRules;
import dev.veldar.mana.ManaService;
import dev.veldar.mana.ManaStats;

/**
 * The accounting of /veldar mana stats (0.2.14): the Ether that came in by source, the seconds in combat and the ones with a
 * full flask, the command that tells it, and the admin command that sets the growth of the reserve by hand.
 */
public class ManaStatsGameTest {
	private static final Identifier HEAVY_HIT = TestUtil.id("heavy_hit");
	private static final Identifier CATCH_FALL = TestUtil.id("catch_fall");

	private static CommandSourceStack admin(ServerPlayer player) {
		return player.createCommandSourceStack().withPermission(LevelBasedPermissionSet.GAMEMASTER);
	}

	// Only what really came in counts: the second adds the rate, a flask near the top gets what fits, a full one nothing
	@GameTest
	public void regenerationIsIncome(GameTestHelper helper) {
		FakePlayer p = ManaTestUtil.survivor(helper);
		try (ManaTestUtil.Rig rig = new ManaTestUtil.Rig()) {
			UUID id = p.getUUID();
			ManaService.set(p, 500);
			for (int i = 0; i < 10; i++) rig.second(p);
			helper.assertValueEqual(ManaStats.incomeCenti(id, ManaStats.Income.REGEN), 80L, Component.literal("ten seconds at 0.08"));
			helper.assertValueEqual(ManaService.centi(p), 580, Component.literal("the flask has what came in"));
			ManaService.set(p, 996);
			rig.second(p);
			helper.assertValueEqual(ManaStats.incomeCenti(id, ManaStats.Income.REGEN), 84L, Component.literal("a flask 0.04 short gets 0.04"));
			rig.second(p);
			rig.second(p);
			helper.assertValueEqual(ManaStats.incomeCenti(id, ManaStats.Income.REGEN), 84L, Component.literal("a full flask gets nothing"));
			// Commands and spending are not income
			ManaService.add(p, -300);
			ManaService.fill(p);
			helper.assertValueEqual(ManaStats.incomeCenti(id, ManaStats.Income.REGEN), 84L, Component.literal("a command is no regeneration"));
			helper.assertValueEqual(ManaStats.incomeCenti(id, ManaStats.Income.SLEEP), 0L, Component.literal("nor a sleep"));
		} finally {
			ManaTestUtil.done(p);
		}
		helper.succeed();
	}

	// Seconds of the combat clock, and how many of them began with a full flask
	@GameTest
	public void combatSecondsAndFullFlask(GameTestHelper helper) {
		Map<UUID, Long> combat = CombatClock.snapshot();
		FakePlayer p = ManaTestUtil.survivor(helper);
		try (ManaTestUtil.Rig rig = new ManaTestUtil.Rig()) {
			UUID id = p.getUUID();
			CombatClock.clear(p);
			ManaService.fill(p);
			for (int i = 0; i < 4; i++) rig.second(p);
			helper.assertValueEqual(ManaStats.combatSeconds(id), 0L, Component.literal("no fight, no seconds"));
			CombatClock.start(p);
			for (int i = 0; i < 5; i++) rig.second(p);
			helper.assertValueEqual(ManaStats.combatSeconds(id), 5L, Component.literal("five seconds of the fight"));
			helper.assertValueEqual(ManaStats.fullInCombatSeconds(id), 5L, Component.literal("all with a full flask"));
			ManaService.set(p, 500);
			for (int i = 0; i < 3; i++) rig.second(p);
			helper.assertValueEqual(ManaStats.combatSeconds(id), 8L, Component.literal("three more"));
			helper.assertValueEqual(ManaStats.fullInCombatSeconds(id), 5L, Component.literal("the flask was not full in them"));
			// The second that lifts the flask to the top began below it
			ManaService.set(p, 996);
			rig.second(p);
			helper.assertValueEqual(ManaStats.fullInCombatSeconds(id), 5L, Component.literal("it began at 9.96"));
			rig.second(p);
			helper.assertValueEqual(ManaStats.fullInCombatSeconds(id), 6L, Component.literal("and the next began full"));
			CombatClock.clear(p);
			rig.second(p);
			helper.assertValueEqual(ManaStats.combatSeconds(id), 10L, Component.literal("out of the fight: not counted"));
		} finally {
			CombatClock.restore(combat);
			ManaTestUtil.done(p);
		}
		helper.succeed();
	}

	// The report: five lines, the powers biggest first, the weak time and the cold share of combat in seconds
	@GameTest
	public void statsCommandTells(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		Map<UUID, Long> combat = CombatClock.snapshot();
		TestUtil.withMasters(helper, () -> {
			try (ManaTestUtil.Rig rig = new ManaTestUtil.Rig()) {
				String anya = TestUtil.player().name();
				TestUtil.Connected connected = TestUtil.connect(helper, anya);
				try {
					ServerPlayer p = connected.player();
					p.setGameMode(GameType.SURVIVAL);
					CommandSourceStack console = server.createCommandSourceStack();
					CombatClock.clear(p);
					ManaService.fill(p);
					String prefix = "[Наследие] " + anya + ": ";
					expect(helper, server, console, "veldar mana " + anya + " stats", prefix + "приход эфира - восстановление 0, сон 0; обелиск забрал 0.",
						prefix + "потрачено 0 - ничего.", prefix + "в бою 0 с, из них с полным флаконом 0 с (0%).", prefix + "вполсилы - ничего.",
						prefix + "холод 0 с (0%); озноб 0, стынь 0, пустота 0 с.");

					ManaService.spend(p, 250, HEAVY_HIT);
					ManaService.spend(p, 100, CATCH_FALL);
					ManaService.spend(p, 50, HEAVY_HIT);
					ManaService.leak(p, 30);
					CombatClock.start(p);
					ManaService.set(p, 1000);
					for (int i = 0; i < 4; i++) rig.second(p);
					ManaService.set(p, 250);
					rig.second(p);
					expect(helper, server, console, "veldar mana stats " + anya, prefix + "приход эфира - восстановление 0,08, сон 0; обелиск забрал 0,3.",
						prefix + "потрачено 4 - heavy_hit 3, catch_fall 1.", prefix + "в бою 5 с, из них с полным флаконом 4 с (80%).",
						prefix + "вполсилы - ничего.", prefix + "холод 1 с (20%); озноб 1, стынь 0, пустота 0 с.");
					// The admin's own report, without a name
					expect(helper, server, admin(p), "veldar mana stats", prefix + "приход эфира - восстановление 0,08, сон 0; обелиск забрал 0,3.",
						prefix + "потрачено 4 - heavy_hit 3, catch_fall 1.", prefix + "в бою 5 с, из них с полным флаконом 4 с (80%).",
						prefix + "вполсилы - ничего.", prefix + "холод 1 с (20%); озноб 1, стынь 0, пустота 0 с.");
					TestUtil.Reply console2 = TestUtil.command(server, console, "veldar mana stats");
					helper.assertTrue(!console2.succeeded() && console2.lines().getFirst().startsWith("Из консоли укажи ник:"), "console without a name: " + console2);
				} finally {
					CombatClock.restore(combat);
					connected.leave();
				}
			}
		});
		helper.succeed();
	}

	// The weak time of the passives is in the report, in seconds
	@GameTest
	public void statsCommandTellsWeakTime(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		TestUtil.withMasters(helper, () -> {
			try (ManaTestUtil.Rig rig = new ManaTestUtil.Rig()) {
				String anya = TestUtil.player().name();
				TestUtil.Connected connected = TestUtil.connect(helper, anya);
				try {
					ServerPlayer p = connected.player();
					p.setGameMode(GameType.SURVIVAL);
					p.setItemSlot(EquipmentSlot.CHEST, TestUtil.master(helper, "iron_heart", p.nameAndId(), 1));
					ManaService.set(p, 320);
					ManaService.drip(p, HEAVY_HIT, "hit_taken");
					for (int i = 0; i < 3; i++) rig.second(p);
					TestUtil.Reply reply = TestUtil.command(server, server.createCommandSourceStack(), "veldar mana " + anya + " stats");
					helper.assertValueEqual(reply.lines().get(3), "[Наследие] " + anya + ": вполсилы - heavy_hit 3 с.", Component.literal("weak time"));
				} finally {
					connected.leave();
				}
			}
		}, "iron_heart");
		helper.succeed();
	}

	// growth <rite> on|off sets one flag, growth clear all four; the reserve and the client follow at once
	@GameTest
	public void growthCommand(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		try (ManaTestUtil.Rig rig = new ManaTestUtil.Rig()) {
			String anya = TestUtil.player().name();
			TestUtil.Connected connected = TestUtil.connect(helper, anya);
			try {
				ServerPlayer p = connected.player();
				CommandSourceStack console = server.createCommandSourceStack();
				String prefix = "[Наследие] " + anya + ": ";
				ManaService.fill(p);
				rig.clear();
				expect(helper, server, console, "veldar mana " + anya + " growth awakening on", prefix + "обряд awakening - on, резерв теперь 18.");
				helper.assertTrue(VeldarAttachments.growth(p).awakening(), "the flag is set");
				helper.assertValueEqual(ManaRules.reserve(p), 18, Component.literal("10 + 8"));
				helper.assertTrue(rig.payloads().stream().anyMatch(payload -> payload.maxCenti() == 1800), "the client is told the new size");

				// A later rite has no gain in the data yet, but its flag is set all the same
				expect(helper, server, console, "veldar mana " + anya + " growth saturation on", prefix + "обряд saturation - on, резерв теперь 18.");
				helper.assertValueEqual(VeldarAttachments.growth(p), new ManaGrowth(true, true, false, false), Component.literal("two flags"));
				expect(helper, server, console, "veldar mana " + anya + " growth awakening off", prefix + "обряд awakening - off, резерв теперь 10.");
				helper.assertValueEqual(VeldarAttachments.growth(p), new ManaGrowth(false, true, false, false), Component.literal("only the second left"));
				helper.assertValueEqual(ManaRules.reserve(p), 10, Component.literal("a rite out of order adds nothing"));
				expect(helper, server, console, "veldar mana " + anya + " growth abyss on", prefix + "обряд abyss - on, резерв теперь 10.");
				expect(helper, server, console, "veldar mana " + anya + " growth ascension on", prefix + "обряд ascension - on, резерв теперь 10.");
				helper.assertValueEqual(VeldarAttachments.growth(p), new ManaGrowth(false, true, true, true), Component.literal("four rites, three flags"));
				expect(helper, server, console, "veldar mana " + anya + " growth awakening on", prefix + "обряд awakening - on, резерв теперь 18.");

				ManaService.fill(p);
				expect(helper, server, console, "veldar mana " + anya + " growth clear", prefix + "рост очищен, резерв теперь 10.");
				helper.assertValueEqual(VeldarAttachments.growth(p), ManaGrowth.EMPTY, Component.literal("all four cleared"));
				helper.assertValueEqual(ManaService.centi(p), 1000, Component.literal("the Ether is cut to the new reserve, never above it"));
				helper.assertTrue(rig.payloads().getLast().maxCenti() == 1000, "the client is told the size 10");

				for (String bad : List.of("growth", "growth foo on", "growth awakening", "growth awakening maybe", "growth clear now")) {
					TestUtil.Reply refused = TestUtil.command(server, console, "veldar mana " + anya + " " + bad);
					helper.assertFalse(refused.succeeded(), bad + " is refused: " + refused);
				}
				helper.assertValueEqual(VeldarAttachments.growth(p), ManaGrowth.EMPTY, Component.literal("refusals change nothing"));
				helper.assertFalse(TestUtil.parses(server, p.createCommandSourceStack(), "veldar mana " + anya + " growth clear"), "a plain player cannot");
			} finally {
				connected.leave();
			}
		}
		helper.succeed();
	}

	private static void expect(GameTestHelper helper, MinecraftServer server, CommandSourceStack source, String command, String... lines) {
		helper.assertValueEqual(TestUtil.command(server, source, command), new TestUtil.Reply(true, List.of(lines)), Component.literal(command));
	}
}
