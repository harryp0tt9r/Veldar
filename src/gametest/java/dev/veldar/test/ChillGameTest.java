package dev.veldar.test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;

import net.minecraft.core.GlobalPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;

import net.fabricmc.fabric.api.entity.FakePlayer;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.gametest.v1.GameTest;

import dev.veldar.artifact.Grant;
import dev.veldar.cooldown.CooldownService;
import dev.veldar.data.HearthData;
import dev.veldar.data.ManaState;
import dev.veldar.mana.ChillService;
import dev.veldar.mana.DripService;
import dev.veldar.mana.ManaRules;
import dev.veldar.mana.ManaService;
import dev.veldar.mana.ManaSync;
import dev.veldar.master.MasterService;
import dev.veldar.net.ManaPayload;
import dev.veldar.power.DispatchReport;
import dev.veldar.power.KeyPressHandler;
import dev.veldar.power.PowerKey;

/** Cold zones, their temporary penalties and the second wind (0.3.5). */
public class ChillGameTest {
	private static final Identifier BINDWEED = TestUtil.id("bindweed");
	private static final Identifier HEAVY_HIT = TestUtil.id("heavy_hit");

	@GameTest
	public void zoneBoundaries(GameTestHelper helper) {
		helper.assertValueEqual(ManaRules.coldZone(300, 1000), ManaRules.ZONE_WARM, Component.literal("exactly 30% is warm"));
		helper.assertValueEqual(ManaRules.coldZone(299, 1000), ManaRules.ZONE_CHILL, Component.literal("below 30%"));
		helper.assertValueEqual(ManaRules.coldZone(301, 1000), ManaRules.ZONE_WARM, Component.literal("above 30%"));
		helper.assertValueEqual(ManaRules.coldZone(200, 2000), ManaRules.ZONE_CHILL, Component.literal("exactly 10% is chill"));
		helper.assertValueEqual(ManaRules.coldZone(199, 2000), ManaRules.ZONE_FROST, Component.literal("below 10% but at least one unit"));
		helper.assertValueEqual(ManaRules.coldZone(201, 2000), ManaRules.ZONE_CHILL, Component.literal("above 10%"));
		helper.assertValueEqual(ManaRules.coldZone(100, 1000), ManaRules.ZONE_CHILL, Component.literal("exactly 10% and one unit is chill"));
		helper.assertValueEqual(ManaRules.coldZone(99, 1000), ManaRules.ZONE_VOID, Component.literal("void takes priority below 10% and one unit"));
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
				assertAmount(helper, p.getAttribute(Attributes.MOVEMENT_SPEED), ChillService.MOVEMENT, -0.18 * k, "void movement");
				assertAmount(helper, p.getAttribute(Attributes.ATTACK_SPEED), ChillService.ATTACK, -0.15 * k, "void attack");
				assertAmount(helper, p.getAttribute(Attributes.BLOCK_BREAK_SPEED), ChillService.BREAKING, -0.15 * k, "void breaking");

				ManaService.warm(p);
				assertAmount(helper, p.getAttribute(Attributes.MOVEMENT_SPEED), ChillService.MOVEMENT, 0.0, "warm movement");
				assertAmount(helper, p.getAttribute(Attributes.ATTACK_SPEED), ChillService.ATTACK, 0.0, "warm attack");
				assertAmount(helper, p.getAttribute(Attributes.BLOCK_BREAK_SPEED), ChillService.BREAKING, 0.0, "warm breaking");
				helper.assertTrue(rig.payloads().getLast().bedWarm(), "the client is told about warmth");
				helper.assertValueEqual(rig.payloads().getLast().zone(), (byte) ManaRules.ZONE_VOID, Component.literal("warmth keeps the visual zone"));
				helper.assertFalse(ManaService.paidPowerSilent(p), "warmth lifts the paid-power ban");
				rig.advance(ManaService.WARM_TICKS);
				ManaService.pass(p);
				helper.assertTrue(p.getAttribute(Attributes.MOVEMENT_SPEED).getModifier(ChillService.MOVEMENT) != null, "penalties return after 60 seconds");
				helper.assertFalse(rig.payloads().getLast().bedWarm(), "and the warmth flag goes");
				helper.assertTrue(ManaService.paidPowerSilent(p), "the paid-power ban returns");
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
				ChillTestUtil.credits(p, 1);
				helper.assertValueEqual(ManaRules.fullReserve(p), 11, Component.literal("small test reserve"));
				p.getInventory().setItem(1, ManaTestUtil.tiered(helper, "great_serpent", p.nameAndId(), 1, 3));
				helper.assertValueEqual(ManaRules.fullReserve(p), 20, Component.literal("reserve 20"));
				helper.assertTrue(Math.abs(ManaRules.coldStrength(p) - 5.0 / 35.0) < 1.0E-12, "reserve 20");
				ChillTestUtil.credits(p);
				helper.assertTrue(Math.abs(ManaRules.coldStrength(p) - 4.0 / 35.0) < 1.0E-12, "reserve 19");
			} finally {
				ManaTestUtil.done(p);
			}
		}, "great_serpent");
		helper.succeed();
	}

	@GameTest
	public void allZonesTransitionWithoutStackingForAThousandTicks(GameTestHelper helper) {
		FakePlayer p = ManaTestUtil.survivor(helper);
		try (ManaTestUtil.Rig rig = new ManaTestUtil.Rig()) {
			ChillTestUtil.credits(p, 40);
			double movementBase = p.getAttribute(Attributes.MOVEMENT_SPEED).getBaseValue();
			double attackBase = p.getAttribute(Attributes.ATTACK_SPEED).getBaseValue();
			double breakingBase = p.getAttribute(Attributes.BLOCK_BREAK_SPEED).getBaseValue();

			ManaService.set(p, 1500);
			assertAmounts(helper, p, 0.0, 0.0, 0.0, "warm");
			ManaService.set(p, 1499);
			assertAmounts(helper, p, -0.05, 0.0, 0.0, "chill");
			ManaService.set(p, 1000);
			ChillTestUtil.exhaustion(p, 0.0F);
			ManaService.pass(p);
			assertExhaustion(helper, p, 0.02, "chill exhaustion");
			ManaService.set(p, 499);
			assertAmounts(helper, p, -0.10, -0.10, -0.10, "frost");
			ManaService.set(p, 100);
			ChillTestUtil.exhaustion(p, 0.0F);
			ManaService.pass(p);
			assertExhaustion(helper, p, 0.05, "frost exhaustion");
			ManaService.set(p, 99);
			assertAmounts(helper, p, -0.18, -0.15, -0.15, "void");
			ManaService.set(p, 0);
			ChillTestUtil.exhaustion(p, 0.0F);
			ManaService.pass(p);
			assertExhaustion(helper, p, 0.09, "void exhaustion");
			ManaService.set(p, 100);
			assertAmounts(helper, p, -0.10, -0.10, -0.10, "one unit leaves void");
			ManaService.set(p, 1500);
			assertAmounts(helper, p, 0.0, 0.0, 0.0, "back to warm");

			for (int tick = 0; tick < 1000; tick += ManaService.PASS_PERIOD) {
				ManaService.set(p, 0);
				rig.second(p);
				assertAmounts(helper, p, -0.18, -0.15, -0.15, "repeat " + tick);
			}
			helper.assertValueEqual(p.getAttribute(Attributes.MOVEMENT_SPEED).getBaseValue(), movementBase, Component.literal("movement base unchanged"));
			helper.assertValueEqual(p.getAttribute(Attributes.ATTACK_SPEED).getBaseValue(), attackBase, Component.literal("attack base unchanged"));
			helper.assertValueEqual(p.getAttribute(Attributes.BLOCK_BREAK_SPEED).getBaseValue(), breakingBase, Component.literal("breaking base unchanged"));
		} finally {
			ManaTestUtil.done(p);
		}
		helper.succeed();
	}

	@GameTest
	public void creativeSpectatorLeatherAndVanillaFreezingStayIndependent(GameTestHelper helper) {
		FakePlayer p = ManaTestUtil.survivor(helper);
		try {
			ChillTestUtil.credits(p, 40);
			p.setItemSlot(EquipmentSlot.HEAD, new net.minecraft.world.item.ItemStack(Items.LEATHER_HELMET));
			p.setItemSlot(EquipmentSlot.CHEST, new net.minecraft.world.item.ItemStack(Items.LEATHER_CHESTPLATE));
			p.setItemSlot(EquipmentSlot.LEGS, new net.minecraft.world.item.ItemStack(Items.LEATHER_LEGGINGS));
			p.setItemSlot(EquipmentSlot.FEET, new net.minecraft.world.item.ItemStack(Items.LEATHER_BOOTS));
			p.setTicksFrozen(7);
			float health = p.getHealth();
			ManaService.set(p, 0);
			ManaService.pass(p);
			assertAmounts(helper, p, -0.18, -0.15, -0.15, "leather does not reduce Veldar cold");
			helper.assertValueEqual(p.getTicksFrozen(), 7, Component.literal("cold does not touch vanilla ticksFrozen"));
			helper.assertValueEqual(p.getHealth(), health, Component.literal("cold does no damage"));
			p.setGameMode(GameType.CREATIVE);
			ManaService.pass(p);
			assertAmounts(helper, p, 0.0, 0.0, 0.0, "creative");
			helper.assertFalse(ManaService.paidPowerSilent(p), "creative has no paid-power ban");
			p.setGameMode(GameType.SPECTATOR);
			ManaService.pass(p);
			assertAmounts(helper, p, 0.0, 0.0, 0.0, "spectator");
			helper.assertFalse(ManaService.paidPowerSilent(p), "spectator has no paid-power ban");
			helper.assertValueEqual(p.getTicksFrozen(), 7, Component.literal("game modes do not touch vanilla freezing"));
		} finally {
			ManaTestUtil.done(p);
		}
		helper.succeed();
	}

	@GameTest
	public void powderSnowFreezingIsNotReplaced(GameTestHelper helper) {
		FakePlayer p = ManaTestUtil.survivor(helper);
		try {
			ChillTestUtil.credits(p, 40);
			p.setTicksFrozen(0);
			ChillTestUtil.powderSnowTick(p);
			int vanillaFrozen = p.getTicksFrozen();
			helper.assertTrue(vanillaFrozen > 0, "vanilla powder snow still freezes");
			ManaService.set(p, 0);
			ManaService.pass(p);
			helper.assertValueEqual(p.getTicksFrozen(), vanillaFrozen, Component.literal("Veldar cold leaves powder-snow freezing alone"));
		} finally {
			p.setIsInPowderSnow(false);
			ManaTestUtil.done(p);
		}
		helper.succeed();
	}

	@GameTest
	public void paidPowersAreSilentInVoidButNotAtLowReserveOrWarmth(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			FakePlayer p = ManaTestUtil.survivor(helper);
			try {
				ChillTestUtil.credits(p, 40);
				p.setItemSlot(EquipmentSlot.MAINHAND, TestUtil.master(helper, "great_serpent", p.nameAndId(), 2));
				ManaService.set(p, 0);
				DispatchReport report = KeyPressHandler.handle(p, PowerKey.X);
				helper.assertTrue(report != null, "the press is dispatched");
				helper.assertValueEqual(report.steps().getFirst().outcome(), DispatchReport.Outcome.REFUSED, Component.literal("void refuses the self-funded road"));
				helper.assertValueEqual(ManaService.centi(p), 0, Component.literal("nothing is spent"));
				helper.assertValueEqual(CooldownService.remainingTicks(p, BINDWEED), 0, Component.literal("no cooldown starts"));
				helper.assertFalse(ManaService.spend(p, 1, BINDWEED), "direct power payment is refused too");
				helper.assertFalse(ManaService.drain(p, BINDWEED, 1), "a paid road cannot run in void");
				helper.assertValueEqual(ManaService.drip(p, HEAVY_HIT, "hit_taken"), DripService.Result.WEAK, Component.literal("a paid drop is weak"));
				helper.assertValueEqual(ManaService.centi(p), 0, Component.literal("no hidden drop debit"));

				ManaService.warm(p);
				ManaService.set(p, 50);
				helper.assertTrue(ManaService.spend(p, 25, BINDWEED), "warmth permits a payment in the visual void");
				helper.assertValueEqual(ManaService.centi(p), 25, Component.literal("only the explicit price is taken"));
			} finally {
				ManaTestUtil.done(p);
			}

			FakePlayer novice = ManaTestUtil.survivor(helper);
			try {
				ManaService.set(novice, 50);
				helper.assertFalse(ManaService.paidPowerSilent(novice), "reserve 10 never bans paid powers");
				helper.assertTrue(ManaService.spend(novice, 25, BINDWEED), "reserve 10 can pay in void");
				helper.assertTrue(ManaService.drain(novice, BINDWEED, 25), "reserve 10 can pay a road in void");
				helper.assertValueEqual(ManaService.centi(novice), 0, Component.literal("novice payments are exact"));
				assertAmounts(helper, novice, 0.0, 0.0, 0.0, "novice has no modifiers");
			} finally {
				ManaTestUtil.done(novice);
			}
		}, "great_serpent");
		helper.succeed();
	}

	@GameTest
	public void secondWindThresholdExactFillAndEquipmentRemoval(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			FakePlayer p = ManaTestUtil.survivor(helper);
			try {
				ChillTestUtil.credits(p, 49);
				helper.assertValueEqual(ManaRules.fullReserve(p), 59, Component.literal("reserve 59"));
				helper.assertFalse(ManaRules.secondWindOpen(p), "closed at 59");
				ChillTestUtil.credits(p, 49, 1);
				helper.assertValueEqual(ManaRules.fullReserve(p), 60, Component.literal("reserve 60"));
				helper.assertTrue(ManaRules.secondWindOpen(p), "open at 60");
				ManaService.set(p, 5399);
				helper.assertTrue(ManaRules.secondWindActive(p), "one hundredth below 90%");
				helper.assertValueEqual(ManaRules.rateTenths(p), 276, Component.literal("230 x 1.2"));
				ManaService.set(p, 5400);
				helper.assertFalse(ManaRules.secondWindActive(p), "exactly 90% stops the bonus");
				helper.assertValueEqual(ManaRules.rateTenths(p), 230, Component.literal("base rate returns"));
				helper.assertTrue(ManaSync.payload(p, false).secondWind(), "the open flag remains at 90%");
				ChillTestUtil.credits(p, 49);
				helper.assertFalse(ManaSync.payload(p, false).secondWind(), "the flag closes below 60");

				ChillTestUtil.credits(p, 47);
				p.setItemSlot(EquipmentSlot.CHEST, ManaTestUtil.tiered(helper, "great_serpent", p.nameAndId(), 1, 1));
				helper.assertValueEqual(ManaRules.fullReserve(p), 60, Component.literal("equipment opens at exactly 60"));
				helper.assertTrue(ManaRules.secondWindOpen(p), "open with the item");
				p.setItemSlot(EquipmentSlot.CHEST, net.minecraft.world.item.ItemStack.EMPTY);
				ManaService.refresh(p);
				helper.assertFalse(ManaRules.secondWindOpen(p), "taking the item off closes it");
			} finally {
				ManaTestUtil.done(p);
			}
		}, "great_serpent");
		helper.succeed();
	}

	@GameTest
	public void secondWindUsesTheGreaterPlaceFactor(GameTestHelper helper) {
		FakePlayer p = ManaTestUtil.survivor(helper);
		try {
			ChillTestUtil.credits(p, 50);
			ManaService.set(p, 1000);
			helper.assertValueEqual(ManaRules.rateTenths(p), 276, Component.literal("second wind outside the Hearth"));
			TestUtil.withHearth(helper, () -> {
				HearthData.get(p.level().getServer()).set(GlobalPos.of(p.level().dimension(), p.blockPosition()), Grant.of(p.nameAndId()));
				helper.assertValueEqual(ManaRules.rateTenths(p), 690, Component.literal("max(Hearth, second wind), not their product"));
			});
		} finally {
			ManaTestUtil.done(p);
		}
		helper.succeed();
	}

	@GameTest
	public void secondWindOpeningIsToldOnce(GameTestHelper helper) {
		TestUtil.Connected connected = TestUtil.connect(helper);
		connected.player().setGameMode(GameType.SURVIVAL);
		try {
			ChillTestUtil.credits(connected.player(), 49);
			connected.sent();
			ChillTestUtil.credits(connected.player(), 49, 1);
			helper.assertValueEqual(secondWindMessages(connected.sent()), 1, Component.literal("one opening message"));
			ManaService.reserveChanged(connected.player());
			ManaService.pass(connected.player());
			helper.assertValueEqual(secondWindMessages(connected.sent()), 0, Component.literal("no duplicate while open"));
			ChillTestUtil.credits(connected.player(), 49);
			ChillTestUtil.credits(connected.player(), 49, 1);
			helper.assertValueEqual(secondWindMessages(connected.sent()), 1, Component.literal("one message after a real close and reopen"));
		} finally {
			connected.leave();
		}
		helper.succeed();
	}

	@GameTest
	public void spendAndTwoClientsGetImmediateOwnZones(GameTestHelper helper) {
		TestUtil.Connected first = TestUtil.connect(helper);
		TestUtil.Connected second = TestUtil.connect(helper);
		Map<UUID, List<ManaPayload>> received = new HashMap<>();
		try (ManaTestUtil.Rig ignored = new ManaTestUtil.Rig()) {
			ManaSync.setSender((player, payload) -> received.computeIfAbsent(player.getUUID(), id -> new ArrayList<>()).add(payload));
			ChillTestUtil.credits(first.player(), 40);
			ChillTestUtil.credits(second.player(), 40);
			ManaService.fill(first.player());
			ManaService.fill(second.player());
			received.clear();
			helper.assertTrue(ManaService.spend(first.player(), 3950, null), "first spend");
			helper.assertTrue(ManaService.spend(second.player(), 4950, null), "second spend");
			ManaPayload a = received.get(first.player().getUUID()).getLast();
			ManaPayload b = received.get(second.player().getUUID()).getLast();
			helper.assertValueEqual(a.centi(), 1050, Component.literal("first client's own ether"));
			helper.assertValueEqual(a.zone(), (byte) ManaRules.ZONE_CHILL, Component.literal("first spend's zone is immediate"));
			helper.assertValueEqual(b.centi(), 50, Component.literal("second client's own ether"));
			helper.assertValueEqual(b.zone(), (byte) ManaRules.ZONE_VOID, Component.literal("second spend's zone is immediate"));
			helper.assertValueEqual(received.get(first.player().getUUID()).size(), 1, Component.literal("no second client's payload"));
			helper.assertValueEqual(received.get(second.player().getUUID()).size(), 1, Component.literal("no first client's payload"));
			ManaService.set(first.player(), 50);
			ManaService.set(second.player(), 50);
			helper.assertValueEqual(received.get(first.player().getUUID()).getLast(), received.get(second.player().getUUID()).getLast(),
				Component.literal("equal server transitions produce equal client states"));
		} finally {
			first.leave();
			second.leave();
		}
		helper.succeed();
	}

	@GameTest
	public void relogKeepsOnlyEtherAndImmediatelyRebuildsCold(GameTestHelper helper) {
		TestUtil.Connected old = TestUtil.connect(helper);
		TestUtil.Connected fresh = null;
		try (ManaTestUtil.Rig rig = new ManaTestUtil.Rig()) {
			old.player().setGameMode(GameType.SURVIVAL);
			ChillTestUtil.credits(old.player(), 40);
			ManaService.set(old.player(), 0);
			ManaService.warm(old.player());
			fresh = ManaTestUtil.relog(helper, old);
			helper.assertValueEqual(ManaService.centi(fresh.player()), 0, Component.literal("ether survives relog without offline regeneration"));
			helper.assertValueEqual(ManaRules.fullReserve(fresh.player()), 50, Component.literal("persistent reserve after relog"));
			helper.assertTrue(fresh.player().isAlive() && !fresh.player().isCreative() && !fresh.player().isSpectator(), "survival after relog");
			ManaPayload joined = rig.payloads().getLast();
			helper.assertFalse(joined.bedWarm(), "warm is transient");
			assertAmounts(helper, fresh.player(), -0.18, -0.15, -0.15, "join applies void immediately");
			helper.assertValueEqual(joined.zone(), (byte) ManaRules.ZONE_VOID, Component.literal("join sends the zone"));
		} finally {
			if (fresh != null) fresh.leave();
		}
		helper.succeed();
	}

	@GameTest
	public void successfulStageRiteWarmsWithoutChangingTheZone(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		TestUtil.withMasters(helper, () -> {
			TestUtil.Connected connected = TestUtil.connect(helper);
			connected.player().setGameMode(GameType.SURVIVAL);
			try (ManaTestUtil.Rig rig = new ManaTestUtil.Rig()) {
				ChillTestUtil.credits(connected.player(), 40);
				MasterService.Issued issued = MasterService.reissue(server, TestUtil.def("great_serpent"), connected.player().nameAndId());
				ManaService.set(connected.player(), 0);
				MasterService.PromoteResult result = MasterService.promoteRite(server, TestUtil.id("great_serpent"), issued.entry().instance(),
					connected.player().getUUID(), issued.entry().revision());
				helper.assertTrue(result.changed(), "the stage rite succeeds");
				helper.assertFalse(ManaService.paidPowerSilent(connected.player()), "the rite lifts the paid-power ban");
				assertAmounts(helper, connected.player(), 0.0, 0.0, 0.0, "rite warmth removes modifiers");
				helper.assertTrue(rig.payloads().getLast().bedWarm(), "rite warmth is sent");
				helper.assertValueEqual(rig.payloads().getLast().zone(), (byte) ManaRules.ZONE_VOID, Component.literal("rite warmth keeps void visuals"));
			} finally {
				connected.leave();
			}
		}, "great_serpent");
		helper.succeed();
	}

	@GameTest
	public void deathLeaveAndServerStopClearModifiers(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		TestUtil.Connected connected = TestUtil.connect(helper);
		connected.player().setGameMode(GameType.SURVIVAL);
		ServerPlayer fresh = null;
		try (ManaTestUtil.Rig rig = new ManaTestUtil.Rig()) {
			ChillTestUtil.credits(connected.player(), 40);
			ManaService.set(connected.player(), 0);
			ServerLivingEntityEvents.AFTER_DEATH.invoker().afterDeath(connected.player(), connected.player().damageSources().generic());
			assertAmounts(helper, connected.player(), 0.0, 0.0, 0.0, "death clears the old entity");
			fresh = server.getPlayerList().respawn(connected.player(), false, Entity.RemovalReason.KILLED);
			helper.assertValueEqual(ManaService.centi(fresh), 2500, Component.literal("death keeps the existing half-reserve rule"));
			helper.assertTrue(rig.payloads().getLast().bedWarm(), "respawn starts bed warmth");
			assertAmounts(helper, fresh, 0.0, 0.0, 0.0, "respawn has no modifiers");
			ManaService.set(fresh, 0);
			ManaService.onServerStopping(server);
			assertAmounts(helper, fresh, 0.0, 0.0, 0.0, "server stop clears online modifiers");
			ManaService.set(fresh, 0);
			server.getPlayerList().remove(fresh);
			assertAmounts(helper, fresh, 0.0, 0.0, 0.0, "leave clears modifiers");
			fresh = null;
		} finally {
			if (fresh != null) server.getPlayerList().remove(fresh);
		}
		helper.succeed();
	}

	@GameTest
	public void payloadAndOldWorldStateStayCompatible(GameTestHelper helper) {
		for (int zone = 0; zone <= 3; zone++) {
			ManaPayload value = new ManaPayload(50, 5000, 276, (byte) zone, (byte) 31);
			helper.assertValueEqual(TestUtil.streamRoundTrip(ManaPayload.STREAM_CODEC, value), value, Component.literal("payload zone " + zone));
		}
		ManaState old = ManaState.CODEC.parse(JsonOps.INSTANCE, JsonParser.parseString("{\"centi\":50}")).getOrThrow();
		helper.assertValueEqual(old.centi(), 50, Component.literal("0.3.4 ether needs no migration"));
		helper.assertValueEqual(ManaState.CODEC.encodeStart(JsonOps.INSTANCE, old).getOrThrow().toString(), "{\"centi\":50}",
			Component.literal("no transient cold fields are persisted"));
		helper.succeed();
	}

	private static int secondWindMessages(List<Object> sent) {
		return (int) TestUtil.Connected.only(sent, ClientboundSystemChatPacket.class).stream()
			.filter(packet -> packet.content().getString().contains("Второе дыхание")).count();
	}

	private static void assertAmounts(GameTestHelper helper, ServerPlayer player, double movement, double attack, double breaking, String what) {
		assertAmount(helper, player.getAttribute(Attributes.MOVEMENT_SPEED), ChillService.MOVEMENT, movement, what + " movement");
		assertAmount(helper, player.getAttribute(Attributes.ATTACK_SPEED), ChillService.ATTACK, attack, what + " attack");
		assertAmount(helper, player.getAttribute(Attributes.BLOCK_BREAK_SPEED), ChillService.BREAKING, breaking, what + " breaking");
	}

	private static void assertAmount(GameTestHelper helper, AttributeInstance attribute, Identifier id, double expected, String what) {
		AttributeModifier modifier = attribute.getModifier(id);
		if (expected == 0.0) {
			helper.assertTrue(modifier == null, what + ": unexpected " + (modifier == null ? "modifier" : modifier.amount()));
		} else {
			helper.assertTrue(modifier != null, what + ": missing modifier");
			helper.assertTrue(Math.abs(modifier.amount() - expected) < 1.0E-12, what + ": " + modifier.amount() + " != " + expected);
		}
	}

	private static void assertExhaustion(GameTestHelper helper, ServerPlayer player, double expected, String what) {
		helper.assertTrue(Math.abs(ChillTestUtil.exhaustion(player) - expected) < 1.0E-6,
			what + ": " + ChillTestUtil.exhaustion(player) + " != " + expected);
	}
}
