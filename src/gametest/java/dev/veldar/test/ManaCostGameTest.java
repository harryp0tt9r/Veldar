package dev.veldar.test;

import java.util.List;
import java.util.Optional;

import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.players.NameAndId;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;

import net.fabricmc.fabric.api.entity.FakePlayer;
import net.fabricmc.fabric.api.gametest.v1.GameTest;

import dev.veldar.cooldown.CooldownService;
import dev.veldar.mana.ManaHooks;
import dev.veldar.mana.ManaRules;
import dev.veldar.mana.ManaService;
import dev.veldar.mana.ManaStats;
import dev.veldar.master.MasterService;
import dev.veldar.net.ManaPayload;
import dev.veldar.power.DispatchReport;
import dev.veldar.power.EffectResult;
import dev.veldar.power.KeyPressHandler;
import dev.veldar.power.Notice;
import dev.veldar.power.PowerContext;
import dev.veldar.power.PowerEffect;
import dev.veldar.power.PowerEffects;
import dev.veldar.power.PowerGrant;
import dev.veldar.power.PowerKey;
import dev.veldar.power.Powers;
import dev.veldar.power.table.PowerRules;
import dev.veldar.power.table.PowerTable;

/**
 * What a key press costs (0.2.2): the price is spent when the power fires and starts its cooldown, and only then; a
 * refusal spends nothing and starts nothing, and the refusals come in the order cooldown, Ether, remainder rule. The
 * price is cut to the reserve, free when 0, and the hook of the multiplier reaches it. The remainder rule keeps the Ether
 * of the cheapest ready event (or one reaction) of the loadout from a work power, and spares the events and the road
 * class. The shipped prices and rules are in force; powers answer with their stubs.
 */
public class ManaCostGameTest {
	private static final Identifier BINDWEED = TestUtil.id("bindweed");
	private static final Identifier PATROL = TestUtil.id("patrol");
	private static final Identifier WICKET = TestUtil.id("wicket");
	private static final Identifier BULWARK = TestUtil.id("bulwark");
	private static final Identifier TRENCH = TestUtil.id("trench");
	private static final Identifier PITFALL = TestUtil.id("pitfall");
	private static final Identifier RADUNITSA = TestUtil.id("radunitsa");
	private static final String STUB = ": пока не действует.";

	private static DispatchReport press(GameTestHelper helper, FakePlayer player, PowerKey key) {
		DispatchReport report = KeyPressHandler.handle(player, key);
		if (report == null) helper.fail("press of " + key + " was not dispatched");
		return report;
	}

	private static List<String> steps(DispatchReport report) {
		return report.steps().stream().map(s -> s.power().getPath() + " " + s.outcome()).toList();
	}

	// A tier-3 master of the player in the inventory: the reserve is 19 (the loadout sees only the hand and the armor)
	private static void reserveNineteen(GameTestHelper helper, FakePlayer p) {
		p.getInventory().setItem(20, ManaTestUtil.tiered(helper, "dry_wind", p.nameAndId(), 1, 3));
		helper.assertValueEqual(ManaRules.reserve(p), 19, Component.literal("reserve 19"));
	}

