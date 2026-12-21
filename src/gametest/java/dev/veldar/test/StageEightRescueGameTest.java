package dev.veldar.test;

import java.util.List;

import net.minecraft.commands.arguments.EntityAnchorArgument.Anchor;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.animal.wolf.Wolf;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.gametest.v1.GameTest;

import dev.veldar.combat.Bulwark;
import dev.veldar.combat.CombatClock;
import dev.veldar.cooldown.CooldownService;
import dev.veldar.grave.Candle;
import dev.veldar.grave.ObeliskDrain;
import dev.veldar.mana.ManaService;
import dev.veldar.master.MasterService;
import dev.veldar.power.KeyPressHandler;
import dev.veldar.power.PowerKey;
import dev.veldar.power.table.PowerRules;
import dev.veldar.rescue.LodgeDebt;
import dev.veldar.rescue.Surety;
import dev.veldar.sign.SignService;
import eu.pb4.graves.GravesApi;
import eu.pb4.graves.grave.Grave;
import eu.pb4.graves.grave.GraveState;
import eu.pb4.graves.other.PlayerAdditions;

public class StageEightRescueGameTest {
	@GameTest
	public void ownPetSavedOnceAndOwnerPaysHealth(GameTestHelper helper) {
		pet(helper, 16, 12, 6, false, true);
	}

	@GameTest
	public void lowOwnerHealthDoesNotPayOrSave(GameTestHelper helper) {
		pet(helper, 5, 12, 6, false, false);
	}

	@GameTest
	public void tunedSuretyDiscountsTheCappedHealthDebit(GameTestHelper helper) {
		pet(helper, 20, 48, 10, true, true);
	}

	private static void pet(GameTestHelper helper, int health, int damage, int debit, boolean tuned, boolean saved) {
		TestUtil.withMasters(helper, () -> {
			var level = helper.getLevel();
			TestUtil.Connected owner = ObeliskTestUtil.survivor(helper, 1.5, 1, 1.5);
			ServerPlayer player = owner.player();
			Wolf wolf = EntityTypes.WOLF.create(level, EntitySpawnReason.COMMAND);
			try {
				player.setItemSlot(EquipmentSlot.CHEST, TestUtil.master(helper, "iron_heart", player.nameAndId(), 3));
				if (tuned) {
					helper.assertTrue(dev.veldar.master.MasterService.promote(level.getServer(), TestUtil.id("iron_heart"),
						TestUtil.id("surety_health_cost"), dev.veldar.master.MasterService.PromoteSource.ADMIN, false).changed(),
						"the stage-three tuning is active on the genuine plate");
				}
				wolf.tame(player);
				Vec3 at = helper.absoluteVec(new Vec3(4.5, 1, 1.5));
				wolf.snapTo(at.x, at.y, at.z);
				level.addFreshEntity(wolf);
				player.lookAt(Anchor.EYES, wolf.getEyePosition());
				full(player);
				int before = ManaService.centi(player);
				ManaService.set(player, 0);
				helper.assertFalse(KeyPressHandler.handle(player, PowerKey.H).fired().contains(Surety.POWER),
					"H refuses without Ether");
				helper.assertTrue(CooldownService.ready(player, Surety.POWER), "refusal leaves the cooldown ready");
				ManaService.set(player, before);
				helper.assertTrue(KeyPressHandler.handle(player, PowerKey.H).fired().contains(Surety.POWER), "H vows to own pet");
				helper.assertValueEqual(ManaService.centi(player), before - 2400, "the pledge costs exactly 24 Ether");
				helper.assertTrue(SignService.has(player, Surety.POWER), "compact vow sign");
				ManaService.set(player, 0);
				player.setHealth(health);
				wolf.setHealth(1);
				wolf.hurtServer(level, level.damageSources().generic(), damage);
				helper.assertValueEqual(wolf.isAlive(), saved, Component.literal("lethal strike outcome"));
				if (saved) {
					helper.assertFalse(SignService.has(player, Surety.POWER), "the vow was consumed");
					helper.assertValueEqual(wolf.getHealth(), 4F, "the pet recovers four health");
					helper.assertValueEqual(player.getHealth(), (float) (health - debit), "owner pays the expected health debit");
					helper.assertValueEqual(player.getMaxHealth(), 12F, "the debt cuts four hearts");
					helper.assertValueEqual(LodgeDebt.remaining(player), 12000, "the debt lasts ten minutes");
					helper.assertTrue(ServerLivingEntityEvents.ALLOW_DEATH.invoker().allowDeath(wolf,
						level.damageSources().generic(), 12), "even an eligible second death cannot spend the pledge again");
					helper.assertTrue(CooldownService.ready(player, Surety.POWER), "a spent pledge leaves no recast lock");
					wolf.damageCooldownTime = 0;
					wolf.hurtServer(level, level.damageSources().genericKill(), 1000);
					helper.assertFalse(wolf.isAlive(), "unpreventable source still kills the saved pet");
				} else {
					helper.assertValueEqual(player.getHealth(), (float) health, Component.literal("the refusal did not take anyone's hearts"));
				}
				helper.assertValueEqual(ManaService.centi(player), 0, "rescue never charges Ether");
			} finally {
				wolf.discard();
				owner.leave();
			}
		}, "iron_heart");
		helper.succeed();
	}

