package dev.veldar.test;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.LongSupplier;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;

import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.level.GameType;

import net.fabricmc.fabric.api.entity.FakePlayer;
import net.fabricmc.fabric.api.gametest.v1.GameTest;

import dev.veldar.cooldown.CooldownService;
import dev.veldar.mana.DripService;
import dev.veldar.mana.DripService.Result;
import dev.veldar.mana.ManaRules;
import dev.veldar.mana.ManaService;
import dev.veldar.mana.ManaStats;
import dev.veldar.power.DripEntry;
import dev.veldar.power.GrantSource;
import dev.veldar.power.ManaClass;
import dev.veldar.power.PowerDef;
import dev.veldar.power.PowerGrant;
import dev.veldar.power.PowerKey;
import dev.veldar.power.PowerKind;
import dev.veldar.power.Powers;
import dev.veldar.power.table.PowerRules;
import dev.veldar.power.table.PowerTable;
import dev.veldar.power.table.PowerTableValidator;
import dev.veldar.text.Cues.Cue;

/**
 * Class П, the passives that pay by the drop (0.2.2, docs/dev/MANA_CORE.md, «Drops»): the price is a share of the full
 * reserve, a drop is paid only if the Ether left stays at or above the line, the line is the larger of 30% and the
 * remainder rule, a weak passive wakes only at the line plus 10% (no flicker), creative and spectator pay nothing, the
 * hourly line, the per-second price of the road, the coalesced payloads, the accounting, the switches of power_rules.json,
 * the drip numbers in the power files and their checks. The Железное Сердце at stage 1 (the Тяжёлый удар слабее, 4%)
 * carries the drops; at reserve 10 the line is 3.00 and a drop takes 0.40.
 */
public class DripGameTest {
	private static final Identifier HEAVY_HIT = TestUtil.id("heavy_hit");
	private static final Identifier CATCH_FALL = TestUtil.id("catch_fall");
	private static final Identifier BEATEN_PATH = TestUtil.id("beaten_path");
	private static final String HIT = "hit_taken";

	private static FakePlayer wearer(GameTestHelper helper) {
		FakePlayer p = ManaTestUtil.survivor(helper);
		p.setItemSlot(EquipmentSlot.CHEST, TestUtil.master(helper, "iron_heart", p.nameAndId(), 1));
		return p;
	}

