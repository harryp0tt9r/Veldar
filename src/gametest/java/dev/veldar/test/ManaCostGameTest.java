package dev.veldar.test;

import java.util.List;
import java.util.Map;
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
import dev.veldar.power.GrantSource;
import dev.veldar.power.KeyPressHandler;
import dev.veldar.power.ManaClass;
import dev.veldar.power.Notice;
import dev.veldar.power.PowerContext;
import dev.veldar.power.PowerEffect;
import dev.veldar.power.PowerEffects;
import dev.veldar.power.PowerGrant;
import dev.veldar.power.PowerKey;
import dev.veldar.power.Powers;
import dev.veldar.power.table.PowerRules;
import dev.veldar.power.table.PowerTable;
import dev.veldar.sign.SignIds;
import dev.veldar.sign.SignService;
import dev.veldar.text.Cues.Cue;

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
	private static final Identifier REMAINDER_EVENT = TestUtil.id("bulwark");
	private static final Identifier RADUNITSA = TestUtil.id("radunitsa");
	private static final PowerGrant TEST_REACTION = new PowerGrant(RADUNITSA, GrantSource.MASTER, PowerKey.NONE, 30,
		List.of(), 3, 0, Map.of(), 4, Optional.of(ManaClass.REACTION));

	private static DispatchReport press(GameTestHelper helper, FakePlayer player, PowerKey key) {
		DispatchReport report = KeyPressHandler.handle(player, key);
		if (report == null) helper.fail("press of " + key + " was not dispatched");
		return report;
	}

	// A press told by sound alone: exactly these cues were asked for, no action bar line, no chat
	private static void assertCues(GameTestHelper helper, DispatchReport report, String what, Cue... cues) {
		helper.assertValueEqual(report.cues(), List.of(cues), Component.literal(what + ": cues"));
		helper.assertValueEqual(report.line(), "", Component.literal(what + ": no line"));
		helper.assertTrue(report.chat().isEmpty(), what + ": no chat");
	}

	private static List<String> steps(DispatchReport report) {
		return report.steps().stream().map(s -> s.power().getPath() + " " + s.outcome()).toList();
	}

	// A tier-3 master in the inventory adds 9 to the reserve without joining the loadout.
	private static void addTierThreeMaster(GameTestHelper helper, FakePlayer p, int expectedReserve) {
		p.getInventory().setItem(20, ManaTestUtil.tiered(helper, "dry_wind", p.nameAndId(), 1, 3));
		helper.assertValueEqual(ManaRules.reserve(p), expectedReserve, Component.literal("reserve with a tier-3 master"));
	}

	/**
	 * The price is spent on success and the cooldown starts with it: Вьюн (stage 2, road class, 6) takes 6 of 10 and
	 * starts its lock; the client is told once, flagged spent; the accounting has the press.
	 */
	@GameTest
	public void successSpendsImmediately(GameTestHelper helper) {
		TestUtil.withStub(BINDWEED, () -> TestUtil.withMasters(helper, () -> {
			FakePlayer p = ManaTestUtil.survivor(helper);
			try (ManaTestUtil.Rig rig = new ManaTestUtil.Rig()) {
				p.setItemSlot(EquipmentSlot.MAINHAND, TestUtil.master(helper, "great_serpent", p.nameAndId(), 2));
				ManaService.fill(p);
				rig.clear();
				DispatchReport report = press(helper, p, PowerKey.X);
				helper.assertValueEqual(steps(report), List.of("bindweed FIRED"), Component.literal("steps"));
				helper.assertValueEqual(ManaService.centi(p), 200, Component.literal("8 of 10 spent"));
				helper.assertValueEqual(CooldownService.remainingTicks(p, BINDWEED), 0, Component.literal("no recast timer"));
				helper.assertValueEqual(rig.payloads(), List.of(new ManaPayload(200, 1000, 8, (byte) 1, ManaPayload.FLAG_SPENT)),
					Component.literal("one payload, flagged spent"));
				helper.assertValueEqual(ManaStats.spentCenti(p.getUUID(), BINDWEED), 800L, Component.literal("accounting"));
			} finally {
				ManaTestUtil.done(p);
			}
		}, "great_serpent"));
		helper.succeed();
	}

	/**
	 * A shortfall on Bindweed displays its refusal sign. Ether and the cooldown are unchanged, with no mana payload or accounting.
	 */
	@GameTest
	public void refusalSpendsNothing(GameTestHelper helper) {
		TestUtil.withStub(BINDWEED, () -> TestUtil.withMasters(helper, () -> {
			FakePlayer p = ManaTestUtil.survivor(helper);
			try (ManaTestUtil.Rig rig = new ManaTestUtil.Rig()) {
				p.setItemSlot(EquipmentSlot.MAINHAND, TestUtil.master(helper, "great_serpent", p.nameAndId(), 2));
				ManaService.set(p, 399);
				rig.clear();
				DispatchReport report = press(helper, p, PowerKey.X);
				helper.assertValueEqual(steps(report), List.of("bindweed NO_MANA"), Component.literal("steps"));
				assertCues(helper, report, "the refusal has no audio or text");
				helper.assertTrue(SignService.signs(p).stream().anyMatch(sign -> sign.id().equals(SignIds.BINDWEED_REFUSED)
					&& sign.number() == 8), "the refusal sign shows the cost in Ether");
				helper.assertValueEqual(ManaService.centi(p), 399, Component.literal("nothing taken"));
				helper.assertTrue(CooldownService.ready(p, BINDWEED), "no cooldown");
				helper.assertValueEqual(rig.payloads(), List.of(), Component.literal("nothing told"));
				helper.assertValueEqual(ManaStats.spentCenti(p.getUUID(), BINDWEED), 0L, Component.literal("no accounting"));
				helper.assertTrue(report.fired().isEmpty(), "nothing fired");

				// Exactly the price is enough
				ManaService.set(p, 800);
				helper.assertValueEqual(steps(press(helper, p, PowerKey.X)), List.of("bindweed FIRED"), Component.literal("8 of 8"));
				helper.assertValueEqual(ManaService.centi(p), 0, Component.literal("spent to zero"));
			} finally {
				ManaTestUtil.done(p);
			}
		}, "great_serpent"));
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
		helper.assertTrue(PowerEffects.hasCodeEffect(BINDWEED), "the real Bindweed effect is restored");
		helper.succeed();
	}

	// The order of refusals: the cooldown first, then the Ether, then the remainder rule
	@GameTest
	public void refusalPriority(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			FakePlayer p = ManaTestUtil.survivor(helper);
			try {
				addTierThreeMaster(helper, p, 19);
				p.setItemSlot(EquipmentSlot.HEAD, TestUtil.master(helper, "night_hag", p.nameAndId(), 2));

				// Обход (work, 2) against the Калитка (event, 12): 1 is too little for the price, and the rule would refuse too -> the Ether
				ManaService.set(p, 100);
				DispatchReport poor = press(helper, p, PowerKey.X);
				helper.assertValueEqual(steps(poor), List.of("patrol NO_MANA"), Component.literal("Ether before the remainder rule"));
				assertCues(helper, poor, "not enough Ether", Cue.NOT_ENOUGH);

				// 13: the price is there, the 12 kept for the Калитка are not
				ManaService.set(p, 1300);
				DispatchReport kept = press(helper, p, PowerKey.X);
				helper.assertValueEqual(steps(kept), List.of("patrol REMAINDER"), Component.literal("the remainder rule"));
				assertCues(helper, kept, "the remainder rule", Cue.NOT_ENOUGH);
				helper.assertValueEqual(ManaService.centi(p), 1300, Component.literal("nothing taken"));
				helper.assertTrue(CooldownService.ready(p, PATROL), "no cooldown");

				// 14: 12 are left after the price
				ManaService.set(p, 2200);
				helper.assertValueEqual(steps(press(helper, p, PowerKey.X)), List.of("patrol FIRED"), Component.literal("exactly the kept amount"));
				helper.assertValueEqual(ManaService.centi(p), 1800, Component.literal("22 - 4"));
				helper.assertValueEqual(CooldownService.remainingTicks(p, PATROL), 0, Component.literal("no recast timer"));

				// On cooldown: the cooldown is said, not the Ether, however little there is
				ManaService.set(p, 100);
				DispatchReport cooling = press(helper, p, PowerKey.X);
				helper.assertValueEqual(steps(cooling), List.of("patrol NO_MANA"), Component.literal("the next press also checks Ether"));
				assertCues(helper, cooling, "not enough Ether after the repeat", Cue.NOT_ENOUGH);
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
				addTierThreeMaster(helper, p, 19);
				p.setItemSlot(EquipmentSlot.HEAD, TestUtil.master(helper, "night_hag", p.nameAndId(), 2));
				p.setItemSlot(EquipmentSlot.CHEST, TestUtil.master(helper, "iron_heart", p.nameAndId(), 2));
				ManaService.set(p, 1800);
				DispatchReport report = press(helper, p, PowerKey.Z);
				helper.assertValueEqual(steps(report), List.of("wicket FIRED", "bulwark NO_MANA"), Component.literal("the Калитка first, the Заслон cannot pay"));
				helper.assertValueEqual(ManaService.centi(p), 0, Component.literal("the Калитка took its 18"));
			} finally {
				ManaTestUtil.done(p);
			}
		}, "dry_wind", "night_hag", "iron_heart");
		helper.succeed();
	}

	/**
	 * Z with two events and Ether for one: the second is refused without being counted, and the press sounds the real
	 * Калитка's ACK and then the NOT_ENOUGH of the second; alone the same refusal is the NOT_ENOUGH alone.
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
				assertCues(helper, merged, "the acknowledgement, then the lack", Cue.ACK, Cue.NOT_ENOUGH);
				helper.assertValueEqual(merged.fired(), List.of(WICKET), Component.literal("a refusal is not a firing"));
				helper.assertTrue(CooldownService.ready(p, BULWARK), "the refused power starts no cooldown");

				// Alone, with 3 of 10: the full form
				CooldownService.resetAll(p);
				ManaService.set(p, 300);
				p.setItemSlot(EquipmentSlot.HEAD, ItemStack.EMPTY);
				DispatchReport alone = press(helper, p, PowerKey.Z);
				assertCues(helper, alone, "a single refusal", Cue.NOT_ENOUGH);
			} finally {
				ManaTestUtil.done(p);
			}
		}, "night_hag", "iron_heart");
		helper.succeed();
	}

	/**
	 * However many pieces cannot pay in one Z press (four, three, two, one), the player hears the NOT_ENOUGH cue once, a
	 * remainder refusal sounds the same cue, and a cooling piece adds its REFUSE after it, in the order of the walk.
	 */
	@GameTest
	public void crowdedZPressSoundsOnce(GameTestHelper helper) {
		TestUtil.withStub(TestUtil.id("waymarks"), () -> TestUtil.withStub(TestUtil.id("leap"), () -> TestUtil.withMasters(helper, () -> {
			FakePlayer p = ManaTestUtil.survivor(helper);
			try {
				addTierThreeMaster(helper, p, 19);
				p.setItemSlot(EquipmentSlot.HEAD, TestUtil.master(helper, "night_hag", p.nameAndId(), 2));
				p.setItemSlot(EquipmentSlot.CHEST, TestUtil.master(helper, "iron_heart", p.nameAndId(), 2));
				p.setItemSlot(EquipmentSlot.LEGS, TestUtil.master(helper, "storm_petrel", p.nameAndId(), 2));
				p.setItemSlot(EquipmentSlot.FEET, TestUtil.master(helper, "starfall", p.nameAndId(), 2));
				ManaService.set(p, 0);

				DispatchReport four = press(helper, p, PowerKey.Z);
				helper.assertValueEqual(steps(four), List.of("wicket NO_MANA", "bulwark NO_MANA", "waymarks NO_MANA", "leap NO_MANA"), Component.literal("four refusals"));
				assertCues(helper, four, "four refusals, one cue", Cue.NOT_ENOUGH);
				p.setItemSlot(EquipmentSlot.LEGS, ItemStack.EMPTY);
				assertCues(helper, press(helper, p, PowerKey.Z), "three refusals, one cue", Cue.NOT_ENOUGH);
				p.setItemSlot(EquipmentSlot.FEET, ItemStack.EMPTY);
				assertCues(helper, press(helper, p, PowerKey.Z), "two refusals, one cue", Cue.NOT_ENOUGH);
				p.setItemSlot(EquipmentSlot.HEAD, ItemStack.EMPTY);
				assertCues(helper, press(helper, p, PowerKey.Z), "one refusal", Cue.NOT_ENOUGH);

				// A cooling piece among the lacks: the cues come in the order of the walk, the Заслон cooling down
				p.setItemSlot(EquipmentSlot.HEAD, TestUtil.master(helper, "night_hag", p.nameAndId(), 2));
				p.setItemSlot(EquipmentSlot.LEGS, TestUtil.master(helper, "storm_petrel", p.nameAndId(), 2));
				p.setItemSlot(EquipmentSlot.FEET, TestUtil.master(helper, "starfall", p.nameAndId(), 2));
				ItemStack chest = p.getItemBySlot(EquipmentSlot.CHEST);
				CooldownService.start(PowerContext.of(p, chest, CooldownGameTest.timed(grant(chest, "bulwark"))));
				ManaService.set(p, 500);
				DispatchReport mixed = press(helper, p, PowerKey.Z);
				helper.assertValueEqual(steps(mixed), List.of("wicket NO_MANA", "bulwark NO_MANA", "waymarks NO_MANA", "leap NO_MANA"), Component.literal("mixed"));
				assertCues(helper, mixed, "the stale timer does not affect the outcome", Cue.NOT_ENOUGH);
				CooldownService.resetAll(p);

				// A remainder refusal: the Скок may not take the Ether the Калитка needs; it sounds the same cue
				p.setItemSlot(EquipmentSlot.CHEST, ItemStack.EMPTY);
				p.setItemSlot(EquipmentSlot.LEGS, ItemStack.EMPTY);
				ManaService.set(p, 1000);
				DispatchReport two = press(helper, p, PowerKey.Z);
				helper.assertValueEqual(steps(two), List.of("wicket NO_MANA", "leap REMAINDER"), Component.literal("a lack and a remainder"));
				assertCues(helper, two, "a lack and a remainder, one cue", Cue.NOT_ENOUGH);
				p.setItemSlot(EquipmentSlot.CHEST, TestUtil.master(helper, "iron_heart", p.nameAndId(), 2));
				assertCues(helper, press(helper, p, PowerKey.Z), "two lacks and a remainder, one cue", Cue.NOT_ENOUGH);
			} finally {
				ManaTestUtil.done(p);
			}
		}, "dry_wind", "night_hag", "iron_heart", "storm_petrel", "starfall")));
		helper.succeed();
	}

	/**
	 * The price is cut to the reserve when above it (the Заслон costs 14 with an owned chestpiece and the reserve is 13: all of it), free at 0 or with
	 * no class, and a reaction or a drop is not a key press' business. At least 1 when the price is above 0.
	 */
	@GameTest
	public void priceRules(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			FakePlayer p = ManaTestUtil.survivor(helper);
			try {
				p.setItemSlot(EquipmentSlot.CHEST, TestUtil.master(helper, "iron_heart", p.nameAndId(), 3));
				ItemStack chest = p.getItemBySlot(EquipmentSlot.CHEST);
				helper.assertValueEqual(ManaService.cost(p, grant(chest, "bulwark")), 13, Component.literal("18 cut to the reserve of 13"));
				helper.assertValueEqual(ManaService.cost(p, grant(chest, "surety")), 13, Component.literal("24 cut to the reserve of 13"));
				helper.assertValueEqual(ManaService.cost(p, grant(chest, "tocsin")), 0, Component.literal("no class: free"));
				helper.assertValueEqual(ManaService.cost(p, grant(chest, "heavy_hit")), 0, Component.literal("a drop is paid by drip"));
				addTierThreeMaster(helper, p, 22);
				helper.assertValueEqual(ManaService.cost(p, grant(chest, "bulwark")), 18, Component.literal("18 within a reserve of 22"));
				helper.assertValueEqual(ManaService.cost(p, grant(chest, "surety")), 22, Component.literal("24 capped at 22"));

				ItemStack hoe = TestUtil.master(helper, "earth_rumble", p.nameAndId(), 3);
				helper.assertValueEqual(ManaService.cost(p, TEST_REACTION), 0, Component.literal("a reaction is paid when it triggers"));
				helper.assertValueEqual(ManaService.cost(p, grant(hoe, "radunitsa")), 8, Component.literal("the contour is a work power"));
				helper.assertValueEqual(ManaService.cost(p, grant(hoe, "trench")), 5, Component.literal("a work power"));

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
					helper.assertValueEqual(ManaService.cost(p, patrol), 6, Component.literal("4 x 1.5"));
					ManaHooks.setCostMultiplier((player, g) -> 100.0);
					helper.assertValueEqual(ManaService.cost(p, patrol), 22, Component.literal("200 cut to the reserve of 22"));
				} finally {
					ManaHooks.setCostMultiplier(before);
				}
				helper.assertValueEqual(ManaService.cost(p, patrol), 4, Component.literal("the hook is neutral again"));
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
				addTierThreeMaster(helper, p, 19);
				p.setAttached(dev.veldar.data.VeldarAttachments.MANA_GROWTH, new dev.veldar.data.ManaGrowth(true, true, true, false));
				PowerGrant flare = grant(TestUtil.master(helper, "lodestar", p.nameAndId(), 3), "flare");
				PowerGrant bulwark = grant(TestUtil.master(helper, "iron_heart", p.nameAndId(), 3), "bulwark");
				PowerGrant patrol = grant(TestUtil.master(helper, "night_hag", p.nameAndId(), 1), "patrol");
				helper.assertValueEqual(List.of(flare.mana(), bulwark.mana(), patrol.mana()), List.of(14, 18, 4), Component.literal("the shipped prices"));

				ManaHooks.setCostMultiplier((player, g) -> 0.85);
				helper.assertValueEqual(ManaService.cost(p, flare), 12, Component.literal("14 x 0.85 = 11.9"));
				helper.assertValueEqual(ManaService.cost(p, bulwark), 15, Component.literal("18 x 0.85 = 15.3"));
				helper.assertValueEqual(ManaService.cost(p, patrol), 3, Component.literal("4 x 0.85 = 3.4"));
				ManaHooks.setCostMultiplier((player, g) -> 1.25);
				helper.assertValueEqual(ManaService.cost(p, patrol), 5, Component.literal("4 x 1.25 = 5"));
				helper.assertValueEqual(ManaService.cost(p, bulwark), 23, Component.literal("18 x 1.25 = 22.5"));
				helper.assertValueEqual(ManaService.cost(p, flare), 18, Component.literal("14 x 1.25 = 17.5"));
				ManaHooks.setCostMultiplier((player, g) -> 1.5);
				helper.assertValueEqual(ManaService.cost(p, flare), 21, Component.literal("14 x 1.5 = 21"));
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
				helper.assertValueEqual(ManaService.centi(p), 700, Component.literal("6 of 13 spent"));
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
	 * of the loadout (Заслон 14). With the event on cooldown it keeps four units for the test reaction; with the flag
	 * off it keeps nothing. The Ров answers with its stub here (0.2.10 gave it a real effect, which wants ground to dig):
	 * the test is about the Ether step of the dispatcher.
	 */
	@GameTest
	public void remainderRuleEventReactionAndFlag(GameTestHelper helper) {
		TestUtil.withTable(table -> TestUtil.withMasterGrants(table, "earth_rumble",
			grants -> TestUtil.replace(grants, RADUNITSA.getPath(), TEST_REACTION)), () -> TestUtil.withMasters(helper, () -> {
			FakePlayer p = ManaTestUtil.survivor(helper);
			PowerEffect real = PowerEffects.register(TRENCH, PowerEffects.STUB);
			try {
				addTierThreeMaster(helper, p, 19);
				p.setItemSlot(EquipmentSlot.MAINHAND, TestUtil.master(helper, "earth_rumble", p.nameAndId(), 3));

				p.setItemSlot(EquipmentSlot.CHEST, TestUtil.master(helper, "iron_heart", p.nameAndId(), 2));

				ManaService.Remainder both = ManaService.remainder(p);
				helper.assertValueEqual(both, new ManaService.Remainder(1800, REMAINDER_EVENT), Component.literal("the event, the larger of the two"));

				ManaService.set(p, 1600);
				DispatchReport held = press(helper, p, PowerKey.X);
				helper.assertValueEqual(steps(held), List.of("obkop SKIPPED", "trench REMAINDER"), Component.literal("the Ров keeps the Заслон's 18"));
				assertCues(helper, held, "the event kept", Cue.NOT_ENOUGH);

				// The Заслон cooling down: only the reaction's 4 are kept
				p.setItemSlot(EquipmentSlot.CHEST, ItemStack.EMPTY);
				helper.assertValueEqual(ManaService.remainder(p), new ManaService.Remainder(400, RADUNITSA), Component.literal("the reaction alone"));
				ManaService.set(p, 800);
				DispatchReport reaction = press(helper, p, PowerKey.X);
				helper.assertValueEqual(steps(reaction), List.of("obkop SKIPPED", "trench REMAINDER"), Component.literal("8 - 5 = 3 < 4"));
				assertCues(helper, reaction, "the reaction kept", Cue.NOT_ENOUGH);
				ManaService.set(p, 900);
				helper.assertValueEqual(steps(press(helper, p, PowerKey.X)), List.of("obkop SKIPPED", "trench FIRED"), Component.literal("9 - 5 = 4"));
				helper.assertValueEqual(ManaService.centi(p), 400, Component.literal("left with the reaction's 4"));

				// The flag off: nothing is kept
				CooldownService.resetAll(p);
				TestUtil.withTable(table -> new PowerTable(table.defs(), table.masters(), new PowerRules(2, 0.75, 0.60, 200, 0.30, 0.10, true, false),
					table.revision()), () -> {
					helper.assertTrue(ManaService.remainder(p) == null, "no remainder");
					ManaService.set(p, 500);
					helper.assertValueEqual(steps(press(helper, p, PowerKey.X)), List.of("obkop SKIPPED", "trench FIRED"), Component.literal("the Ров takes the last 5"));
					helper.assertValueEqual(ManaService.centi(p), 0, Component.literal("down to 0"));
				});
			} finally {
				if (real != null) PowerEffects.register(TRENCH, real);
				ManaTestUtil.done(p);
			}
		}, "dry_wind", "earth_rumble", "iron_heart"));
		helper.succeed();
	}

	/**
	 * Вьюн (the road class) is exempt: with a Калитка ready in the loadout and 15 of 19, a work power would be refused (see
	 * refusalPriority), but Вьюн pays its 6 and goes under the Калитка's 12.
	 */
	@GameTest
	public void roadClassIsExempt(GameTestHelper helper) {
		TestUtil.withStub(BINDWEED, () -> TestUtil.withMasters(helper, () -> {
			FakePlayer p = ManaTestUtil.survivor(helper);
			try {
				p.getInventory().setItem(20, ManaTestUtil.tiered(helper, "dry_wind", p.nameAndId(), 1, 3));
				p.setItemSlot(EquipmentSlot.MAINHAND, TestUtil.master(helper, "great_serpent", p.nameAndId(), 2));
				p.setItemSlot(EquipmentSlot.HEAD, TestUtil.master(helper, "night_hag", p.nameAndId(), 2));
				ManaService.set(p, 1500);
				helper.assertValueEqual(ManaService.remainder(p), new ManaService.Remainder(1800, WICKET), Component.literal("the Калитка is kept"));
				helper.assertValueEqual(steps(press(helper, p, PowerKey.X)), List.of("bindweed FIRED"), Component.literal("Вьюн goes under the line"));
				helper.assertValueEqual(ManaService.centi(p), 700, Component.literal("15 - 8, below the Калитка's 18"));
			} finally {
				ManaTestUtil.done(p);
			}
		}, "dry_wind", "great_serpent", "night_hag"));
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
				helper.assertValueEqual(ManaService.centi(p), 900, Component.literal("4 of 13 spent in creative"));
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
		TestUtil.withStub(BULWARK, () -> TestUtil.withMasters(helper, () -> {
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
		}, "iron_heart"));
		helper.succeed();
	}
}