	@GameTest
	public void suretyChecksBothRangesAndExcludedDeaths(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			var level = helper.getLevel();
			var protector = ObeliskTestUtil.survivor(helper, 1.5, 1, 1.5);
			var protectedPlayer = ObeliskTestUtil.survivor(helper, 11.5, 1, 1.5);
			try {
				ServerPlayer owner = protector.player();
				ServerPlayer ward = protectedPlayer.player();
				owner.setItemSlot(EquipmentSlot.CHEST, TestUtil.master(helper, "iron_heart", owner.nameAndId(), 3));
				full(owner);
				owner.lookAt(Anchor.EYES, ward.getEyePosition());
				helper.assertFalse(KeyPressHandler.handle(owner, PowerKey.H).fired().contains(Surety.POWER),
					"H cannot reach an ally ten blocks away");
				helper.assertTrue(CooldownService.ready(owner, Surety.POWER), "an out-of-range target starts no cooldown");

				Vec3 near = helper.absoluteVec(new Vec3(4.5, 1, 1.5));
				ward.snapTo(near.x, near.y, near.z);
				owner.lookAt(Anchor.EYES, ward.getEyePosition());
				helper.assertTrue(KeyPressHandler.handle(owner, PowerKey.H).fired().contains(Surety.POWER),
					"H vows to the nearby ally");
				var damage = level.damageSources();
				var death = ServerLivingEntityEvents.ALLOW_DEATH.invoker();
				for (var source : List.of(damage.starve(), damage.genericKill(), damage.fellOutOfWorld(), damage.playerAttack(owner))) {
					helper.assertTrue(death.allowDeath(ward, source, 20), "the excluded source passes: " + source);
				}
				CombatClock.start(owner);
				try {
					helper.assertTrue(death.allowDeath(ward, damage.generic(), 20), "the owner's combat clock blocks the rescue");
				} finally {
					CombatClock.clear(owner);
				}
				CombatClock.start(ward);
				try {
					helper.assertTrue(death.allowDeath(ward, damage.generic(), 20), "the ward's combat clock blocks the rescue");
				} finally {
					CombatClock.clear(ward);
				}
				ward.snapTo(owner.getX() + 65, owner.getY(), owner.getZ());
				helper.assertTrue(death.allowDeath(ward, damage.generic(), 20), "rescue cannot reach beyond 64 blocks");
				ward.snapTo(owner.getX() + 64, owner.getY(), owner.getZ());
				helper.assertTrue(Surety.protecting(ward), "the same pledge is still active at exactly 64 blocks");
				ward.setHealth(1);
				ward.hurtServer(level, damage.generic(), 100);
				helper.assertValueEqual(ward.getHealth(), 4F, "exactly 64 blocks is within reach");
				helper.assertValueEqual(owner.getHealth(), 8F, "the charge is capped at 12 health");
			} finally {
				protectedPlayer.leave();
				protector.leave();
			}
		}, "iron_heart");
		helper.succeed();
	}

	@GameTest
	public void removingArmorOrLeavingReleasesSurety(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			var protector = ObeliskTestUtil.survivor(helper, 1.5, 1, 1.5);
			var protectedPlayer = ObeliskTestUtil.survivor(helper, 4.5, 1, 1.5);
			ServerPlayer owner = protector.player();
			ServerPlayer ward = protectedPlayer.player();
			try {
				try {
					ItemStack armor = TestUtil.master(helper, "iron_heart", owner.nameAndId(), 3);
					owner.setItemSlot(EquipmentSlot.CHEST, armor);
					full(owner);
					owner.lookAt(Anchor.EYES, ward.getEyePosition());
					helper.assertTrue(KeyPressHandler.handle(owner, PowerKey.H).fired().contains(Surety.POWER), "the pledge is placed");
					owner.setItemSlot(EquipmentSlot.CHEST, ItemStack.EMPTY);
					helper.assertFalse(Surety.protecting(ward), "armor removal releases the rescue immediately");
					ServerEntityEvents.EQUIPMENT_CHANGE.invoker().onChange(owner, EquipmentSlot.CHEST, armor, ItemStack.EMPTY);
					owner.setItemSlot(EquipmentSlot.CHEST, armor);
					helper.assertFalse(Surety.protecting(ward), "putting the same chestplate back on cannot resume the pledge");
					helper.assertTrue(CooldownService.ready(owner, Surety.POWER), "a fresh pledge can be paid for");

					CooldownService.resetAll(owner);
					full(owner);
					helper.assertTrue(KeyPressHandler.handle(owner, PowerKey.H).fired().contains(Surety.POWER), "a fresh pledge is placed");
					helper.assertTrue(SignService.has(ward, Surety.POWER.withSuffix("_ward")), "the ward sees the new pledge");
				} finally {
					protector.leave();
				}
				helper.assertFalse(SignService.has(ward, Surety.POWER.withSuffix("_ward")), "leaving takes the ward's sign down");
				helper.assertFalse(Surety.protecting(ward), "leaving releases the rescue");
			} finally {
				protectedPlayer.leave();
			}
		}, "iron_heart");
		helper.succeed();
	}

	@GameTest
	public void bulwarkInterceptsBeforeSuretyAndSuretyBeforeTotem(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			var level = helper.getLevel();
			TestUtil.Connected protector = ObeliskTestUtil.survivor(helper, 1.5, 1, 1.5);
			TestUtil.Connected protectedPlayer = ObeliskTestUtil.survivor(helper, 4.5, 1, 1.5);
			ServerPlayer player = protector.player();
			ServerPlayer ally = protectedPlayer.player();
			Zombie zombie = EntityTypes.ZOMBIE.create(level, EntitySpawnReason.COMMAND);
			try {
				Vec3 at = helper.absoluteVec(new Vec3(6.5, 1, 2.5));
				zombie.snapTo(at.x, at.y, at.z);
				level.addFreshEntity(zombie);
				player.setItemSlot(EquipmentSlot.CHEST, TestUtil.master(helper, "iron_heart", player.nameAndId(), 3));
				ally.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.TOTEM_OF_UNDYING));
				player.lookAt(Anchor.EYES, ally.getEyePosition());
				full(player);
				helper.assertTrue(KeyPressHandler.handle(player, PowerKey.H).fired().contains(Surety.POWER), "ally is pledged");
				full(player);
				helper.assertTrue(KeyPressHandler.handle(player, PowerKey.Z).fired().contains(Bulwark.POWER), "the shield joins the same ally");
				ally.setHealth(1);
				ally.hurtServer(level, level.damageSources().mobAttack(zombie), 6);
				helper.assertTrue(ally.isAlive() && ally.getHealth() == 1 && SignService.has(player, Surety.POWER),
					"interception leaves the pledge unused");
				helper.assertTrue(ally.getOffhandItem().is(Items.TOTEM_OF_UNDYING), "interception leaves the totem intact");
				ally.damageCooldownTime = 0;
				ally.hurtServer(level, level.damageSources().generic(), 6);
				helper.assertTrue(ally.isAlive() && ally.getHealth() == 4 && !SignService.has(player, Surety.POWER),
					"the next lethal damage consumes the pledge and restores four health");
				helper.assertTrue(ally.getOffhandItem().is(Items.TOTEM_OF_UNDYING), "the successful pledge leaves the totem intact");
			} finally {
				zombie.discard();
				protectedPlayer.leave();
				protector.leave();
			}
		}, "iron_heart");
		helper.succeed();
	}

	@GameTest
	public void candleStopsOneDrainAndEnemyTargetingUntilMemorial(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			var level = helper.getLevel();
			TestUtil.Connected owner = ObeliskTestUtil.survivor(helper, 1.5, 1, 1.5);
			ServerPlayer player = owner.player();
			Zombie zombie = EntityTypes.ZOMBIE.create(level, EntitySpawnReason.COMMAND);
			try {
				player.setItemSlot(EquipmentSlot.HEAD, TestUtil.master(helper, "night_hag", player.nameAndId(), 3));
				BlockPos near = helper.absolutePos(new BlockPos(2, 1, 1));
				BlockPos far = helper.absolutePos(new BlockPos(6, 1, 1));
				Grave lit = ObeliskTestUtil.make(level, player, near, new ItemStack(Items.COAL));
				lit.enableEngine();
				lit.setState(GraveState.OPEN, 100);
				Grave neighboring = ObeliskTestUtil.make(level, player, far, new ItemStack(Items.COAL));
				neighboring.enableEngine();
				neighboring.setState(GraveState.OPEN, 30);
				double stronger = ObeliskDrain.shareOf(lit, PowerRules.DEFAULT);
				double weaker = ObeliskDrain.shareOf(neighboring, PowerRules.DEFAULT);
				helper.assertValueEqual(ObeliskDrain.share(player, PowerRules.DEFAULT), stronger, Component.literal("both obelisks initially drain"));
				Vec3 at = helper.absoluteVec(new Vec3(5.5, 1, 1.5));
				zombie.snapTo(at.x, at.y, at.z);
				level.addFreshEntity(zombie);
				zombie.setTarget(player);
				full(player);
				int mana = ManaService.centi(player);
				helper.assertTrue(KeyPressHandler.handle(player, PowerKey.H).fired().contains(Candle.POWER), "H lights nearest eligible obelisk");
				helper.assertTrue(ManaService.centi(player) < mana, "Candle pays once");
				helper.assertTrue(zombie.getTarget() == null && Candle.conceals(level, zombie, player), "lose target and block reacquisition");
				helper.assertValueEqual(ObeliskDrain.share(player, PowerRules.DEFAULT), weaker, Component.literal("only selected obelisk exempt"));
				var time = level.getServer().getWorldData().overworldData();
				long now = level.getGameTime();
				try {
					time.setGameTime(now + 3_599);
					helper.assertValueEqual(ObeliskDrain.share(player, PowerRules.DEFAULT), weaker,
						"the lit obelisk is exempt on the last tick of the circle");
					time.setGameTime(now + 3_600);
					helper.assertValueEqual(ObeliskDrain.share(player, PowerRules.DEFAULT), stronger,
						"the lit obelisk resumes draining when the circle expires");
					helper.assertFalse(Candle.conceals(level, zombie, player), "targeting resumes when the circle expires");
				} finally {
					time.setGameTime(now);
				}
				lit.setState(GraveState.MEMORIAL, 0);
				helper.assertFalse(Candle.conceals(level, zombie, player), "purified obelisk ends the circle");
			} finally {
				zombie.discard();
				owner.leave();
			}
		}, "night_hag");
		helper.succeed();
	}

	@GameTest
	public void candleTuningExtendsOwnThread(GameTestHelper helper) {
		candleReach(helper, true);
	}

	@GameTest
	public void candleTuningExtendsAllyThread(GameTestHelper helper) {
		candleReach(helper, false);
	}

	private static void candleReach(GameTestHelper helper, boolean own) {
		TestUtil.withMasters(helper, () -> {
			var level = helper.getLevel();
			var server = level.getServer();
			BlockPos lower = helper.absolutePos(new BlockPos(2, 1, 1));
			var keeper = ObeliskTestUtil.survivor(helper, 1.5, 1, 1.5);
			var ally = ObeliskTestUtil.survivor(helper, 4.5, 1, 1.5);
			try {
				ServerPlayer player = keeper.player();
				ServerPlayer fallen = own ? player : ally.player();
				ItemStack helmet = TestUtil.master(helper, "night_hag", player.nameAndId(), 3);
				helmet = TestUtil.nbtRoundTrip(helper, ItemStack.CODEC, helmet);
				player.setItemSlot(EquipmentSlot.HEAD, helmet);
				Grave original = candleGrave(helper, fallen, lower, level.getGameTime());
				castCandle(helper, player, lower, 160.125, 0);
				castCandle(helper, player, lower, 160, 20);
				ObeliskTestUtil.clear(server, original);

				Grave remote = candleGrave(helper, fallen, lower, level.getGameTime());
				castCandle(helper, player, lower, 240, 0);
				helper.assertTrue(MasterService.promote(server, TestUtil.id("night_hag"),
					TestUtil.id("candle_thread_reach"), MasterService.PromoteSource.ADMIN, false).changed(),
					"the stage-III tuning opens on the loaded helmet");
				castCandle(helper, player, lower, 240.125, 0);
				castCandle(helper, player, lower, 240, 20);
				ObeliskTestUtil.clear(server, remote);

				Grave expired = candleGrave(helper, fallen, lower, level.getGameTime() - 36_000);
				castCandle(helper, player, lower, 100, 0);
				ObeliskTestUtil.clear(server, expired);

				Grave cleared = candleGrave(helper, fallen, lower, level.getGameTime());
				cleared.setState(GraveState.MEMORIAL, 0);
				castCandle(helper, player, lower, 100, 0);
				ObeliskTestUtil.clear(server, cleared);

				Grave empty = candleGrave(helper, fallen, lower, level.getGameTime());
				empty.getItems().clear();
				castCandle(helper, player, lower, 100, 0);
				ObeliskTestUtil.clear(server, empty);
			} finally {
				ally.leave();
				keeper.leave();
			}
		}, "night_hag");
		helper.succeed();
	}

	private static Grave candleGrave(GameTestHelper helper, ServerPlayer fallen, BlockPos lower, long created) {
		Grave grave = ObeliskTestUtil.make(helper.getLevel(), fallen, lower, created, new ItemStack(Items.COAL));
		grave.enableEngine();
		grave.setState(GraveState.OPEN, 100);
		((PlayerAdditions) fallen).graves$setLastGrave(grave.getId());
		GravesApi.CREATED.invoker().onCreated(grave);
		return grave;
	}

	private static void castCandle(GameTestHelper helper, ServerPlayer player, BlockPos lower, double distance, int price) {
		Vec3 center = Vec3.atCenterOf(lower);
		player.snapTo(center.x + distance, center.y, center.z);
		CooldownService.resetAll(player);
		full(player);
		int mana = ManaService.centi(player);
		var report = KeyPressHandler.handle(player, PowerKey.H);
		helper.assertValueEqual(report.fired().contains(Candle.POWER), price > 0,
			"Candle at " + distance + " blocks: " + report.steps());
		helper.assertValueEqual(mana - ManaService.centi(player), 100 * price, "Candle keeps the distance price cap");
		helper.assertValueEqual(CooldownService.remainingTicks(player, Candle.POWER), 0,
			"Candle leaves no recast lock");
	}

	private static void full(ServerPlayer player) {
		ChillTestUtil.credits(player, 40);
		ManaService.fill(player);
	}
}