	// A paid drop takes the share of the full reserve: 4% of 10 is 0.40, of 19 it is 0.76; the accounting has it
	@GameTest
	public void paidDropTakesAShare(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			FakePlayer p = wearer(helper);
			try (ManaTestUtil.Rig rig = new ManaTestUtil.Rig()) {
				ManaService.fill(p);
				helper.assertValueEqual(ManaService.drip(p, HEAVY_HIT, HIT), Result.PAID, Component.literal("paid"));
				helper.assertValueEqual(ManaService.centi(p), 960, Component.literal("0.40 of 10"));
				helper.assertValueEqual(ManaStats.spentCenti(p.getUUID(), HEAVY_HIT), 40L, Component.literal("accounting"));
				helper.assertFalse(DripService.isWeak(p, HEAVY_HIT), "still full strength");
				helper.assertTrue(CooldownService.ready(p, HEAVY_HIT), "a drop never starts a cooldown");

				p.getInventory().setItem(20, ManaTestUtil.tiered(helper, "dry_wind", p.nameAndId(), 1, 3));
				ManaService.fill(p);
				helper.assertValueEqual(ManaService.drip(p, HEAVY_HIT, HIT), Result.PAID, Component.literal("paid at reserve 19"));
				helper.assertValueEqual(ManaService.centi(p), 1824, Component.literal("0.76 of 19"));
				// Another trigger of another power: the Подхват's two landings, 5% and 9%
				ManaService.fill(p);
				ManaService.drip(p, CATCH_FALL, "landing_small");
				helper.assertValueEqual(ManaService.centi(p), 1900 - 95, Component.literal("5% of 19"));
				ManaService.fill(p);
				ManaService.drip(p, CATCH_FALL, "landing_big");
				helper.assertValueEqual(ManaService.centi(p), 1900 - 171, Component.literal("9% of 19"));
			} finally {
				ManaTestUtil.done(p);
			}
		}, "iron_heart", "dry_wind");
		helper.succeed();
	}

	// Never below the line: 500 drops from a full flask pay 17 times (to 3.20) and then stop, whatever comes after
	@GameTest
	public void neverBelowTheLine(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			FakePlayer p = wearer(helper);
			try (ManaTestUtil.Rig rig = new ManaTestUtil.Rig()) {
				ManaService.fill(p);
				int line = DripService.line(p);
				helper.assertValueEqual(line, 300, Component.literal("30% of 10"));
				int paid = 0;
				int lowest = ManaService.centi(p);
				for (int i = 0; i < 500; i++) {
					if (ManaService.drip(p, HEAVY_HIT, HIT) == Result.PAID) paid++;
					lowest = Math.min(lowest, ManaService.centi(p));
				}
				helper.assertValueEqual(paid, 17, Component.literal("paid drops"));
				helper.assertValueEqual(ManaService.centi(p), 320, Component.literal("the last paid drop leaves 3.20"));
				helper.assertTrue(lowest >= line, "the Ether went to " + lowest + ", under the line " + line);
				helper.assertTrue(DripService.isWeak(p, HEAVY_HIT), "weak from the first refused drop");
				helper.assertValueEqual(ManaStats.spentCenti(p.getUUID(), HEAVY_HIT), 680L, Component.literal("only the paid ones counted"));
			} finally {
				ManaTestUtil.done(p);
			}
		}, "iron_heart");
		helper.succeed();
	}

	/**
	 * Hysteresis: weak at the first refused drop, full again only at the line plus 10% of the reserve (4.00 here), however
	 * close to the line the Ether hovers. A passive that pays at 3.40 and is refused at 3.39 would flicker; this one does
	 * not: from 3.20 up to 3.99 every drop is refused, and the first paid one is at 4.00 or more.
	 */
	@GameTest
	public void wakesAtLinePlusTenPercent(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			FakePlayer p = wearer(helper);
			try (ManaTestUtil.Rig rig = new ManaTestUtil.Rig()) {
				ManaService.set(p, 320);
				helper.assertValueEqual(ManaService.drip(p, HEAVY_HIT, HIT), Result.WEAK, Component.literal("3.20 - 0.40 is under the line"));
				helper.assertTrue(DripService.isWeak(p, HEAVY_HIT), "weak");
				helper.assertValueEqual(DripService.wakeMargin(p), 100, Component.literal("10% of 10"));
				for (int centi = 321; centi < 400; centi++) {
					ManaService.set(p, centi);
					helper.assertValueEqual(ManaService.drip(p, HEAVY_HIT, HIT), Result.WEAK, Component.literal("still weak at " + centi));
					helper.assertValueEqual(ManaService.centi(p), centi, Component.literal("nothing taken while weak at " + centi));
				}
				ManaService.set(p, 400);
				helper.assertValueEqual(ManaService.drip(p, HEAVY_HIT, HIT), Result.PAID, Component.literal("awake at the line plus 10%"));
				helper.assertFalse(DripService.isWeak(p, HEAVY_HIT), "full again");
				helper.assertValueEqual(ManaService.centi(p), 360, Component.literal("and paid"));
			} finally {
				ManaTestUtil.done(p);
			}
		}, "iron_heart");
		helper.succeed();
	}

	/**
	 * A hundred seconds of regeneration against a drop every second: the passive is never paid again before the Ether is at
	 * 4.00 after a refusal, and it flips to weak and back only a few times (a flat 3.00 line would flip every five seconds).
	 */
	@GameTest
	public void noFlickerOverTime(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			FakePlayer p = wearer(helper);
			try (ManaTestUtil.Rig rig = new ManaTestUtil.Rig()) {
				ManaService.set(p, 330);
				Result last = Result.PAID;
				int flips = 0;
				for (int second = 0; second < 100; second++) {
					rig.second(p);
					int before = ManaService.centi(p);
					Result now = ManaService.drip(p, HEAVY_HIT, HIT);
					if (last == Result.WEAK && now == Result.PAID) {
						helper.assertTrue(before >= 400, "a weak passive woke at " + before + ", under the line plus 10%");
					}
					if (now != last) flips++;
					last = now;
					helper.assertTrue(ManaService.centi(p) >= 300 || now == Result.WEAK && before < 300, "the drop took the Ether under the line");
				}
				// 100 s at 0.08 a second against drops of 0.40: an awake passive pays two or three times per 13 s weak spell
				helper.assertTrue(flips <= 25, "flips: " + flips);
				helper.assertTrue(flips >= 4, "the run did go weak and awake more than once: " + flips);
			} finally {
				ManaTestUtil.done(p);
			}
		}, "iron_heart");
		helper.succeed();
	}

	/**
	 * The remainder rule raises the line: with the Калитка (12) ready in the loadout and a reserve of 19, the line is 12
	 * and not 30% of 19 (5.70). A drop of 0.76 is refused at 12.50; at 12.76 it is still refused, since the passive is weak
	 * until the Ether is at the line plus 10% of the reserve (13.90), and at 13.91 it is paid.
	 */
	@GameTest
	public void remainderRuleRaisesTheLine(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			FakePlayer p = wearer(helper);
			try (ManaTestUtil.Rig rig = new ManaTestUtil.Rig()) {
				p.getInventory().setItem(20, ManaTestUtil.tiered(helper, "dry_wind", p.nameAndId(), 1, 3));
				helper.assertValueEqual(DripService.line(p), 570, Component.literal("30% of 19 without an event"));
				p.setItemSlot(EquipmentSlot.HEAD, TestUtil.master(helper, "night_hag", p.nameAndId(), 2));
				helper.assertValueEqual(DripService.line(p), 1200, Component.literal("the Калитка's 12"));
				ManaService.set(p, 1250);
				helper.assertValueEqual(ManaService.drip(p, HEAVY_HIT, HIT), Result.WEAK, Component.literal("12.50 - 0.76 is under 12"));
				ManaService.set(p, 1276);
				// The flag is weak: it wakes at 12 + 1.9
				helper.assertValueEqual(ManaService.drip(p, HEAVY_HIT, HIT), Result.WEAK, Component.literal("weak until the margin"));
				ManaService.set(p, 1391);
				helper.assertValueEqual(ManaService.drip(p, HEAVY_HIT, HIT), Result.PAID, Component.literal("awake at 12 + 10% of 19"));
				helper.assertValueEqual(ManaService.centi(p), 1391 - 76, Component.literal("paid"));
			} finally {
				ManaTestUtil.done(p);
			}
		}, "iron_heart", "dry_wind", "night_hag");
		helper.succeed();
	}

	/**
	 * The edges of the rule to the hundredth (0.2.14): a drop that leaves the Ether exactly on the line is paid, one hundredth less is
	 * refused and nothing is taken; a weak passive stays weak one hundredth under line + wake and wakes on it, by a drop and by the
	 * once-per-second pass alike.
	 */
	@GameTest
	public void edgesOfTheRuleToTheHundredth(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			FakePlayer p = wearer(helper);
			try (ManaTestUtil.Rig rig = new ManaTestUtil.Rig()) {
				helper.assertValueEqual(DripService.line(p), 300, Component.literal("the line"));
				// 3.40 - 0.40 is exactly 3.00
				ManaService.set(p, 340);
				helper.assertValueEqual(ManaService.drip(p, HEAVY_HIT, HIT), Result.PAID, Component.literal("exactly on the line is paid"));
				helper.assertValueEqual(ManaService.centi(p), 300, Component.literal("and taken"));
				helper.assertFalse(DripService.isWeak(p, HEAVY_HIT), "full");
				// 3.39 - 0.40 is one hundredth under
				ManaService.set(p, 339);
				helper.assertValueEqual(ManaService.drip(p, HEAVY_HIT, HIT), Result.WEAK, Component.literal("one hundredth under the line is refused"));
				helper.assertValueEqual(ManaService.centi(p), 339, Component.literal("and nothing taken"));
				helper.assertTrue(DripService.isWeak(p, HEAVY_HIT), "weak");
				// The wake: 3.00 + 1.00
				ManaService.set(p, 399);
				helper.assertValueEqual(ManaService.drip(p, HEAVY_HIT, HIT), Result.WEAK, Component.literal("one hundredth under the wake"));
				ManaService.set(p, 400);
				helper.assertValueEqual(ManaService.drip(p, HEAVY_HIT, HIT), Result.PAID, Component.literal("on the wake"));
				helper.assertFalse(DripService.isWeak(p, HEAVY_HIT), "the flag is gone");
				helper.assertValueEqual(ManaService.centi(p), 360, Component.literal("and paid"));

				// The pass: a second adds 0.08, so 3.91 + 0.08 is 3.99 and 3.92 + 0.08 is 4.00
				ManaService.set(p, 100);
				ManaService.drip(p, HEAVY_HIT, HIT);
				helper.assertTrue(DripService.isWeak(p, HEAVY_HIT), "weak at 1.00");
				ManaService.set(p, 391);
				rig.second(p);
				helper.assertValueEqual(ManaService.centi(p), 399, Component.literal("one second"));
				helper.assertTrue(DripService.isWeak(p, HEAVY_HIT), "3.99 is still weak in the pass");
				ManaService.set(p, 392);
				rig.second(p);
				helper.assertValueEqual(ManaService.centi(p), 400, Component.literal("one second"));
				helper.assertFalse(DripService.isWeak(p, HEAVY_HIT), "4.00 wakes in the pass");
			} finally {
				ManaTestUtil.done(p);
			}
		}, "iron_heart");
		helper.succeed();
	}

	// Creative and spectator pay nothing and stay full, even with an empty flask
	@GameTest
	public void creativeAndSpectatorPayNothing(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			for (GameType mode : List.of(GameType.CREATIVE, GameType.SPECTATOR)) {
				FakePlayer p = TestUtil.fakePlayer(helper, mode);
				try (ManaTestUtil.Rig rig = new ManaTestUtil.Rig()) {
					ManaService.set(p, 0);
					rig.clear();
					helper.assertValueEqual(ManaService.drip(p, HEAVY_HIT, HIT), Result.PAID, Component.literal("paid for nothing in " + mode));
					helper.assertValueEqual(ManaService.centi(p), 0, Component.literal("nothing taken in " + mode));
					helper.assertFalse(DripService.isWeak(p, HEAVY_HIT), "never weak in " + mode);
					helper.assertValueEqual(ManaService.dripPerSecond(p, BEATEN_PATH, 0.30), Result.PAID, Component.literal("the road too in " + mode));
					helper.assertValueEqual(ManaStats.spentCenti(p.getUUID(), HEAVY_HIT), 0L, Component.literal("no accounting in " + mode));
					helper.assertValueEqual(rig.payloads(), List.of(), Component.literal("nothing told in " + mode));
				} finally {
					ManaTestUtil.done(p);
				}
			}
		});
		helper.succeed();
	}

	// An act the table does not price is not charged (and is logged): an unknown trigger, a power without drip numbers
	@GameTest
	public void unknownTriggerIsFree(GameTestHelper helper) {
		FakePlayer p = ManaTestUtil.survivor(helper);
		try {
			helper.assertValueEqual(ManaService.drip(p, HEAVY_HIT, "nonsense"), Result.PAID, Component.literal("unknown trigger"));
			helper.assertValueEqual(ManaService.drip(p, TestUtil.id("bulwark"), HIT), Result.PAID, Component.literal("a power with no drip numbers"));
			helper.assertValueEqual(ManaService.dripPerSecond(p, HEAVY_HIT, 0.30), Result.PAID, Component.literal("no per-second price"));
			helper.assertValueEqual(ManaService.centi(p), 1000, Component.literal("nothing taken"));
		} finally {
			ManaTestUtil.done(p);
		}
		helper.succeed();
	}

	/**
	 * The first fall into weak per power per real hour says one line in the action bar; falls within the hour say nothing,
	 * and an hour later it speaks again.
	 */
	@GameTest
	public void weakLineOncePerRealHour(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			TestUtil.Connected c = TestUtil.connect(helper);
			long[] wall = {5_000_000L};
			LongSupplier before = DripService.setWallClock(() -> wall[0]);
			try (ManaTestUtil.Rig rig = new ManaTestUtil.Rig()) {
				ServerPlayer p = c.player();
				p.setGameMode(GameType.SURVIVAL);
				p.setItemSlot(EquipmentSlot.CHEST, TestUtil.master(helper, "iron_heart", p.nameAndId(), 1));
				c.sent();
				CueLog.heard(p);
				ManaService.set(p, 320);
				helper.assertValueEqual(ManaService.drip(p, HEAVY_HIT, HIT), Result.WEAK, Component.literal("falls weak"));
				helper.assertValueEqual(CueLog.heard(p), List.of(Cue.NOT_ENOUGH), Component.literal("the cue"));
				helper.assertValueEqual(overlays(c.sent()), List.of(), Component.literal("and no line"));

				// Awake and weak again within the hour: silent
				ManaService.set(p, 400);
				helper.assertValueEqual(ManaService.drip(p, HEAVY_HIT, HIT), Result.PAID, Component.literal("awake"));
				ManaService.set(p, 320);
				c.sent();
				CueLog.heard(p);
				wall[0] += 3_599_999L;
				helper.assertValueEqual(ManaService.drip(p, HEAVY_HIT, HIT), Result.WEAK, Component.literal("weak again"));
				helper.assertValueEqual(CueLog.heard(p), List.of(), Component.literal("no second cue within the hour"));

				// An hour after the first
				ManaService.set(p, 400);
				ManaService.drip(p, HEAVY_HIT, HIT);
				ManaService.set(p, 320);
				c.sent();
				CueLog.heard(p);
				wall[0] += 1L;
				helper.assertValueEqual(ManaService.drip(p, HEAVY_HIT, HIT), Result.WEAK, Component.literal("weak a third time"));
				helper.assertValueEqual(CueLog.heard(p), List.of(Cue.NOT_ENOUGH), Component.literal("the cue after an hour"));
			} finally {
				DripService.setWallClock(before);
				c.leave();
				ManaStats.forget(c.player().getUUID());
			}
		}, "iron_heart");
		helper.succeed();
	}

	private static List<String> overlays(List<Object> sent) {
		return TestUtil.Connected.only(sent, ClientboundSystemChatPacket.class).stream().filter(ClientboundSystemChatPacket::overlay)
			.map(packet -> packet.content().getString()).toList();
	}

	/**
	 * The road by the second (Торная дорога): 0.7% of R x (bonus - 0.10) / 0.20 a second; nothing at +10% or less; the same
	 * line and flag as the drops.
	 */
	@GameTest
	public void perSecondFormula(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			FakePlayer p = ManaTestUtil.survivor(helper);
			try (ManaTestUtil.Rig rig = new ManaTestUtil.Rig()) {
				ManaService.fill(p);
				helper.assertValueEqual(ManaService.dripPerSecond(p, BEATEN_PATH, 0.30), Result.PAID, Component.literal("full bonus"));
				helper.assertValueEqual(ManaService.centi(p), 993, Component.literal("0.7% of 10 at +30%"));
				ManaService.fill(p);
				ManaService.dripPerSecond(p, BEATEN_PATH, 0.25);
				helper.assertValueEqual(ManaService.centi(p), 995, Component.literal("+25%: 0.0525 rounds to 0.05"));
				ManaService.fill(p);
				ManaService.dripPerSecond(p, BEATEN_PATH, 0.15);
				helper.assertValueEqual(ManaService.centi(p), 998, Component.literal("+15%: 0.0175 rounds to 0.02"));
				ManaService.fill(p);
				for (double bonus : new double[] {0.10, 0.05, 0.0, -0.2}) {
					helper.assertValueEqual(ManaService.dripPerSecond(p, BEATEN_PATH, bonus), Result.PAID, Component.literal("free at " + bonus));
				}
				helper.assertValueEqual(ManaService.centi(p), 1000, Component.literal("nothing taken at +10% or less"));
				helper.assertValueEqual(ManaStats.spentCenti(p.getUUID(), BEATEN_PATH), 7L + 5 + 2, Component.literal("accounting"));

				p.getInventory().setItem(20, ManaTestUtil.tiered(helper, "dry_wind", p.nameAndId(), 1, 3));
				ManaService.fill(p);
				ManaService.dripPerSecond(p, BEATEN_PATH, 0.30);
				helper.assertValueEqual(ManaService.centi(p), 1900 - 13, Component.literal("0.7% of 19 is 0.133"));

				// The line holds for the road as for the drops: from 6.00 a second of 0.13 would leave 5.87, over the line of 5.70
				// at reserve 19, and from 5.80 it would leave 5.67: refused and weak, nothing taken
				ManaService.set(p, 600);
				helper.assertValueEqual(ManaService.dripPerSecond(p, BEATEN_PATH, 0.30), Result.PAID, Component.literal("6.00 - 0.13 stays over 5.70"));
				ManaService.set(p, 580);
				helper.assertValueEqual(ManaService.dripPerSecond(p, BEATEN_PATH, 0.30), Result.WEAK, Component.literal("5.80 - 0.13 is under 5.70"));
				helper.assertValueEqual(ManaService.centi(p), 580, Component.literal("nothing taken"));
				helper.assertTrue(DripService.isWeak(p, BEATEN_PATH), "weak, as for the drops");
			} finally {
				ManaTestUtil.done(p);
			}
		}, "dry_wind");
		helper.succeed();
	}

	/** The switches of power_rules.json reach the drops: the line share, the wake share, the whole class off. */
	@GameTest
	public void rulesSwitches(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			FakePlayer p = wearer(helper);
			try (ManaTestUtil.Rig rig = new ManaTestUtil.Rig()) {
				// A line of 50% and a wake of 20%
				TestUtil.withTable(table -> rules(table, new PowerRules(2, 0.75, 0.60, 200, 0.50, 0.20, true, true)), () -> {
					helper.assertValueEqual(DripService.line(p), 500, Component.literal("50% of 10"));
					ManaService.set(p, 530);
					helper.assertValueEqual(ManaService.drip(p, HEAVY_HIT, HIT), Result.WEAK, Component.literal("5.30 - 0.40 is under 5.00"));
					ManaService.set(p, 699);
					helper.assertValueEqual(ManaService.drip(p, HEAVY_HIT, HIT), Result.WEAK, Component.literal("weak under 5 + 2"));
					ManaService.set(p, 700);
					helper.assertValueEqual(ManaService.drip(p, HEAVY_HIT, HIT), Result.PAID, Component.literal("awake at 5 + 2"));
				});
				// The class off: free, and never weak
				TestUtil.withTable(table -> rules(table, new PowerRules(2, 0.75, 0.60, 200, 0.30, 0.10, false, true)), () -> {
					ManaService.set(p, 0);
					helper.assertValueEqual(ManaService.drip(p, HEAVY_HIT, HIT), Result.PAID, Component.literal("switched off"));
					helper.assertValueEqual(ManaService.centi(p), 0, Component.literal("and free"));
				});
				// The remainder rule off: the line is the share alone
				TestUtil.withTable(table -> rules(table, new PowerRules(2, 0.75, 0.60, 200, 0.30, 0.10, true, false)), () -> {
					p.getInventory().setItem(20, ManaTestUtil.tiered(helper, "dry_wind", p.nameAndId(), 1, 3));
					p.setItemSlot(EquipmentSlot.HEAD, TestUtil.master(helper, "night_hag", p.nameAndId(), 2));
					helper.assertValueEqual(DripService.line(p), 570, Component.literal("30% of 19, no remainder"));
				});
			} finally {
				ManaTestUtil.done(p);
			}
		}, "iron_heart", "dry_wind", "night_hag");
		helper.succeed();
	}

	private static PowerTable rules(PowerTable table, PowerRules rules) {
		return new PowerTable(table.defs(), table.masters(), rules, table.revision());
	}

	/**
	 * Drops are coalesced: twenty in one tick make one payload, the rest wait for the second and go out together, flagged
	 * spent; over ten seconds of drains one payload per 20 ticks at most, never two inside a second.
	 */
	@GameTest
	public void coalescedPayloads(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			FakePlayer p = wearer(helper);
			try (ManaTestUtil.Rig rig = new ManaTestUtil.Rig()) {
				ManaService.fill(p);
				rig.advance(40);
				rig.clear();
				for (int i = 0; i < 10; i++) ManaService.drip(p, HEAVY_HIT, HIT);
				helper.assertValueEqual(rig.sent.size(), 1, Component.literal("ten drops in one tick: one payload"));
				helper.assertTrue(rig.sent.getFirst().payload().spent(), "flagged spent");
				helper.assertValueEqual(rig.sent.getFirst().payload().centi(), 960, Component.literal("the first drop's Ether"));
				rig.second(p);
				helper.assertValueEqual(rig.sent.size(), 2, Component.literal("the rest go out in the next second"));
				helper.assertTrue(rig.sent.get(1).payload().spent(), "that one is flagged spent too");
				helper.assertValueEqual(rig.sent.get(1).payload().centi(), ManaService.centi(p), Component.literal("with the Ether as it is then"));
				rig.second(p);
				helper.assertValueEqual(rig.sent.size(), 2, Component.literal("and then nothing"));

				// A drain every tick for ten seconds
				rig.clear();
				ManaService.fill(p);
				rig.clear();
				for (int tick = 0; tick < 200; tick++) {
					rig.advance(1);
					ManaService.drain(p, HEAVY_HIT, 1);
					if (tick % 20 == 19) ManaService.pass(p);
				}
				List<ManaTestUtil.Sent> spent = rig.sent.stream().filter(s -> s.payload().spent()).toList();
				helper.assertTrue(spent.size() >= 9 && spent.size() <= 11, "payloads in ten seconds of drains: " + spent.size());
				for (int i = 1; i < spent.size(); i++) {
					helper.assertTrue(spent.get(i).tick() - spent.get(i - 1).tick() >= 20, "two payloads " + (spent.get(i).tick() - spent.get(i - 1).tick()) + " ticks apart");
				}
			} finally {
				ManaTestUtil.done(p);
			}
		}, "iron_heart");
		helper.succeed();
	}

	/**
	 * The road class' seam (Вьюн, 0.3.8): drain takes up to what is asked, tells the caller when the flask ran dry, ignores
	 * the line, spares creative.
	 */
	@GameTest
	public void drainSeam(GameTestHelper helper) {
		FakePlayer p = ManaTestUtil.survivor(helper);
		FakePlayer creative = TestUtil.fakePlayer(helper, GameType.CREATIVE);
		try {
			ManaService.set(p, 250);
			helper.assertTrue(ManaService.drain(p, TestUtil.id("bindweed"), 100), "whole");
			helper.assertValueEqual(ManaService.centi(p), 150, Component.literal("100 taken, under the line"));
			helper.assertTrue(ManaService.drain(p, TestUtil.id("bindweed"), 150), "exactly what is left");
			helper.assertFalse(ManaService.drain(p, TestUtil.id("bindweed"), 50), "dry");
			helper.assertValueEqual(ManaService.centi(p), 0, Component.literal("never below 0"));
			helper.assertValueEqual(ManaStats.spentCenti(p.getUUID(), TestUtil.id("bindweed")), 250L, Component.literal("accounting"));
			ManaService.set(creative, 0);
			helper.assertTrue(ManaService.drain(creative, TestUtil.id("bindweed"), 500), "creative is spared");
		} finally {
			ManaTestUtil.done(p);
			ManaTestUtil.done(creative);
		}
		helper.succeed();
	}

	/**
	 * Time spent weak is counted per second for the passive the player carries, and stops when it wakes: three seconds under
	 * 4.00 are 60 ticks.
	 */
	@GameTest
	public void weakTimeIsCounted(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			FakePlayer p = wearer(helper);
			try (ManaTestUtil.Rig rig = new ManaTestUtil.Rig()) {
				ManaService.set(p, 320);
				ManaService.drip(p, HEAVY_HIT, HIT);
				helper.assertTrue(DripService.isWeak(p, HEAVY_HIT), "weak");
				for (int i = 0; i < 3; i++) rig.second(p);
				helper.assertValueEqual(ManaStats.weakTicks(p.getUUID(), HEAVY_HIT), 60L, Component.literal("three weak seconds"));
				// The climb to 4.00 wakes it in the pass, with no drop
				ManaService.set(p, 392);
				rig.second(p);
				helper.assertValueEqual(ManaService.centi(p), 400, Component.literal("one second adds 0.08"));
				helper.assertFalse(DripService.isWeak(p, HEAVY_HIT), "awake by the pass");
				long counted = ManaStats.weakTicks(p.getUUID(), HEAVY_HIT);
				rig.second(p);
				helper.assertValueEqual(ManaStats.weakTicks(p.getUUID(), HEAVY_HIT), counted, Component.literal("no longer counted"));
				helper.assertValueEqual(ManaStats.weakTicksBy(p.getUUID()), Map.of(HEAVY_HIT, counted), Component.literal("by power"));
			} finally {
				ManaTestUtil.done(p);
			}
		}, "iron_heart");
		helper.succeed();
	}

	/** The flags are not saved: a login and a death work them out again from the Ether (under the line: weak). */
	@GameTest
	public void flagsAreWorkedOutAgainOnLogin(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (ManaTestUtil.Rig rig = new ManaTestUtil.Rig()) {
				TestUtil.Connected c = TestUtil.connect(helper);
				TestUtil.Connected back = null;
				try {
					c.player().setGameMode(GameType.SURVIVAL);
					c.player().setItemSlot(EquipmentSlot.CHEST, TestUtil.master(helper, "iron_heart", c.player().nameAndId(), 1));
					helper.assertValueEqual(ManaService.centi(c.player()), 1000, Component.literal("a full flask at the first login"));
					ManaService.set(c.player(), 250);
					back = ManaTestUtil.relog(helper, c);
					back.player().setGameMode(GameType.SURVIVAL);
					back.player().setItemSlot(EquipmentSlot.CHEST, TestUtil.master(helper, "iron_heart", back.player().nameAndId(), 1));
					helper.assertValueEqual(ManaService.centi(back.player()), 250, Component.literal("kept"));
					// Under the line from the start: weak without a refused drop first
					ManaService.drip(back.player(), HEAVY_HIT, HIT);
					helper.assertTrue(DripService.isWeak(back.player(), HEAVY_HIT), "weak");
					helper.assertValueEqual(ManaService.centi(back.player()), 250, Component.literal("nothing was taken"));
				} finally {
					(back != null ? back : c).leave();
				}
			}
		}, "iron_heart");
		helper.succeed();
	}

	// ----- The drip numbers in the data

	/** The three shapes of the field in a power file, the refused ones, and the trip through the table's codec. */
	@GameTest
	public void dripCodec(GameTestHelper helper) {
		Identifier id = TestUtil.id("heavy_hit");
		PowerDef single = PowerDef.fileCodec(id).parse(JsonOps.INSTANCE, JsonParser.parseString(
			"{\"kind\":\"passive\",\"drip\":{\"trigger\":\"hit_taken\",\"share\":0.04}}")).getOrThrow();
		helper.assertValueEqual(single.drip(), List.of(new DripEntry.Triggered("hit_taken", 0.04)), Component.literal("an object"));
		PowerDef list = PowerDef.fileCodec(id).parse(JsonOps.INSTANCE, JsonParser.parseString(
			"{\"kind\":\"passive\",\"drip\":[{\"trigger\":\"a\",\"share\":0.05},{\"trigger\":\"b\",\"share\":0.09}]}")).getOrThrow();
		helper.assertValueEqual(list.drip(), List.of(new DripEntry.Triggered("a", 0.05), new DripEntry.Triggered("b", 0.09)), Component.literal("a list"));
		PowerDef road = PowerDef.fileCodec(id).parse(JsonOps.INSTANCE, JsonParser.parseString(
			"{\"kind\":\"passive\",\"drip\":{\"per_second_share\":0.007,\"scale\":0.2}}")).getOrThrow();
		helper.assertValueEqual(road.drip(), List.of(new DripEntry.PerSecond(0.007, 0.2)), Component.literal("per second"));
		helper.assertValueEqual(PowerDef.fileCodec(id).parse(JsonOps.INSTANCE, JsonParser.parseString("{\"kind\":\"passive\"}")).getOrThrow().drip(),
			List.of(), Component.literal("absent"));
		for (String bad : List.of("{\"trigger\":\"x\",\"share\":2}", "{\"trigger\":\"x\"}", "{\"share\":0.1}", "{\"per_second_share\":0.1,\"scale\":0}",
				"{\"per_second_share\":0.1}", "[]x", "7")) {
			JsonElement json;
			try {
				json = JsonParser.parseString("{\"kind\":\"passive\",\"drip\":" + bad + "}");
			} catch (RuntimeException e) {
				continue;
			}
			helper.assertTrue(PowerDef.fileCodec(id).parse(JsonOps.INSTANCE, json).isError(), "refused: " + bad);
		}

		// Through the wire form of the whole table (def with the id, always a list)
		for (PowerDef def : List.of(single, list, road)) {
			PowerDef back = PowerDef.CODEC.parse(JsonOps.INSTANCE, PowerDef.CODEC.encodeStart(JsonOps.INSTANCE, def).getOrThrow()).getOrThrow();
			helper.assertValueEqual(back, def, Component.literal("round trip"));
		}
		PowerDef shipped = Powers.def(CATCH_FALL).orElseThrow();
		helper.assertValueEqual(shipped.dripTrigger("landing_small"), Optional.of(new DripEntry.Triggered("landing_small", 0.05)), Component.literal("shipped small"));
		helper.assertValueEqual(shipped.dripTrigger("landing_big"), Optional.of(new DripEntry.Triggered("landing_big", 0.09)), Component.literal("shipped big"));
		helper.assertValueEqual(shipped.dripPerSecond(), Optional.empty(), Component.literal("no per-second price"));
		helper.assertValueEqual(Powers.def(BEATEN_PATH).orElseThrow().dripPerSecond(), Optional.of(new DripEntry.PerSecond(0.007, 0.2)), Component.literal("shipped road"));
		helper.succeed();
	}

	/** The new keys of power_rules.json: each alone, the defaults, the values refused, the round trip. */
	@GameTest
	public void rulesFileKeys(GameTestHelper helper) {
		helper.assertValueEqual(PowerRules.CODEC.parse(JsonOps.INSTANCE, JsonParser.parseString("{}")).getOrThrow(), PowerRules.DEFAULT, Component.literal("defaults"));
		helper.assertValueEqual(PowerRules.DEFAULT, new PowerRules(2, 0.75, 0.60, 200, 0.30, 0.10, true, true), Component.literal("the shipped values"));
		helper.assertValueEqual(PowerRules.CODEC.parse(JsonOps.INSTANCE, JsonParser.parseString("{\"drip.line_share\":0.4}")).getOrThrow().dripLineShare(), 0.4,
			Component.literal("line share"));
		helper.assertValueEqual(PowerRules.CODEC.parse(JsonOps.INSTANCE, JsonParser.parseString("{\"drip.wake_share\":0.2}")).getOrThrow().dripWakeShare(), 0.2,
			Component.literal("wake share"));
		helper.assertFalse(PowerRules.CODEC.parse(JsonOps.INSTANCE, JsonParser.parseString("{\"drip.enabled\":false}")).getOrThrow().dripEnabled(), "switch");
		helper.assertFalse(PowerRules.CODEC.parse(JsonOps.INSTANCE, JsonParser.parseString("{\"event_reserve\":false}")).getOrThrow().eventReserve(), "remainder switch");
		for (String bad : List.of("{\"drip.line_share\":1.5}", "{\"drip.wake_share\":-0.1}", "{\"drip.enabled\":3}", "{\"event_reserve\":\"x\"}")) {
			helper.assertTrue(PowerRules.CODEC.parse(JsonOps.INSTANCE, JsonParser.parseString(bad)).isError(), "refused: " + bad);
		}
		PowerRules odd = new PowerRules(3, 0.5, 0.4, 100, 0.2, 0.05, false, false);
		helper.assertValueEqual(PowerRules.CODEC.parse(JsonOps.INSTANCE, PowerRules.CODEC.encodeStart(JsonOps.INSTANCE, odd).getOrThrow()).getOrThrow(), odd,
			Component.literal("round trip"));
		helper.succeed();
	}

	/** A grant of the drop class whose power names no numbers is an error; numbers nobody reads are a warning. */
	@GameTest
	public void validatorChecksDripNumbers(GameTestHelper helper) {
		Identifier bare = TestUtil.id("bare_drip");
		Identifier lonely = TestUtil.id("lonely_numbers");
		Identifier wrong = TestUtil.id("wrong_class");
		Identifier master = TestUtil.id("iron_heart");
		Map<Identifier, PowerDef> defs = Map.of(
			bare, new PowerDef(bare, PowerKind.PASSIVE, Map.of()),
			lonely, new PowerDef(lonely, PowerKind.PASSIVE, Map.of(), Optional.empty(), Optional.empty(), false, List.of(new DripEntry.Triggered("x", 0.1))),
			wrong, new PowerDef(wrong, PowerKind.PASSIVE, Map.of(), Optional.empty(), Optional.empty(), false, List.of(new DripEntry.Triggered("x", 0.1))));
		PowerGrant grant = new PowerGrant(bare, GrantSource.MASTER, PowerKey.NONE, 10, List.of(), 1, 0, Map.of(), 0, Optional.of(ManaClass.DRIP));
		PowerGrant other = new PowerGrant(wrong, GrantSource.MASTER, PowerKey.NONE, 10, List.of(), 1, 0, Map.of(), 0, Optional.empty());
		PowerTableValidator.Result result = PowerTableValidator.validate(defs, Map.of(master, List.of(grant, other)), PowerRules.DEFAULT, Set.of(master), id -> true);
		long errors = result.problems().stream().filter(pr -> pr.level() == PowerTableValidator.Level.ERROR && pr.message().contains("bare_drip")).count();
		long warnings = result.problems().stream().filter(pr -> pr.level() == PowerTableValidator.Level.WARN && pr.message().contains("wrong_class")).count();
		long parked = result.problems().stream().filter(pr -> pr.message().contains("lonely_numbers")).count();
		helper.assertValueEqual(errors, 1L, Component.literal("the class without numbers: " + result.problems()));
		helper.assertValueEqual(warnings, 1L, Component.literal("numbers on a granted power of another class: " + result.problems()));
		helper.assertValueEqual(parked, 0L, Component.literal("numbers on a power no grant names are parked, no line: " + result.problems()));
		helper.assertValueEqual(result.errors(), 1, Component.literal("only that one error"));
		helper.succeed();
	}
}
