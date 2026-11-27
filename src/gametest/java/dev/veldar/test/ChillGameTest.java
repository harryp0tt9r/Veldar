package dev.veldar.test;

import java.util.List;

import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.Attributes;

import net.fabricmc.fabric.api.entity.FakePlayer;
import net.fabricmc.fabric.api.gametest.v1.GameTest;

import dev.veldar.cooldown.CooldownService;
import dev.veldar.mana.ChillService;
import dev.veldar.mana.ManaRules;
import dev.veldar.mana.ManaService;
import dev.veldar.net.ManaPayload;
import dev.veldar.power.DispatchReport;
import dev.veldar.power.KeyPressHandler;
import dev.veldar.power.PowerKey;
import dev.veldar.power.table.PowerRules;
import dev.veldar.power.table.PowerTable;

/** Cold zones, their temporary penalties and the second wind (0.3.5). */
public class ChillGameTest {
	@GameTest
	public void zoneBoundaries(GameTestHelper helper) {
		helper.assertValueEqual(ManaRules.coldZone(300, 1000), ManaRules.ZONE_WARM, Component.literal("exactly 30% is warm"));
		helper.assertValueEqual(ManaRules.coldZone(299, 1000), ManaRules.ZONE_CHILL, Component.literal("below 30%"));
		helper.assertValueEqual(ManaRules.coldZone(100, 1000), ManaRules.ZONE_CHILL, Component.literal("exactly 10% and one unit is chill"));
		helper.assertValueEqual(ManaRules.coldZone(99, 1000), ManaRules.ZONE_FROST, Component.literal("below 10%"));
		helper.assertValueEqual(ManaRules.coldZone(99, 100), ManaRules.ZONE_VOID, Component.literal("below one unit takes priority"));
		helper.assertValueEqual(ManaRules.coldZone(100, 100), ManaRules.ZONE_WARM, Component.literal("one full unit is not void"));
		helper.assertValueEqual(ManaRules.coldZone(0, 1000), ManaRules.ZONE_VOID, Component.literal("zero"));
		helper.succeed();
	}

