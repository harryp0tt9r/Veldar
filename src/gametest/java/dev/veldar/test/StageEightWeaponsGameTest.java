package dev.veldar.test;

import java.util.Optional;

import net.minecraft.commands.arguments.EntityAnchorArgument.Anchor;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.entity.projectile.arrow.Arrow;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.gametest.v1.GameTest;

import dev.veldar.artifact.Artifacts;
import dev.veldar.chase.Adder;
import dev.veldar.chase.Atonement;
import dev.veldar.cooldown.CooldownService;
import dev.veldar.drought.Census;
import dev.veldar.drought.Drought;
import dev.veldar.drought.Thirst;
import dev.veldar.mana.ManaService;
import dev.veldar.power.AbilityPreferencesService;
import dev.veldar.power.DispatchReport;
import dev.veldar.power.KeyPressHandler;
import dev.veldar.power.PowerKey;
import dev.veldar.power.PowerPreferences.Choice;
import dev.veldar.rescue.LodgeDebt;
import dev.veldar.rescue.Surety;
import dev.veldar.sign.SignService;
import dev.veldar.windfall.OnceHuman;

public class StageEightWeaponsGameTest {
	@GameTest
	public void censusCountsOneDeathThenSetsUpThirst(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			var level = helper.getLevel();
			var connected = ObeliskTestUtil.survivor(helper, 1.5, 1, 1.5);
			ServerPlayer player = connected.player();
			Zombie killed = zombie(helper, 3.5, 1.5);
			Zombie next = zombie(helper, 4.5, 1.5);
			ItemStack sword = TestUtil.master(helper, "dry_wind", player.nameAndId(), 3);
			player.setItemSlot(EquipmentSlot.MAINHAND, sword);
			try {
				helper.assertTrue(Census.counts(sword).isEmpty(), "an old sword has an empty count");
				killed.hurtServer(level, level.damageSources().playerAttack(player), 100);
				var type = Identifier.withDefaultNamespace("zombie");
				helper.assertValueEqual(Census.counts(sword).get(type), 1, Component.literal("one direct death"));
				killed.hurtServer(level, level.damageSources().playerAttack(player), 100);
				helper.assertValueEqual(Census.counts(sword).get(type), 1, Component.literal("no double count"));
				ItemStack loaded = TestUtil.roundTripNbt(helper, sword);
				helper.assertValueEqual(Census.counts(loaded), Census.counts(sword), Component.literal("count persists"));
				ItemStack received = TestUtil.roundTripNet(helper, sword);
				helper.assertValueEqual(Census.counts(received), Census.counts(sword), Component.literal("count reaches the item tooltip over the network"));
				killed.discard();
				player.lookAt(Anchor.EYES, next.getBoundingBox().getCenter());
				full(player);
				var report = KeyPressHandler.handle(player, PowerKey.H);
				helper.assertTrue(report.fired().contains(Census.POWER), "H prepares the species: " + report.steps());
				helper.assertValueEqual(Drought.activeStacks(next), 2, Component.literal("two stacks ready"));
				helper.assertTrue(KeyPressHandler.handle(player, PowerKey.X).fired().contains(Thirst.POWER), "X consumes the preparation");
				helper.assertValueEqual(Drought.activeStacks(next), 0, Component.literal("Жажда consumed the stacks"));
			} finally {
				killed.discard();
				next.discard();
				connected.leave();
			}
		}, "dry_wind");
		helper.succeed();
	}

	@GameTest
	public void impactChargesOnceAndToggleStopsArming(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			var level = helper.getLevel();
			var connected = ObeliskTestUtil.survivor(helper, 1.5, 1, 1.5);
			ServerPlayer player = connected.player();
			ItemStack bow = TestUtil.master(helper, "snake_tongue", player.nameAndId(), 3);
			player.setItemSlot(EquipmentSlot.MAINHAND, bow);
			Arrow arrow = new Arrow(level, player, new ItemStack(Items.ARROW), bow);
			try {
				full(player);
				Vec3 impact = helper.absoluteVec(new Vec3(5.5, 2, 1.5));
				Atonement.tag(player, bow, arrow);
				int before = ManaService.centi(player);
				Atonement.impact(arrow, impact, null);
				helper.assertValueEqual(ManaService.centi(player), before - 300, Component.literal("field cost"));
				Atonement.impact(arrow, impact, null);
				helper.assertValueEqual(ManaService.centi(player), before - 300, Component.literal("one impact can purchase a field"));
				helper.assertTrue(SignService.has(player, Atonement.POWER.withSuffix("_field")), "field sign");
				KeyPressHandler.handle(player, PowerKey.H);
				Atonement.tag(player, bow, arrow);
				Atonement.impact(arrow, impact, null);
				helper.assertValueEqual(ManaService.centi(player), before - 300, Component.literal("switch off does not charge"));
			} finally {
				connected.leave();
			}
		}, "snake_tongue");
		helper.succeed();
	}

	@GameTest
	public void adderLeavesEnoughEtherForEnabledAtonement(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			var connection = ObeliskTestUtil.survivor(helper, 1.5, 1, 1.5);
			ServerPlayer player = connection.player();
			try {
				player.setItemSlot(EquipmentSlot.MAINHAND, TestUtil.master(helper, "snake_tongue", player.nameAndId(), 3));
				full(player);
				ManaService.set(player, 800);
				var refused = KeyPressHandler.handle(player, PowerKey.X);
				helper.assertTrue(refused.outcome(Adder.POWER).orElseThrow() == DispatchReport.Outcome.REMAINDER,
					"eight Ether would leave nothing for the switched-on reaction");
				helper.assertValueEqual(ManaService.centi(player), 800, Component.literal("no money taken for a refusal"));
				ManaService.set(player, 1100);
				helper.assertTrue(KeyPressHandler.handle(player, PowerKey.X).fired().contains(Adder.POWER), "at eleven Ether the charge fits");
				helper.assertValueEqual(ManaService.centi(player), 300, Component.literal("one field remains affordable"));
				CooldownService.resetAll(player);
				helper.assertTrue(KeyPressHandler.handle(player, PowerKey.H).fired().contains(Atonement.POWER), "H switches the reaction off");
				helper.assertValueEqual(ManaService.centi(player), 300, Component.literal("switching remains free"));
				ManaService.set(player, 800);
				helper.assertTrue(KeyPressHandler.handle(player, PowerKey.X).fired().contains(Adder.POWER), "a switched-off reaction keeps no Ether");
				helper.assertValueEqual(ManaService.centi(player), 0, Component.literal("the single charge spends eight"));
			} finally {
				connection.leave();
			}
		}, "snake_tongue");
		helper.succeed();
	}

	@GameTest
	public void returnDefersToSuretyAndRefusesPlayerDamage(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			var level = helper.getLevel();
			var source = ObeliskTestUtil.survivor(helper, 1.5, 1, 1.5);
			var victim = ObeliskTestUtil.survivor(helper, 3.5, 1, 1.5);
			ServerPlayer owner = source.player();
			ServerPlayer ward = victim.player();
			Zombie first = zombie(helper, 5.5, 1.5);
			Zombie second = zombie(helper, 5.5, 2.5);
			try {
				owner.setItemSlot(EquipmentSlot.MAINHAND, TestUtil.master(helper, "windfall", owner.nameAndId(), 3));
				full(owner);
				first.hurtServer(level, level.damageSources().playerAttack(owner), 100);
				second.hurtServer(level, level.damageSources().playerAttack(owner), 100);
				helper.assertValueEqual(souls(owner), 2, "two direct risen kills earn two souls");
				first.discard();
				second.discard();
				int before = ManaService.centi(owner);
				helper.assertTrue(ServerLivingEntityEvents.ALLOW_DEATH.invoker().allowDeath(ward,
					level.damageSources().playerAttack(owner), 100), "PvP bypasses Return");
				helper.assertValueEqual(ManaService.centi(owner), before, "PvP takes no Ether");
				helper.assertValueEqual(souls(owner), 2, "PvP takes no souls");

				ItemStack armor = TestUtil.master(helper, "iron_heart", owner.nameAndId(), 3);
				owner.setItemSlot(EquipmentSlot.CHEST, armor);
				Choice surety = new Choice(Artifacts.data(armor).instance(), Surety.POWER);
				helper.assertFalse(AbilityPreferencesService.request(owner, PowerKey.H, Optional.of(surety)).rejected(),
					"the protector can choose Surety over the axe's H");
				ManaService.fill(owner);
				int beforeVow = ManaService.centi(owner);
				owner.lookAt(Anchor.EYES, ward.getEyePosition());
				var vow = KeyPressHandler.handle(owner, PowerKey.H);
				helper.assertTrue(vow.fired().contains(Surety.POWER), "H pledges the ally: " + vow.steps());
				helper.assertTrue(Surety.protecting(ward), "the live vow reserves the ally's rescue");
				int afterVow = beforeVow - 1200;
				helper.assertValueEqual(ManaService.centi(owner), afterVow, "the vow costs twelve Ether on placement");

				owner.setHealth(11);
				ward.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.TOTEM_OF_UNDYING));
				ward.setHealth(1);
				ward.hurtServer(level, level.damageSources().generic(), 20);
				helper.assertTrue(ward.isAlive() && ward.getHealth() == 1F && ward.getOffhandItem().isEmpty(),
					"the totem saves the ward when the pledge cannot spend ten health");
				helper.assertTrue(Surety.protecting(ward), "the unspent vow is still active");
				helper.assertValueEqual(owner.getHealth(), 11F, "the unaffordable pledge costs no health");
				helper.assertFalse(LodgeDebt.active(owner), "the unaffordable pledge creates no debt");
				helper.assertValueEqual(souls(owner), 2, "Return leaves both souls under a valid pledge");
				helper.assertValueEqual(ManaService.centi(owner), afterVow, "the lethal hit costs no additional Ether");

				owner.setShiftKeyDown(true);
				helper.assertTrue(KeyPressHandler.handle(owner, PowerKey.H).fired().contains(Surety.POWER), "sneak-H releases the pledge");
				owner.setShiftKeyDown(false);
				helper.assertValueEqual(ManaService.centi(owner), afterVow, "releasing the pledge is free");
				ward.damageCooldownTime = 0;
				ward.setHealth(1);
				ward.hurtServer(level, level.damageSources().generic(), 20);
				helper.assertValueEqual(ward.getHealth(), 2F, Component.literal("Return healed the dying ally"));
				helper.assertValueEqual(ManaService.centi(owner), afterVow - 800, Component.literal("one Ether charge"));
				helper.assertFalse(SignService.has(owner, OnceHuman.POWER), "both souls were consumed atomically");
			} finally {
				first.discard();
				second.discard();
				source.leave();
				victim.leave();
			}
		}, "windfall", "iron_heart");
		helper.succeed();
	}

	private static int souls(ServerPlayer owner) {
		return SignService.signs(owner).stream().filter(sign -> sign.id().equals(OnceHuman.POWER))
			.mapToInt(sign -> sign.number()).findFirst().orElse(0);
	}

	private static Zombie zombie(GameTestHelper helper, double x, double z) {
		var level = helper.getLevel();
		Zombie zombie = EntityTypes.ZOMBIE.create(level, EntitySpawnReason.COMMAND);
		Vec3 at = helper.absoluteVec(new Vec3(x, 1, z));
		zombie.snapTo(at.x, at.y, at.z);
		level.addFreshEntity(zombie);
		return zombie;
	}

	private static void full(ServerPlayer player) {
		ChillTestUtil.credits(player, 40);
		ManaService.fill(player);
	}
}