	/**
	 * The price is spent on success and the cooldown starts with it: Вьюн (stage 2, road class, 6) takes 6 of 10 and
	 * starts its lock; the client is told once, flagged spent; the accounting has the press.
	 */
	@GameTest
	public void successSpendsAndStartsTheCooldown(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			FakePlayer p = ManaTestUtil.survivor(helper);
			try (ManaTestUtil.Rig rig = new ManaTestUtil.Rig()) {
				p.setItemSlot(EquipmentSlot.MAINHAND, TestUtil.master(helper, "great_serpent", p.nameAndId(), 2));
				ManaService.fill(p);
				rig.clear();
				DispatchReport report = press(helper, p, PowerKey.X);
				helper.assertValueEqual(steps(report), List.of("bindweed FIRED"), Component.literal("steps"));
				helper.assertValueEqual(ManaService.centi(p), 400, Component.literal("6 of 10 spent"));
				helper.assertValueEqual(CooldownService.remainingTicks(p, BINDWEED), 160, Component.literal("the lock started"));
				helper.assertValueEqual(rig.payloads(), List.of(new ManaPayload(400, 1000, 8, (byte) 0, ManaPayload.FLAG_SPENT)),
					Component.literal("one payload, flagged spent"));
				helper.assertValueEqual(ManaStats.spentCenti(p.getUUID(), BINDWEED), 600L, Component.literal("accounting"));
			} finally {
				ManaTestUtil.done(p);
			}
		}, "great_serpent");
		helper.succeed();
	}

	/**
	 * A refusal spends nothing and starts nothing: 3.99 of 10 against a price of 6 -> «не хватает эфира (3 из 6)» (the
	 * Ether is shown in whole units rounded down), the Ether as it was, the cooldown ready, no payload, no accounting.
	 */
	@GameTest
	public void refusalSpendsNothing(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			FakePlayer p = ManaTestUtil.survivor(helper);
			try (ManaTestUtil.Rig rig = new ManaTestUtil.Rig()) {
				p.setItemSlot(EquipmentSlot.MAINHAND, TestUtil.master(helper, "great_serpent", p.nameAndId(), 2));
				ManaService.set(p, 399);
				rig.clear();
				DispatchReport report = press(helper, p, PowerKey.X);
				helper.assertValueEqual(steps(report), List.of("bindweed NO_MANA"), Component.literal("steps"));
				helper.assertValueEqual(report.line(), "[Наследие] Вьюн: не хватает эфира (3 из 6).", Component.literal("the single refusal"));
				helper.assertValueEqual(ManaService.centi(p), 399, Component.literal("nothing taken"));
				helper.assertTrue(CooldownService.ready(p, BINDWEED), "no cooldown");
				helper.assertValueEqual(rig.payloads(), List.of(), Component.literal("nothing told"));
				helper.assertValueEqual(ManaStats.spentCenti(p.getUUID(), BINDWEED), 0L, Component.literal("no accounting"));
				helper.assertTrue(report.fired().isEmpty(), "nothing fired");

				// Exactly the price is enough
				ManaService.set(p, 600);
				helper.assertValueEqual(steps(press(helper, p, PowerKey.X)), List.of("bindweed FIRED"), Component.literal("6 of 6"));
				helper.assertValueEqual(ManaService.centi(p), 0, Component.literal("spent to zero"));
			} finally {
				ManaTestUtil.done(p);
			}
		}, "great_serpent");
		helper.succeed();
	}

	// An effect that does not apply (or refuses beforehand) costs nothing: the price is spent with the cooldown
	@GameTest
	public void failedEffectCostsNothing(GameTestHelper helper) {
		PowerEffect refuses = ctx -> EffectResult.refused(Notice.actionBar(Component.literal("Не вышло.")));
		PowerEffect picky = new PowerEffect() {
			@Override
			public EffectResult precheck(PowerContext ctx) {
				return EffectResult.refused(Notice.actionBar(Component.literal("Рано.")));
			}

			@Override
			public EffectResult apply(PowerContext ctx) {
				return EffectResult.success();
			}
		};
		PowerEffect previous = PowerEffects.register(BINDWEED, refuses);
		try {
			TestUtil.withMasters(helper, () -> {
				FakePlayer p = ManaTestUtil.survivor(helper);
				try {
					p.setItemSlot(EquipmentSlot.MAINHAND, TestUtil.master(helper, "great_serpent", p.nameAndId(), 2));
					DispatchReport report = press(helper, p, PowerKey.X);
					helper.assertValueEqual(steps(report), List.of("bindweed REFUSED"), Component.literal("apply refused"));
					helper.assertValueEqual(ManaService.centi(p), 1000, Component.literal("nothing spent"));
					helper.assertTrue(CooldownService.ready(p, BINDWEED), "no cooldown");
					PowerEffects.register(BINDWEED, picky);
					helper.assertValueEqual(steps(press(helper, p, PowerKey.X)), List.of("bindweed REFUSED"), Component.literal("precheck refused"));
					helper.assertValueEqual(ManaService.centi(p), 1000, Component.literal("nothing spent either"));
				} finally {
					ManaTestUtil.done(p);
				}
			}, "great_serpent");
		} finally {
			PowerEffects.register(BINDWEED, previous);
		}
		helper.assertTrue(PowerEffects.isStub(BINDWEED), "the stub is back");
		helper.succeed();
	}

	// The order of refusals: the cooldown first, then the Ether, then the remainder rule
	@GameTest
	public void refusalPriority(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			FakePlayer p = ManaTestUtil.survivor(helper);
			try {
				reserveNineteen(helper, p);
				p.setItemSlot(EquipmentSlot.HEAD, TestUtil.master(helper, "night_hag", p.nameAndId(), 2));

				// Обход (work, 2) against the Калитка (event, 12): 1 is too little for the price, and the rule would refuse too -> the Ether
				ManaService.set(p, 100);
				DispatchReport poor = press(helper, p, PowerKey.X);
				helper.assertValueEqual(steps(poor), List.of("patrol NO_MANA"), Component.literal("Ether before the remainder rule"));
				helper.assertValueEqual(poor.line(), "[Наследие] Обход: не хватает эфира (1 из 2).", Component.literal("its line"));

				// 13: the price is there, the 12 kept for the Калитка are not
				ManaService.set(p, 1300);
				DispatchReport kept = press(helper, p, PowerKey.X);
				helper.assertValueEqual(steps(kept), List.of("patrol REMAINDER"), Component.literal("the remainder rule"));
				helper.assertValueEqual(kept.line(), "[Наследие] Обход: оставь эфир на Калитка (нужно 12).", Component.literal("its line"));
				helper.assertValueEqual(ManaService.centi(p), 1300, Component.literal("nothing taken"));
				helper.assertTrue(CooldownService.ready(p, PATROL), "no cooldown");

				// 14: 12 are left after the price
				ManaService.set(p, 1400);
				helper.assertValueEqual(steps(press(helper, p, PowerKey.X)), List.of("patrol FIRED"), Component.literal("exactly the kept amount"));
				helper.assertValueEqual(ManaService.centi(p), 1200, Component.literal("14 - 2"));
				helper.assertValueEqual(CooldownService.remainingTicks(p, PATROL), 400, Component.literal("the lock"));

				// On cooldown: the cooldown is said, not the Ether, however little there is
				ManaService.set(p, 100);
				DispatchReport cooling = press(helper, p, PowerKey.X);
				helper.assertValueEqual(steps(cooling), List.of("patrol ON_COOLDOWN"), Component.literal("the cooldown first"));
				helper.assertTrue(cooling.line().startsWith("[Наследие] Обход: "), "its line: " + cooling.line());
			} finally {
				ManaTestUtil.done(p);
			}
		}, "dry_wind", "night_hag");
		helper.succeed();
	}

	// An event is never held back by the remainder rule: the Калитка fires with exactly its price, leaving nothing
	@GameTest
	public void eventsAreNotSubjectToTheRule(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			FakePlayer p = ManaTestUtil.survivor(helper);
			try {
				reserveNineteen(helper, p);
				p.setItemSlot(EquipmentSlot.HEAD, TestUtil.master(helper, "night_hag", p.nameAndId(), 2));
				p.setItemSlot(EquipmentSlot.CHEST, TestUtil.master(helper, "iron_heart", p.nameAndId(), 2));
				ManaService.set(p, 1200);
				DispatchReport report = press(helper, p, PowerKey.Z);
				helper.assertValueEqual(steps(report), List.of("wicket FIRED", "bulwark NO_MANA"), Component.literal("the Калитка first, the Заслон cannot pay"));
				helper.assertValueEqual(ManaService.centi(p), 0, Component.literal("the Калитка took its 12"));
			} finally {
				ManaTestUtil.done(p);
			}
		}, "dry_wind", "night_hag", "iron_heart");
		helper.succeed();
	}

	/**
	 * Z with two events and Ether for one: the second is refused without being counted, and in the merged line its text is
	 * the short «мало эфира (0 из 10)»; alone the same refusal reads in full.
	 */
	@GameTest
	public void mergedZLine(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			FakePlayer p = ManaTestUtil.survivor(helper);
			try {
				p.setItemSlot(EquipmentSlot.HEAD, TestUtil.master(helper, "night_hag", p.nameAndId(), 2));
				p.setItemSlot(EquipmentSlot.CHEST, TestUtil.master(helper, "iron_heart", p.nameAndId(), 2));
				DispatchReport merged = press(helper, p, PowerKey.Z);
				helper.assertValueEqual(steps(merged), List.of("wicket FIRED", "bulwark NO_MANA"), Component.literal("steps"));
				helper.assertValueEqual(merged.line(), "[Наследие] Калитка" + STUB + " · Заслон: мало эфира (0 из 10)", Component.literal("the merged line"));
				helper.assertValueEqual(merged.fired(), List.of(WICKET), Component.literal("a refusal is not a firing"));
				helper.assertTrue(CooldownService.ready(p, BULWARK), "the refused power starts no cooldown");

				// Alone, with 3 of 10: the full form
				CooldownService.resetAll(p);
				ManaService.set(p, 300);
				p.setItemSlot(EquipmentSlot.HEAD, ItemStack.EMPTY);
				DispatchReport alone = press(helper, p, PowerKey.Z);
				helper.assertValueEqual(alone.line(), "[Наследие] Заслон: не хватает эфира (3 из 10).", Component.literal("a single refusal in full"));
			} finally {
				ManaTestUtil.done(p);
			}
		}, "night_hag", "iron_heart");
		helper.succeed();
	}

	/**
	 * The action bar holds about 427 px (the GUI width at the automatic scale; KB 90_mod.md 0.1.10): a merged Z line of two
	 * parts keeps the short refusal with its numbers, one of three or four folds every refusal for lack of Ether into one
	 * part where the first stood, «Калитка, Заслон: мало эфира», and a remainder refusal loses its amount in any merged line.
	 * A single refusal stays in full. The widths themselves are measured by the client test.
	 */
	@GameTest
	public void crowdedZLineFoldsTheLacks(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			FakePlayer p = ManaTestUtil.survivor(helper);
			try {
				reserveNineteen(helper, p);
				p.setItemSlot(EquipmentSlot.HEAD, TestUtil.master(helper, "night_hag", p.nameAndId(), 2));
				p.setItemSlot(EquipmentSlot.CHEST, TestUtil.master(helper, "iron_heart", p.nameAndId(), 2));
				p.setItemSlot(EquipmentSlot.LEGS, TestUtil.master(helper, "storm_petrel", p.nameAndId(), 2));
				p.setItemSlot(EquipmentSlot.FEET, TestUtil.master(helper, "starfall", p.nameAndId(), 2));
				ManaService.set(p, 0);

				DispatchReport four = press(helper, p, PowerKey.Z);
				helper.assertValueEqual(steps(four), List.of("wicket NO_MANA", "bulwark NO_MANA", "waymarks NO_MANA", "leap NO_MANA"), Component.literal("four refusals"));
				helper.assertValueEqual(four.line(), "[Наследие] Калитка, Заслон, Вешки, Скок: мало эфира", Component.literal("four refusals, one part"));
				p.setItemSlot(EquipmentSlot.LEGS, ItemStack.EMPTY);
				helper.assertValueEqual(press(helper, p, PowerKey.Z).line(), "[Наследие] Калитка, Заслон, Скок: мало эфира", Component.literal("three refusals, one part"));
				p.setItemSlot(EquipmentSlot.FEET, ItemStack.EMPTY);
				helper.assertValueEqual(press(helper, p, PowerKey.Z).line(), "[Наследие] Калитка: мало эфира (0 из 12) · Заслон: мало эфира (0 из 14)",
					Component.literal("two parts keep their numbers"));
				p.setItemSlot(EquipmentSlot.HEAD, ItemStack.EMPTY);
				helper.assertValueEqual(press(helper, p, PowerKey.Z).line(), "[Наследие] Заслон: не хватает эфира (0 из 14).",
					Component.literal("one refusal in full"));

				// The folded part stands where the first refusal stood, between the other kinds of parts: the Заслон cooling down
				p.setItemSlot(EquipmentSlot.HEAD, TestUtil.master(helper, "night_hag", p.nameAndId(), 2));
				p.setItemSlot(EquipmentSlot.LEGS, TestUtil.master(helper, "storm_petrel", p.nameAndId(), 2));
				p.setItemSlot(EquipmentSlot.FEET, TestUtil.master(helper, "starfall", p.nameAndId(), 2));
				ItemStack chest = p.getItemBySlot(EquipmentSlot.CHEST);
				CooldownService.start(PowerContext.of(p, chest, grant(chest, "bulwark")));
				ManaService.set(p, 500);
				DispatchReport mixed = press(helper, p, PowerKey.Z);
				helper.assertValueEqual(steps(mixed), List.of("wicket NO_MANA", "bulwark ON_COOLDOWN", "waymarks NO_MANA", "leap NO_MANA"), Component.literal("mixed"));
				helper.assertValueEqual(mixed.line(), "[Наследие] Калитка, Вешки, Скок: мало эфира · Заслон: 2 мин 30 с", Component.literal("folded where the first stood"));
				CooldownService.resetAll(p);

				// A remainder refusal: the Скок may not take the Ether the Калитка needs; in a merged line without the amount
				p.setItemSlot(EquipmentSlot.CHEST, ItemStack.EMPTY);
				p.setItemSlot(EquipmentSlot.LEGS, ItemStack.EMPTY);
				ManaService.set(p, 1000);
				DispatchReport two = press(helper, p, PowerKey.Z);
				helper.assertValueEqual(steps(two), List.of("wicket NO_MANA", "leap REMAINDER"), Component.literal("a lack and a remainder"));
				helper.assertValueEqual(two.line(), "[Наследие] Калитка: мало эфира (10 из 12) · Скок: оставь эфир на Калитка", Component.literal("two parts"));
				p.setItemSlot(EquipmentSlot.CHEST, TestUtil.master(helper, "iron_heart", p.nameAndId(), 2));
				helper.assertValueEqual(press(helper, p, PowerKey.Z).line(),
					"[Наследие] Калитка, Заслон: мало эфира · Скок: оставь эфир на Калитка", Component.literal("three parts: the lacks fold, the remainder stays"));
			} finally {
				ManaTestUtil.done(p);
			}
		}, "dry_wind", "night_hag", "iron_heart", "storm_petrel", "starfall");
		helper.succeed();
	}

	/**
	 * The price is cut to the reserve when above it (the Заслон costs 14 and the reserve is 10: all of it), free at 0 or with
	 * no class, and a reaction or a drop is not a key press' business. At least 1 when the price is above 0.
	 */
	@GameTest
	public void priceRules(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			FakePlayer p = ManaTestUtil.survivor(helper);
			try {
				p.setItemSlot(EquipmentSlot.CHEST, TestUtil.master(helper, "iron_heart", p.nameAndId(), 3));
				ItemStack chest = p.getItemBySlot(EquipmentSlot.CHEST);
				helper.assertValueEqual(ManaService.cost(p, grant(chest, "bulwark")), 10, Component.literal("14 cut to the reserve of 10"));
				helper.assertValueEqual(ManaService.cost(p, grant(chest, "surety")), 10, Component.literal("12 cut to 10"));
				helper.assertValueEqual(ManaService.cost(p, grant(chest, "tocsin")), 0, Component.literal("no class: free"));
				helper.assertValueEqual(ManaService.cost(p, grant(chest, "heavy_hit")), 0, Component.literal("a drop is paid by drip"));
				reserveNineteen(helper, p);
				helper.assertValueEqual(ManaService.cost(p, grant(chest, "bulwark")), 14, Component.literal("14 within a reserve of 19"));
				helper.assertValueEqual(ManaService.cost(p, grant(chest, "surety")), 12, Component.literal("12"));

				ItemStack hoe = TestUtil.master(helper, "earth_rumble", p.nameAndId(), 3);
				helper.assertValueEqual(ManaService.cost(p, grant(hoe, "radunitsa")), 0, Component.literal("a reaction is paid when it triggers"));
				helper.assertValueEqual(ManaService.cost(p, grant(hoe, "trench")), 3, Component.literal("a work power"));

				// A price of 0 in a class, and the multiplier hook: at least 1 above 0, up with a bigger factor, cut to the reserve
				ItemStack hag = TestUtil.master(helper, "night_hag", p.nameAndId(), 1);
				PowerGrant patrol = grant(hag, "patrol");
				PowerGrant free = new PowerGrant(patrol.power(), patrol.source(), patrol.key(), patrol.priority(), patrol.conditions(), patrol.minStage(),
					patrol.cooldownTicks(), patrol.params(), 0, patrol.manaClass());
				helper.assertValueEqual(ManaService.cost(p, free), 0, Component.literal("class work with a price of 0"));
				ManaHooks.CostMultiplier before = ManaHooks.setCostMultiplier((player, g) -> 0.1);
				try {
					helper.assertValueEqual(ManaService.cost(p, patrol), 1, Component.literal("2 x 0.1: at least 1"));
					helper.assertValueEqual(ManaService.cost(p, free), 0, Component.literal("a free power stays free"));
					ManaHooks.setCostMultiplier((player, g) -> 1.5);
					helper.assertValueEqual(ManaService.cost(p, patrol), 3, Component.literal("2 x 1.5"));
					ManaHooks.setCostMultiplier((player, g) -> 100.0);
					helper.assertValueEqual(ManaService.cost(p, patrol), 19, Component.literal("200 cut to the reserve of 19"));
				} finally {
					ManaHooks.setCostMultiplier(before);
				}
				helper.assertValueEqual(ManaService.cost(p, patrol), 2, Component.literal("the hook is neutral again"));
			} finally {
				ManaTestUtil.done(p);
			}
		}, "iron_heart", "dry_wind", "earth_rumble", "night_hag");
		helper.succeed();
	}

	private static PowerGrant grant(ItemStack stack, String power) {
		return Powers.grant(stack, TestUtil.id(power)).orElseThrow();
	}

	/**
	 * The multiplied price is rounded to the nearest unit, halves up (docs/MANA_ECONOMY.md, «Подпитка»: 14 -> 12, 11 -> 9).
	 * Each pin kills one other rule: 11 x 0.85 = 9.35 gives 9 (rounding up would say 10), 14 x 0.85 = 11.9 gives 12
	 * (rounding down would say 11), 2 x 1.25 = 2.5 gives 3 and 11 x 1.5 = 16.5 gives 17 (halves go up, not to even or down).
	 */
	@GameTest
	public void multiplierIsRoundedToTheNearestUnit(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			FakePlayer p = ManaTestUtil.survivor(helper);
			ManaHooks.CostMultiplier before = ManaHooks.setCostMultiplier(null);
			try {
				reserveNineteen(helper, p);
				PowerGrant flare = grant(TestUtil.master(helper, "lodestar", p.nameAndId(), 3), "flare");
				PowerGrant bulwark = grant(TestUtil.master(helper, "iron_heart", p.nameAndId(), 3), "bulwark");
				PowerGrant patrol = grant(TestUtil.master(helper, "night_hag", p.nameAndId(), 1), "patrol");
				helper.assertValueEqual(List.of(flare.mana(), bulwark.mana(), patrol.mana()), List.of(11, 14, 2), Component.literal("the shipped prices"));

				ManaHooks.setCostMultiplier((player, g) -> 0.85);
				helper.assertValueEqual(ManaService.cost(p, flare), 9, Component.literal("11 x 0.85 = 9.35"));
				helper.assertValueEqual(ManaService.cost(p, bulwark), 12, Component.literal("14 x 0.85 = 11.9"));
				helper.assertValueEqual(ManaService.cost(p, patrol), 2, Component.literal("2 x 0.85 = 1.7"));
				ManaHooks.setCostMultiplier((player, g) -> 1.25);
				helper.assertValueEqual(ManaService.cost(p, patrol), 3, Component.literal("2 x 1.25 = 2.5: halves up"));
				helper.assertValueEqual(ManaService.cost(p, bulwark), 18, Component.literal("14 x 1.25 = 17.5"));
				helper.assertValueEqual(ManaService.cost(p, flare), 14, Component.literal("11 x 1.25 = 13.75"));
				ManaHooks.setCostMultiplier((player, g) -> 1.5);
				helper.assertValueEqual(ManaService.cost(p, flare), 17, Component.literal("11 x 1.5 = 16.5: up, as the Тишь says"));
			} finally {
				ManaHooks.setCostMultiplier(before);
				ManaTestUtil.done(p);
			}
		}, "iron_heart", "dry_wind", "night_hag", "lodestar");
		helper.succeed();
	}

	// The hook reaches the press: the Обход takes 3 with a factor of 1.5
	@GameTest
	public void multiplierHookIsCharged(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			FakePlayer p = ManaTestUtil.survivor(helper);
			ManaHooks.CostMultiplier before = ManaHooks.setCostMultiplier((player, g) -> 1.5);
			try {
				p.setItemSlot(EquipmentSlot.HEAD, TestUtil.master(helper, "night_hag", p.nameAndId(), 1));
				helper.assertValueEqual(steps(press(helper, p, PowerKey.X)), List.of("patrol FIRED"), Component.literal("fired"));
				helper.assertValueEqual(ManaService.centi(p), 700, Component.literal("3 of 10 spent"));
			} finally {
				ManaHooks.setCostMultiplier(before);
				ManaTestUtil.done(p);
			}
		}, "night_hag");
		helper.succeed();
	}

	/**
	 * A grant with a price of 0 (or no class) fires for nothing: no spend, no payload, no accounting. Tried on a work
	 * power whose price the test takes off, and on the free Набат through the table.
	 */
	@GameTest
	public void freePowerSpendsNothing(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> TestUtil.withFreePowers(() -> {
			FakePlayer p = ManaTestUtil.survivor(helper);
			try (ManaTestUtil.Rig rig = new ManaTestUtil.Rig()) {
				p.setItemSlot(EquipmentSlot.HEAD, TestUtil.master(helper, "night_hag", p.nameAndId(), 1));
				ManaService.set(p, 100);
				rig.clear();
				helper.assertValueEqual(steps(press(helper, p, PowerKey.X)), List.of("patrol FIRED"), Component.literal("fires with 1 of 10"));
				helper.assertValueEqual(ManaService.centi(p), 100, Component.literal("nothing spent"));
				helper.assertValueEqual(rig.payloads(), List.of(), Component.literal("nothing told"));
				helper.assertValueEqual(ManaStats.spentCenti(p.getUUID(), PATROL), 0L, Component.literal("no accounting"));
			} finally {
				ManaTestUtil.done(p);
			}
		}), "night_hag");
		helper.succeed();
	}

	/**
	 * The remainder rule with an event: the work power may not take the Ether under the price of the cheapest READY event
	 * of the loadout (Западня 14). With the event on cooldown it keeps what the reaction needs (Радуница 4); with the flag
	 * off it keeps nothing. The Ров answers with its stub here (0.2.10 gave it a real effect, which wants ground to dig):
	 * the test is about the Ether step of the dispatcher.
	 */
	@GameTest
	public void remainderRuleEventReactionAndFlag(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			FakePlayer p = ManaTestUtil.survivor(helper);
			PowerEffect real = PowerEffects.register(TRENCH, PowerEffects.STUB);
			try {
				reserveNineteen(helper, p);
				p.setItemSlot(EquipmentSlot.MAINHAND, TestUtil.master(helper, "earth_rumble", p.nameAndId(), 3));

				ManaService.Remainder both = ManaService.remainder(p);
				helper.assertValueEqual(both, new ManaService.Remainder(1400, PITFALL), Component.literal("the event, the larger of the two"));

				ManaService.set(p, 1600);
				DispatchReport held = press(helper, p, PowerKey.X);
				helper.assertValueEqual(steps(held), List.of("trench REMAINDER"), Component.literal("the Ров keeps the Западня's 14"));
				helper.assertValueEqual(held.line(), "[Наследие] Ров: оставь эфир на Западня (нужно 14).", Component.literal("its line"));

				// The Западня cooling down: only the reaction's 4 are kept
				CooldownService.start(PowerContext.of(p, p.getMainHandItem(), grant(p.getMainHandItem(), "pitfall")));
				helper.assertValueEqual(ManaService.remainder(p), new ManaService.Remainder(400, RADUNITSA), Component.literal("the reaction alone"));
				ManaService.set(p, 600);
				DispatchReport reaction = press(helper, p, PowerKey.X);
				helper.assertValueEqual(steps(reaction), List.of("trench REMAINDER"), Component.literal("6 - 3 = 3 < 4"));
				helper.assertValueEqual(reaction.line(), "[Наследие] Ров: оставь эфир на Радуница (нужно 4).", Component.literal("its line"));
				ManaService.set(p, 700);
				helper.assertValueEqual(steps(press(helper, p, PowerKey.X)), List.of("trench FIRED"), Component.literal("7 - 3 = 4"));
				helper.assertValueEqual(ManaService.centi(p), 400, Component.literal("left with the reaction's 4"));

				// The flag off: nothing is kept
				CooldownService.resetAll(p);
				TestUtil.withTable(table -> new PowerTable(table.defs(), table.masters(), new PowerRules(2, 0.75, 0.60, 200, 0.30, 0.10, true, false),
					table.revision()), () -> {
					helper.assertTrue(ManaService.remainder(p) == null, "no remainder");
					ManaService.set(p, 300);
					helper.assertValueEqual(steps(press(helper, p, PowerKey.X)), List.of("trench FIRED"), Component.literal("the Ров takes the last 3"));
					helper.assertValueEqual(ManaService.centi(p), 0, Component.literal("down to 0"));
				});
			} finally {
				if (real != null) PowerEffects.register(TRENCH, real);
				ManaTestUtil.done(p);
			}
		}, "dry_wind", "earth_rumble");
		helper.succeed();
	}

	/**
	 * Вьюн (the road class) is exempt: with a Калитка ready in the loadout and 15 of 19, a work power would be refused (see
	 * refusalPriority), but Вьюн pays its 6 and goes under the Калитка's 12.
	 */
	@GameTest
	public void roadClassIsExempt(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			FakePlayer p = ManaTestUtil.survivor(helper);
			try {
				p.getInventory().setItem(20, ManaTestUtil.tiered(helper, "dry_wind", p.nameAndId(), 1, 3));
				p.setItemSlot(EquipmentSlot.MAINHAND, TestUtil.master(helper, "great_serpent", p.nameAndId(), 2));
				p.setItemSlot(EquipmentSlot.HEAD, TestUtil.master(helper, "night_hag", p.nameAndId(), 2));
				ManaService.set(p, 1500);
				helper.assertValueEqual(ManaService.remainder(p), new ManaService.Remainder(1200, WICKET), Component.literal("the Калитка is kept"));
				helper.assertValueEqual(steps(press(helper, p, PowerKey.X)), List.of("bindweed FIRED"), Component.literal("Вьюн goes under the line"));
				helper.assertValueEqual(ManaService.centi(p), 900, Component.literal("15 - 6, below the Калитка's 12"));
			} finally {
				ManaTestUtil.done(p);
			}
		}, "dry_wind", "great_serpent", "night_hag");
		helper.succeed();
	}

	/**
	 * The press costs in creative as well (the drops are the ones creative is spared): the Ether is a plain number of the
	 * server, and a refused press in creative reads like any other.
	 */
	@GameTest
	public void creativePaysForPresses(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			FakePlayer p = TestUtil.fakePlayer(helper, GameType.CREATIVE);
			try {
				p.setItemSlot(EquipmentSlot.HEAD, TestUtil.master(helper, "night_hag", p.nameAndId(), 1));
				helper.assertValueEqual(steps(press(helper, p, PowerKey.X)), List.of("patrol FIRED"), Component.literal("fired"));
				helper.assertValueEqual(ManaService.centi(p), 800, Component.literal("2 of 10 spent in creative"));
			} finally {
				ManaTestUtil.done(p);
			}
		}, "night_hag");
		helper.succeed();
	}

	/**
	 * A guest pays too, and the memory that raised the reserve counts in the price cut: the reserve of 10 holds the whole
	 * Заслон (cut), the guest's item does not lift it.
	 */
	@GameTest
	public void guestPaysAndIsNotLifted(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			FakePlayer p = ManaTestUtil.survivor(helper);
			try {
				NameAndId owner = TestUtil.player();
				ItemStack mine = TestUtil.master(helper, "iron_heart", owner, 2);
				MasterService.allow(helper.getLevel().getServer(), TestUtil.id("iron_heart"), p.nameAndId());
				p.setItemSlot(EquipmentSlot.CHEST, mine);
				helper.assertValueEqual(steps(press(helper, p, PowerKey.Z)), List.of("bulwark FIRED"), Component.literal("the guest fires it"));
				helper.assertValueEqual(ManaService.centi(p), 0, Component.literal("the Заслон cut to 10 takes it all"));
				helper.assertValueEqual(Optional.of(ManaRules.reserve(p)), Optional.of(10), Component.literal("a guest's piece does not lift the reserve"));
			} finally {
				ManaTestUtil.done(p);
			}
		}, "iron_heart");
		helper.succeed();
	}
}