	@GameTest
	public void penaltiesScaleAndBedWarmthSuspendsThem(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			FakePlayer p = ManaTestUtil.survivor(helper);
			try (ManaTestUtil.Rig rig = new ManaTestUtil.Rig()) {
				p.getInventory().setItem(1, ManaTestUtil.tiered(helper, "great_serpent", p.nameAndId(), 1, 3));
				ManaService.set(p, 0);
				rig.second(p);
				double k = 4.0 / 35.0;
				assertAmount(helper, p.getAttribute(Attributes.MOVEMENT_SPEED), -0.18 * k, "void movement");
				assertAmount(helper, p.getAttribute(Attributes.ATTACK_SPEED), -0.15 * k, "void attack");
				assertAmount(helper, p.getAttribute(Attributes.BLOCK_BREAK_SPEED), -0.15 * k, "void breaking");

				ManaService.warm(p);
				ManaService.pass(p);
				helper.assertTrue(p.getAttribute(Attributes.MOVEMENT_SPEED).getModifier(ChillService.MOVEMENT) == null, "warmth removes movement");
				helper.assertTrue(p.getAttribute(Attributes.ATTACK_SPEED).getModifier(ChillService.ATTACK) == null, "warmth removes attack");
				helper.assertTrue(p.getAttribute(Attributes.BLOCK_BREAK_SPEED).getModifier(ChillService.BREAKING) == null, "warmth removes breaking");
				helper.assertTrue(rig.payloads().getLast().bedWarm(), "the client is told about warmth");
				rig.advance(ManaService.WARM_TICKS);
				ManaService.pass(p);
				helper.assertTrue(p.getAttribute(Attributes.MOVEMENT_SPEED).getModifier(ChillService.MOVEMENT) != null, "penalties return after 60 seconds");
				helper.assertFalse(rig.payloads().getLast().bedWarm(), "and the warmth flag goes");
			} finally {
				ManaTestUtil.done(p);
			}
		}, "great_serpent");
		helper.succeed();
	}

	@GameTest
	public void chillStrengthStartsAboveReserveFifteen(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			FakePlayer p = ManaTestUtil.survivor(helper);
			try {
				helper.assertValueEqual(ManaRules.coldStrength(p), 0.0, Component.literal("reserve 10"));
				p.getInventory().setItem(1, ManaTestUtil.tiered(helper, "great_serpent", p.nameAndId(), 1, 3));
				helper.assertTrue(Math.abs(ManaRules.coldStrength(p) - 4.0 / 35.0) < 1.0E-12, "reserve 19");
			} finally {
				ManaTestUtil.done(p);
			}
		}, "great_serpent");
		helper.succeed();
	}

	@GameTest
	public void secondWindThresholdFillAndHearth(GameTestHelper helper) {
		TestUtil.withTable(table -> rules(table, new PowerRules(2, 0.75, 0.60, 200, 0.30, 0.10, true, true, 10.0F, 64, 256, 6, 6,
			List.of(0.02, 0.01, 0.005), 20, 1.0, 10, 1.2, 0.90)), () -> {
			FakePlayer p = ManaTestUtil.survivor(helper);
			try {
				ManaService.set(p, 899);
				helper.assertTrue(ManaRules.secondWindOpen(p), "open at the configured reserve threshold");
				helper.assertTrue(ManaRules.secondWindActive(p), "below 90%");
				helper.assertValueEqual(ManaRules.rateTenths(p), 96, Component.literal("80 x 1.2"));
				ManaService.set(p, 900);
				helper.assertFalse(ManaRules.secondWindActive(p), "exactly 90% stops the bonus");
				helper.assertValueEqual(ManaRules.rateTenths(p), 80, Component.literal("base rate returns"));
				helper.assertTrue((dev.veldar.mana.ManaSync.payload(p, false).flags() & ManaPayload.FLAG_SECOND_WIND) != 0, "the open flag remains at full");
			} finally {
				ManaTestUtil.done(p);
			}
		});
		helper.succeed();
	}

	@GameTest
	public void paidPowersAreSilentInVoid(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			FakePlayer p = ManaTestUtil.survivor(helper);
			try {
				p.setItemSlot(EquipmentSlot.MAINHAND, TestUtil.master(helper, "great_serpent", p.nameAndId(), 2));
				ManaService.set(p, 0);
				DispatchReport report = KeyPressHandler.handle(p, PowerKey.X);
				helper.assertTrue(report != null, "the press is dispatched");
				helper.assertValueEqual(report.steps().getFirst().outcome(), DispatchReport.Outcome.NO_MANA, Component.literal("void refuses a paid power"));
				helper.assertValueEqual(ManaService.centi(p), 0, Component.literal("nothing is spent"));
				helper.assertValueEqual(CooldownService.remainingTicks(p, TestUtil.id("bindweed")), 0, Component.literal("no cooldown starts"));
				helper.assertFalse(ManaService.spend(p, 1, TestUtil.id("bindweed")), "direct power payment is refused too");
				helper.assertFalse(ManaService.drain(p, TestUtil.id("bindweed"), 1), "a paid road cannot run in void");
			} finally {
				ManaTestUtil.done(p);
			}
		}, "great_serpent");
		helper.succeed();
	}

	private static PowerTable rules(PowerTable table, PowerRules rules) {
		return new PowerTable(table.defs(), table.masters(), rules, table.revision());
	}

	private static void assertAmount(GameTestHelper helper, AttributeInstance attribute, double expected, String what) {
		double actual = attribute.getModifier(switch (what) {
			case "void movement" -> ChillService.MOVEMENT;
			case "void attack" -> ChillService.ATTACK;
			default -> ChillService.BREAKING;
		}).amount();
		helper.assertTrue(Math.abs(actual - expected) < 1.0E-12, what + ": " + actual + " != " + expected);
	}
}
