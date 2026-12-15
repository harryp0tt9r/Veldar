package dev.veldar.test;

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

import net.fabricmc.fabric.api.gametest.v1.GameTest;

import dev.veldar.combat.Bulwark;
import dev.veldar.grave.Candle;
import dev.veldar.grave.ObeliskDrain;
import dev.veldar.mana.ManaService;
import dev.veldar.power.KeyPressHandler;
import dev.veldar.power.PowerKey;
import dev.veldar.power.table.PowerRules;
import dev.veldar.rescue.LodgeDebt;
import dev.veldar.rescue.Surety;
import dev.veldar.sign.SignService;
import eu.pb4.graves.grave.Grave;
import eu.pb4.graves.grave.GraveState;

public class StageEightRescueGameTest {
	@GameTest
	public void ownPetSavedOnceAndOwnerPaysHealth(GameTestHelper helper) {
		pet(helper, 20, true);
	}

	@GameTest
	public void lowOwnerHealthDoesNotPayOrSave(GameTestHelper helper) {
		pet(helper, 5, false);
	}

	private static void pet(GameTestHelper helper, int health, boolean saved) {
		TestUtil.withMasters(helper, () -> {
			var level = helper.getLevel();
			TestUtil.Connected owner = ObeliskTestUtil.survivor(helper, 1.5, 1, 1.5);
			ServerPlayer player = owner.player();
			Wolf wolf = EntityTypes.WOLF.create(level, EntitySpawnReason.COMMAND);
			try {
				player.setItemSlot(EquipmentSlot.CHEST, TestUtil.master(helper, "iron_heart", player.nameAndId(), 3));
				wolf.tame(player);
				Vec3 at = helper.absoluteVec(new Vec3(4.5, 1, 1.5));
				wolf.snapTo(at.x, at.y, at.z);
				level.addFreshEntity(wolf);
				player.lookAt(Anchor.EYES, wolf.getEyePosition());
				full(player);
				helper.assertTrue(KeyPressHandler.handle(player, PowerKey.H).fired().contains(Surety.POWER), "H vows to own pet");
				helper.assertTrue(SignService.has(player, Surety.POWER), "compact vow sign");
				player.setHealth(health);
				wolf.setHealth(1);
				wolf.hurtServer(level, level.damageSources().generic(), 12);
				helper.assertValueEqual(wolf.isAlive(), saved, Component.literal("lethal strike outcome"));
				if (saved) {
					helper.assertFalse(SignService.has(player, Surety.POWER), "the vow was consumed");
					helper.assertTrue(player.getHealth() < health && LodgeDebt.active(player), "owner paid health and received the debt");
					wolf.damageCooldownTime = 0;
					wolf.hurtServer(level, level.damageSources().genericKill(), 1000);
					helper.assertFalse(wolf.isAlive(), "unpreventable source still kills the saved pet");
				} else {
					helper.assertValueEqual(player.getHealth(), (float) health, Component.literal("the refusal did not take anyone's hearts"));
				}
			} finally {
				wolf.discard();
				owner.leave();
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
				lit.setState(GraveState.MEMORIAL, 0);
				helper.assertFalse(Candle.conceals(level, zombie, player), "purified obelisk ends the circle");
			} finally {
				zombie.discard();
				owner.leave();
			}
		}, "night_hag");
		helper.succeed();
	}

	private static void full(ServerPlayer player) {
		ChillTestUtil.credits(player, 40);
		ManaService.fill(player);
	}
}
