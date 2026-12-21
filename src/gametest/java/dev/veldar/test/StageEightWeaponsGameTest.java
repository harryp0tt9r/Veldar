package dev.veldar.test;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import com.mojang.serialization.JsonOps;

import net.minecraft.commands.arguments.EntityAnchorArgument.Anchor;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityProcessor;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntitySpawnRequest;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import net.minecraft.world.entity.projectile.arrow.Arrow;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.gametest.v1.GameTest;

import dev.veldar.artifact.Artifacts;
import dev.veldar.chase.Adder;
import dev.veldar.chase.Atonement;
import dev.veldar.combat.CombatClock;
import dev.veldar.cooldown.CooldownService;
import dev.veldar.data.MasterEntry;
import dev.veldar.data.MasterRegistry;
import dev.veldar.data.VeldarAttachments;
import dev.veldar.drought.Census;
import dev.veldar.drought.Drought;
import dev.veldar.drought.Thirst;
import dev.veldar.item.VeldarComponents;
import dev.veldar.mana.ManaService;
import dev.veldar.master.MasterService;
import dev.veldar.power.AbilityPreferencesService;
import dev.veldar.power.DispatchReport;
import dev.veldar.power.KeyPressHandler;
import dev.veldar.power.PowerKey;
import dev.veldar.power.PowerPreferences.Choice;
import dev.veldar.rescue.LodgeDebt;
import dev.veldar.rescue.Surety;
import dev.veldar.rescue.Tocsin;
import dev.veldar.sign.SignService;
import dev.veldar.windfall.OnceHuman;
import dev.veldar.windfall.OnceHumanApples.DailyDrops;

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
	public void censusRadiusFollowsTheStageThreeInstance(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			var connected = ObeliskTestUtil.survivor(helper, 1.5, 1, 1.5);
			ServerPlayer player = connected.player();
			try {
				ItemStack sword = TestUtil.roundTripNbt(helper, TestUtil.master(helper, "dry_wind", player.nameAndId(), 3));
				helper.assertFalse(sword.has(VeldarComponents.CENSUS), "legacy sword has no census component");
				player.setItemSlot(EquipmentSlot.MAINHAND, sword);
				censusBoundary(helper, player, 12);
				tune(helper, "dry_wind", "census_radius");
				censusBoundary(helper, player, 18);
				player.setItemSlot(EquipmentSlot.MAINHAND, TestUtil.master(helper, "dry_wind", player.nameAndId(), 3));
				censusBoundary(helper, player, 12);
			} finally {
				connected.leave();
			}
		}, "dry_wind");
		helper.succeed();
	}

	private static void censusBoundary(GameTestHelper helper, ServerPlayer player, int radius) {
		Zombie center = testMob(helper, EntityTypes.ZOMBIE, 6.5, 1.5);
		Zombie edge = testMob(helper, EntityTypes.ZOMBIE, 6.5 + radius, 1.5);
		Zombie outside = testMob(helper, EntityTypes.ZOMBIE, 6.625 + radius, 1.5);
		try {
			helper.assertTrue(castCensus(player, center).fired().contains(Census.POWER), "H selects the aimed zombie");
			helper.assertValueEqual(Drought.activeStacks(center), 2, "an uncounted species receives two stacks");
			helper.assertValueEqual(Drought.activeStacks(edge), 2, "the radius includes its edge at " + radius);
			helper.assertValueEqual(Drought.activeStacks(outside), 0, "the radius excludes the mob just outside " + radius);
		} finally {
			center.discard();
			edge.discard();
			outside.discard();
		}
	}

	@GameTest
	public void censusTuningKeepsAimExclusionsAndBudget(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			var connected = ObeliskTestUtil.survivor(helper, 1.5, 1, 1.5);
			ServerPlayer player = connected.player();
			List<Mob> mobs = new ArrayList<>();
			try {
				player.setItemSlot(EquipmentSlot.MAINHAND, TestUtil.master(helper, "dry_wind", player.nameAndId(), 3));
				tune(helper, "dry_wind", "census_radius");
				var center = testMob(helper, EntityTypes.ZOMBIE, 25, 1.5);
				mobs.add(center);
				var boss = testMob(helper, EntityTypes.WARDEN, 3.5, 4.5);
				mobs.add(boss);
				var villager = testMob(helper, EntityTypes.VILLAGER, 6.5, 4.5);
				mobs.add(villager);
				// Keep the long aim ray above the structures of other GameTests.
				mobs.forEach(mob -> mob.snapTo(mob.position().add(0, 8, 0)));
				// Start far enough that the near face of the zombie's hitbox is beyond 24.
				player.snapTo(helper.absoluteVec(new Vec3(0.5, 9, 1.5)));
				full(player);
				int full = ManaService.centi(player);
				for (Mob refused : List.of(center, boss, villager)) {
					helper.assertTrue(castCensus(player, refused).fired().isEmpty(), "H rejects " + refused.getType());
					helper.assertValueEqual(Drought.activeStacks(refused), 0, "refused target receives no stacks");
					helper.assertValueEqual(ManaService.centi(player), full, "refusal is free");
					helper.assertTrue(CooldownService.ready(player, Census.POWER), "refusal starts no cooldown");
				}
				player.snapTo(helper.absoluteVec(new Vec3(3.5, 9, 1.5)));
				var otherSpecies = testMob(helper, EntityTypes.HUSK, 25, 3.5);
				mobs.add(otherSpecies);
				otherSpecies.snapTo(otherSpecies.position().add(0, 8, 0));
				List<Zombie> neighbors = new ArrayList<>();
				for (int i = 1; i <= 8; i++) {
					Zombie neighbor = testMob(helper, EntityTypes.ZOMBIE, 25 + i, 1.5);
					neighbor.snapTo(neighbor.position().add(0, 8, 0));
					neighbors.add(neighbor);
					mobs.add(neighbor);
				}
				var report = castCensus(player, center);
				helper.assertTrue(report.fired().contains(Census.POWER), "the same aimed zombie is now within reach: " + report.steps());
				helper.assertValueEqual(report.line(), "", "no action bar text");
				helper.assertTrue(report.chat().isEmpty(), "no chat text");
				helper.assertTrue(SignService.has(player, Census.POWER.withSuffix("_applied")), "success uses a sign");
				helper.assertValueEqual(ManaService.centi(player), full - 2000, "H costs 20 Ether");
				helper.assertValueEqual(CooldownService.remainingTicks(player, Census.POWER), 400, "H starts a 20-second cooldown");
				helper.assertValueEqual(Drought.activeStacks(center), 2, "the aimed mob counts toward the limit");
				for (Zombie neighbor : neighbors.subList(0, 7)) {
					helper.assertValueEqual(Drought.activeStacks(neighbor), 2, "the closest same-species mobs receive stacks");
				}
				helper.assertValueEqual(Drought.activeStacks(neighbors.getLast()), 0, "the ninth zombie exceeds the cap");
				helper.assertValueEqual(Drought.activeStacks(otherSpecies), 0, "a different species in range receives no stacks");
			} finally {
				mobs.forEach(Mob::discard);
				connected.leave();
			}
		}, "dry_wind");
		helper.succeed();
	}

	private static DispatchReport castCensus(ServerPlayer player, Mob target) {
		CooldownService.resetAll(player);
		full(player);
		player.lookAt(Anchor.EYES, target.getBoundingBox().getCenter());
		return KeyPressHandler.handle(player, PowerKey.H);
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
	public void atonementDeflectionLimitFollowsTheHandAtLaunch(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			var owner = ObeliskTestUtil.survivor(helper, 1.5, 1, 1.5);
			var ally = ObeliskTestUtil.survivor(helper, 7.5, 1, 1.5);
			var player = owner.player();
			var level = player.level();
			var world = level.getServer().getWorldData().overworldData();
			long now = level.getGameTime();
			ItemStack bow = TestUtil.master(helper, "snake_tongue", player.nameAndId(), 3);
			player.setItemSlot(EquipmentSlot.MAINHAND, bow);
			var master = TestUtil.id("snake_tongue");
			var registry = MasterRegistry.get(level.getServer());
			var old = MasterEntry.CODEC.encodeStart(JsonOps.INSTANCE, registry.entry(master)).getOrThrow().getAsJsonObject();
			old.remove("tuning");
			registry.restore(master, MasterEntry.CODEC.parse(JsonOps.INSTANCE, old).getOrThrow());
			var skeleton = testMob(helper, EntityTypes.SKELETON, 2.5, 1.5);
			try {
				assertAtonementDeflections(helper, player, bow, skeleton, EquipmentSlot.MAINHAND, EquipmentSlot.MAINHAND, 4);
				world.setGameTime(now + 10);
				tune(helper, "snake_tongue", "atonement_offhand");
				var saved = MasterEntry.CODEC.encodeStart(JsonOps.INSTANCE, registry.entry(master)).getOrThrow();
				registry.restore(master, MasterEntry.CODEC.parse(JsonOps.INSTANCE, saved).getOrThrow());
				assertAtonementDeflections(helper, player, bow, skeleton, EquipmentSlot.MAINHAND, EquipmentSlot.MAINHAND, 4);
				world.setGameTime(now + 20);
				assertAtonementDeflections(helper, player, bow, skeleton, EquipmentSlot.MAINHAND, EquipmentSlot.OFFHAND, 4);
				world.setGameTime(now + 30);
				assertAtonementDeflections(helper, player, bow, skeleton, EquipmentSlot.OFFHAND, EquipmentSlot.MAINHAND, 1);
			} finally {
				world.setGameTime(now);
				skeleton.discard();
				ally.leave();
				owner.leave();
			}
		}, "snake_tongue");
		helper.succeed();
	}

	private static void assertAtonementDeflections(GameTestHelper helper, ServerPlayer player, ItemStack bow, Mob skeleton,
			EquipmentSlot launchHand, EquipmentSlot impactHand, long expectedDeflections) {
		player.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
		player.setItemSlot(EquipmentSlot.OFFHAND, ItemStack.EMPTY);
		player.setItemSlot(launchHand, bow);
		Arrow shot = new Arrow(player.level(), player, new ItemStack(Items.ARROW), bow);
		List<Arrow> incoming = new ArrayList<>();
		try {
			for (int i = 0; i < 5; i++) incoming.add(incoming(helper, skeleton));
			Vec3 velocity = incoming.getFirst().getDeltaMovement();
			full(player);
			int before = ManaService.centi(player);
			Atonement.tag(player, bow, shot);
			if (launchHand != impactHand) {
				player.setItemSlot(launchHand, ItemStack.EMPTY);
				player.setItemSlot(impactHand, bow);
			}
			Atonement.impact(shot, helper.absoluteVec(new Vec3(5.5, 2, 1.5)), null);
			helper.assertValueEqual(ManaService.centi(player), before - 300, "each new field costs three Ether");
			tickAtonement(helper);
			helper.assertValueEqual(incoming.stream().filter(arrow -> !arrow.getDeltaMovement().equals(velocity)).count(), expectedDeflections,
				"the field keeps the deflection limit for " + launchHand + " at impact in " + impactHand);
		} finally {
			shot.discard();
			incoming.forEach(Arrow::discard);
		}
	}

	@GameTest
	public void offhandAtonementDeflectsOnlyOneHostileShotAndStopsOnH(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			var owner = ObeliskTestUtil.survivor(helper, 1.5, 1, 1.5);
			var ally = ObeliskTestUtil.survivor(helper, 7.5, 1, 1.5);
			ServerPlayer player = owner.player();
			ItemStack bow = TestUtil.master(helper, "snake_tongue", player.nameAndId(), 3);
			player.setItemSlot(EquipmentSlot.OFFHAND, bow);
			helper.assertFalse(KeyPressHandler.handle(player, PowerKey.H).fired().contains(Atonement.POWER),
				"the base bow has no offhand Отвод");
			tune(helper, "snake_tongue", "atonement_offhand");
			var skeleton = testMob(helper, EntityTypes.SKELETON, 2.5, 1.5);
			var wither = testMob(helper, EntityTypes.WITHER, 2.5, 2.5);
			Arrow boss = incoming(helper, wither);
			Arrow pvp = incoming(helper, player);
			Arrow first = incoming(helper, skeleton);
			Arrow second = incoming(helper, skeleton);
			helper.setBlock(5, 0, 1, Blocks.STONE);
			AbstractArrow shot = shoot(helper, player, bow);
			try {
				full(player);
				Vec3 velocity = first.getDeltaMovement();
				Vec3 impact = helper.absoluteVec(new Vec3(5.5, 2, 1.5));
				ManaService.set(player, 299);
				shot.snapTo(impact);
				shot.setDeltaMovement(0, -2, 0);
				shot.tick();
				tickAtonement(helper);
				helper.assertValueEqual(ManaService.centi(player), 299, "shortfall debits nothing");
				helper.assertTrue(first.getDeltaMovement().equals(velocity), "without Ether there is no field");
				helper.assertTrue(SignService.has(player, Atonement.POWER.withSuffix("_refused")), "shortfall appears in the sign row");
				shot.discard();

				ManaService.set(player, 300);
				shot = shoot(helper, player, bow);
				shot.snapTo(impact);
				shot.setDeltaMovement(0, -2, 0);
				shot.tick();
				helper.assertValueEqual(ManaService.centi(player), 0, "offhand bow places a field by default");
				first.setDeltaMovement(Vec3.ZERO);
				second.setDeltaMovement(Vec3.ZERO);
				tickAtonement(helper);
				helper.assertTrue(boss.getDeltaMovement().equals(velocity), "wither is excluded");
				helper.assertTrue(pvp.getDeltaMovement().equals(velocity), "player projectiles are excluded");
				first.setDeltaMovement(velocity);
				second.setDeltaMovement(velocity);
				tickAtonement(helper);
				tickAtonement(helper);
				int deflected = (first.getDeltaMovement().equals(velocity) ? 0 : 1)
					+ (second.getDeltaMovement().equals(velocity) ? 0 : 1);
				helper.assertValueEqual(deflected, 1, "only one of two incoming mob shots can be deflected in the same tick");
				helper.assertTrue(KeyPressHandler.handle(player, PowerKey.H).fired().contains(Atonement.POWER), "H works in the off hand");
				helper.assertFalse(SignService.has(player, Atonement.POWER.withSuffix("_field")), "switching off clears the field");
				helper.assertTrue(KeyPressHandler.handle(player, PowerKey.H).fired().contains(Atonement.POWER), "H enables it again");
				helper.assertFalse(SignService.has(player, Atonement.POWER.withSuffix("_field")), "switching back on does not restore the field");
			} finally {
				for (Entity entity : new Entity[]{first, second, boss, pvp, shot, skeleton, wither}) entity.discard();
				ally.leave();
				owner.leave();
			}
		}, "snake_tongue");
		helper.succeed();
	}

	@GameTest
	public void atonementProtectsVillagersAndTheOwnersPet(GameTestHelper helper) {
		assertPeacefulIntercept(helper, EntityTypes.VILLAGER);
		assertPeacefulIntercept(helper, EntityTypes.WOLF);
		helper.succeed();
	}

	private static void assertPeacefulIntercept(GameTestHelper helper, EntityType<? extends Mob> type) {
		TestUtil.withMasters(helper, () -> {
			var owner = ObeliskTestUtil.survivor(helper, 1.5, 1, 1.5);
			ServerPlayer player = owner.player();
			ItemStack bow = TestUtil.master(helper, "snake_tongue", player.nameAndId(), 3);
			player.setItemSlot(EquipmentSlot.MAINHAND, bow);
			Mob ward = testMob(helper, type, 7.5, 1.5);
			if (ward instanceof TamableAnimal pet) pet.tame(player);
			Mob skeleton = testMob(helper, EntityTypes.SKELETON, 2.5, 1.5);
			Arrow hostile = incoming(helper, skeleton);
			hostile.snapTo(helper.absoluteVec(new Vec3(4.5, 1.6, 1.5)));
			full(player);
			helper.setBlock(5, 0, 1, Blocks.STONE);
			AbstractArrow fieldShot = shoot(helper, player, bow);
			try {
				fieldShot.snapTo(helper.absoluteVec(new Vec3(5.5, 2, 1.5)));
				fieldShot.setDeltaMovement(0, -2, 0);
				fieldShot.tick();
				Vec3 incoming = hostile.getDeltaMovement();
				helper.setBlock(6, 1, 1, Blocks.STONE);
				tickAtonement(helper);
				helper.assertValueEqual(hostile.getDeltaMovement(), incoming, "a wall blocks the path to " + type);
				helper.setBlock(6, 1, 1, Blocks.AIR);
				tickAtonement(helper);
				helper.assertFalse(hostile.getDeltaMovement().equals(incoming), "the field protects " + type);
			} finally {
				for (Entity entity : new Entity[]{ward, skeleton, hostile, fieldShot}) entity.discard();
				owner.leave();
			}
		}, "snake_tongue");
	}

	@GameTest
	public void stageThreeArrowPassesThroughPeacefulMobsAndKeepsPvpEnchantments(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			var owner = ObeliskTestUtil.survivor(helper, 1.5, 1, 1.5);
			var rival = ObeliskTestUtil.survivor(helper, 7.5, 1, 1.5);
			ServerPlayer player = owner.player();
			ServerPlayer victim = rival.player();
			victim.getAttribute(Attributes.MAX_HEALTH).setBaseValue(100);
			victim.setHealth(100);
			ItemStack bow = TestUtil.master(helper, "snake_tongue", player.nameAndId(), 3);
			var registry = helper.getLevel().registryAccess().lookupOrThrow(Registries.ENCHANTMENT);
			bow.enchant(registry.getOrThrow(Enchantments.PUNCH), 2);
			bow.enchant(registry.getOrThrow(Enchantments.FLAME), 1);
			player.setItemSlot(EquipmentSlot.MAINHAND, bow);
			Mob villager = testMob(helper, EntityTypes.VILLAGER, 3.5, 1.5);
			Mob trader = testMob(helper, EntityTypes.WANDERING_TRADER, 4.5, 1.5);
			var wolf = testMob(helper, EntityTypes.WOLF, 5.5, 1.5);
			wolf.tame(victim);
			full(player);
			helper.assertTrue(KeyPressHandler.handle(player, PowerKey.H).fired().contains(Atonement.POWER), "switch off before firing");
			AbstractArrow baseArrow = shoot(helper, player, bow);
			helper.assertFalse(Atonement.passesThrough(baseArrow, villager), "base arrows still hit villagers");
			helper.assertFalse(Atonement.passesThrough(baseArrow, wolf), "base arrows still hit pets");
			baseArrow.discard();
			tune(helper, "snake_tongue", "atonement_pass_through");
			AbstractArrow arrow = shoot(helper, player, bow);
			try {
				int before = ManaService.centi(player);
				Vec3 impulse = victim.getDeltaMovement();
				arrow.snapTo(helper.absoluteVec(new Vec3(2.5, 1.65, 1.5)));
				arrow.setDeltaMovement(6, 0, 0);
				arrow.tick();
				for (Mob mob : new Mob[]{villager, trader, wolf}) {
					helper.assertValueEqual(mob.getHealth(), mob.getMaxHealth(), "the arrow passes this peaceful mob unharmed");
					helper.assertFalse(mob.isOnFire(), "Flame also passes through");
				}
				helper.assertTrue(victim.getHealth() < victim.getMaxHealth(), "the arrow reaches and hurts the player");
				helper.assertTrue(victim.getRemainingFireTicks() > 0, "Flame still applies to the player");
				helper.assertTrue(victim.getDeltaMovement().subtract(impulse).horizontalDistanceSqr() > 0.01, "Punch still applies to the player");
				helper.assertValueEqual(ManaService.centi(player), before, "pass-through is free while Отвод is off");
			} finally {
				for (Entity entity : new Entity[]{arrow, wolf, trader, villager}) entity.discard();
				rival.leave();
				owner.leave();
			}
		}, "snake_tongue");
		helper.succeed();
	}

	private static <T extends Mob> T testMob(GameTestHelper helper, EntityType<T> type, double x, double z) {
		var level = helper.getLevel();
		T mob = type.create(level, EntitySpawnReason.COMMAND);
		mob.snapTo(helper.absoluteVec(new Vec3(x, 1, z)));
		mob.setNoAi(true);
		level.addFreshEntity(mob);
		EntityAccess.await(helper, level, mob);
		return mob;
	}

	private static Arrow incoming(GameTestHelper helper, LivingEntity shooter) {
		var level = helper.getLevel();
		Arrow arrow = new Arrow(level, shooter, new ItemStack(Items.ARROW), new ItemStack(Items.BOW));
		arrow.snapTo(helper.absoluteVec(new Vec3(4.5, 2, 1.5)));
		arrow.setDeltaMovement(0.75, 0, 0);
		level.addFreshEntity(arrow);
		EntityAccess.await(helper, level, arrow);
		return arrow;
	}

	private static AbstractArrow shoot(GameTestHelper helper, ServerPlayer player, ItemStack bow) {
		var level = helper.getLevel();
		AABB area = AABB.ofSize(player.position(), 8, 8, 8);
		List<AbstractArrow> before = level.getEntitiesOfClass(AbstractArrow.class, area);
		player.getInventory().add(new ItemStack(Items.ARROW));
		((BowItem) bow.getItem()).releaseUsing(bow, level, player, bow.getUseDuration(player) - 20);
		return level.getEntitiesOfClass(AbstractArrow.class, area,
			arrow -> arrow.getOwner() == player && !before.contains(arrow)).getFirst();
	}

	private static void tickAtonement(GameTestHelper helper) {
		// Run the scheduler task inside withMasters before the shared registry entry is restored.
		try {
			var tick = Atonement.class.getDeclaredMethod("tick", MinecraftServer.class);
			tick.setAccessible(true);
			tick.invoke(null, helper.getLevel().getServer());
		} catch (ReflectiveOperationException e) {
			throw new AssertionError(e);
		}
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
	public void windfallApplesFilterKillsAndRespectTheRealDayCap(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			var source = ObeliskTestUtil.survivor(helper, 1.5, 1, 1.5);
			var level = helper.getLevel();
			ServerPlayer owner = source.player();
			try {
				owner.setItemSlot(EquipmentSlot.MAINHAND, TestUtil.master(helper, "windfall", owner.nameAndId(), 3));
				long day = LocalDate.now(ZoneOffset.UTC).toEpochDay();
				owner.setAttached(VeldarAttachments.WINDFALL_APPLES, new DailyDrops(day - 1, 3));
				Zombie baseMob = zombie(helper, 3.5, 1.5);
				try {
					baseMob.tickCount = 100;
					CombatClock.start(owner);
					notifyWindfallKill(baseMob, owner);
					helper.assertValueEqual(souls(owner), 0, "base combat kill gives no soul");
					helper.assertValueEqual(owner.getAttached(VeldarAttachments.WINDFALL_APPLES), new DailyDrops(day - 1, 3),
						"the base axe grants no apple");
					tune(helper, "windfall", "once_human_apples");
					notifyWindfallKill(baseMob, owner);
					helper.assertValueEqual(owner.getAttached(VeldarAttachments.WINDFALL_APPLES), new DailyDrops(day, 1),
						"the apple tuning does not require combat souls");
					helper.assertValueEqual(souls(owner), 0, "apple tuning grants no combat souls");
					tune(helper, "windfall", "once_human_combat_souls");
					notifyWindfallKill(baseMob, owner);
					helper.assertValueEqual(souls(owner), 1, "combat soul tuning now applies");
					owner.setAttached(VeldarAttachments.WINDFALL_APPLES, new DailyDrops(day - 1, 3));
				} finally {
					CombatClock.clear(owner);
					baseMob.discard();
				}
				ItemStack axe = owner.getMainHandItem();
				owner.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
				tickOnceHuman(helper);
				owner.setItemSlot(EquipmentSlot.MAINHAND, axe);
				helper.assertValueEqual(souls(owner), 0, "begin the apple filter cases with an empty soul pool");
				CompoundTag tag = new CompoundTag();
				tag.putString("id", "minecraft:zombie");
				for (var reason : List.of(EntitySpawnReason.COMMAND, EntitySpawnReason.SPAWNER, EntitySpawnReason.TRIAL_SPAWNER)) {
					var mob = (Zombie) EntityType.loadEntityRecursive(tag, level, new EntitySpawnRequest(reason, true), EntityProcessor.NOP);
					try {
						mob.tickCount = reason == EntitySpawnReason.COMMAND ? 99 : 100;
						notifyWindfallKill(mob, owner);
					} finally {
						mob.discard();
					}
				}
				helper.assertValueEqual(owner.getAttached(VeldarAttachments.WINDFALL_APPLES), new DailyDrops(day - 1, 3),
					"young, regular spawner and trial spawner mobs drop no apples");
				helper.assertValueEqual(souls(owner), 3, "the apple filters preserve soul collection");
				Zombie mob = zombie(helper, 3.5, 1.5);
				try {
					mob.tickCount = 100;
					for (String excluded : List.of(OnceHuman.RITUAL_RISEN, OnceHuman.VELDAR_BOSS)) {
						mob.addTag(excluded);
						notifyWindfallKill(mob, owner);
						mob.removeTag(excluded);
					}
					helper.assertValueEqual(owner.getAttached(VeldarAttachments.WINDFALL_APPLES), new DailyDrops(day - 1, 3),
						"ritual and boss mobs never drop apples");
					for (int i = 1; i <= 4; i++) {
						notifyWindfallKill(mob, owner);
						helper.assertValueEqual(owner.getAttached(VeldarAttachments.WINDFALL_APPLES), new DailyDrops(day, Math.min(i, 3)),
							"the new day allows only the first three successful rolls");
					}
				} finally {
					mob.discard();
				}
			} finally {
				source.leave();
			}
		}, "windfall");
		helper.succeed();
	}

	// Start the kill event with a known successful drop roll, after vanilla loot has had its chance to consume randomness.
	private static void tune(GameTestHelper helper, String master, String id) {
		helper.assertTrue(MasterService.promote(helper.getLevel().getServer(), TestUtil.id(master), TestUtil.id(id),
			MasterService.PromoteSource.ADMIN, false).changed(), "registered tuning opens on the same artifact");
	}

	private static void notifyWindfallKill(Zombie mob, ServerPlayer owner) {
		long seed = 0;
		while (true) {
			mob.getRandom().setSeed(seed);
			if (mob.getRandom().nextFloat() < .03F) break;
			seed++;
		}
		mob.getRandom().setSeed(seed);
		ServerLivingEntityEvents.AFTER_DEATH.invoker().afterDeath(mob, owner.level().damageSources().playerAttack(owner));
	}

	@GameTest
	public void mercyKeepsItsFloorAndHealsTheLowestEligibleAlly(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			var source = ObeliskTestUtil.survivor(helper, 1.5, 1, 1.5);
			var victim = ObeliskTestUtil.survivor(helper, 3.5, 1, 1.5);
			ServerPlayer owner = source.player();
			ServerPlayer ally = victim.player();
			var level = helper.getLevel();
			var world = level.getServer().getWorldData().overworldData();
			long now = level.getGameTime();
			try {
				owner.setItemSlot(EquipmentSlot.MAINHAND, TestUtil.master(helper, "windfall", owner.nameAndId(), 3));
				full(owner);
				killRisen(helper, owner);
				owner.setHealth(10);
				ManaService.set(owner, 600);
				tickOnceHuman(helper);
				helper.assertValueEqual(owner.getHealth(), 14F, "base Mercy can use the last six Ether");
				helper.assertValueEqual(ManaService.centi(owner), 0, "base Mercy has no reserve floor");
				world.setGameTime(now + 60);
				tune(helper, "windfall", "once_human_mercy_reserve");
				for (int i = 0; i < 4; i++) killRisen(helper, owner);
				helper.assertValueEqual(souls(owner), 3, "the fourth kill keeps the pool at three");
				owner.setHealth(10);
				ally.setHealth(5);
				int floor = (ManaService.maxCenti(owner) + 9) / 10;
				ManaService.set(owner, 599 + floor);
				tickOnceHuman(helper);
				helper.assertValueEqual(souls(owner), 3, "unaffordable Mercy keeps its soul");
				helper.assertValueEqual(ally.getHealth(), 5F, "unaffordable Mercy leaves the ally alone");
				ManaService.set(owner, 600 + floor);
				CombatClock.start(owner);
				tickOnceHuman(helper);
				helper.assertValueEqual(souls(owner), 3, "combat silences the healer");
				CombatClock.clear(owner);
				tickOnceHuman(helper);
				helper.assertValueEqual(ally.getHealth(), 9F, "Mercy chooses the lower health percentage");
				helper.assertValueEqual(ManaService.centi(owner), floor, "Mercy spends six Ether at the exact floor");
				helper.assertValueEqual(souls(owner), 2, "Mercy spends one soul");
				ManaService.fill(owner);
				world.setGameTime(now + 119);
				tickOnceHuman(helper);
				helper.assertValueEqual(souls(owner), 2, "Mercy waits its full three seconds");
				world.setGameTime(now + 120);
				CombatClock.start(ally);
				tickOnceHuman(helper);
				helper.assertValueEqual(owner.getHealth(), 14F, "Mercy can heal its owner and skips an ally in combat");
				helper.assertValueEqual(ally.getHealth(), 9F, "combat silences Mercy for its recipient");
				world.setGameTime(now + 1859);
				ally.setHealth(20);
				tickOnceHuman(helper);
				helper.assertValueEqual(souls(owner), 1, "the soul still lives at 1799 ticks");
				world.setGameTime(now + 1860);
				tickOnceHuman(helper);
				helper.assertValueEqual(souls(owner), 0, "the soul expires after ninety seconds");
				killRisen(helper, owner);
				ItemStack axe = owner.getMainHandItem();
				owner.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
				tickOnceHuman(helper);
				owner.setItemSlot(EquipmentSlot.MAINHAND, axe);
				helper.assertValueEqual(souls(owner), 0, "reequipping the axe cannot restore the pool");
			} finally {
				world.setGameTime(now);
				CombatClock.clear(owner);
				CombatClock.clear(ally);
				source.leave();
				victim.leave();
			}
		}, "windfall");
		helper.succeed();
	}

	@GameTest
	public void returnKeepsTheTotemAndTocsinTakesPriority(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			var source = ObeliskTestUtil.survivor(helper, 1.5, 1, 1.5);
			var victim = ObeliskTestUtil.survivor(helper, 3.5, 1, 1.5);
			var level = helper.getLevel();
			ServerPlayer owner = source.player();
			ServerPlayer ward = victim.player();
			try {
				owner.setItemSlot(EquipmentSlot.MAINHAND, TestUtil.master(helper, "windfall", owner.nameAndId(), 3));
				ward.setItemSlot(EquipmentSlot.CHEST, TestUtil.master(helper, "iron_heart", ward.nameAndId(), 3));
				ward.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.TOTEM_OF_UNDYING));
				full(owner);
				full(ward);
				killRisen(helper, owner);
				killRisen(helper, owner);
				int before = ManaService.centi(owner);
				ward.setHealth(1);
				ward.hurtServer(level, level.damageSources().generic(), 20);
				helper.assertTrue(Tocsin.edge(ward) != null, "Tocsin takes the lethal hit first");
				helper.assertTrue(ward.getOffhandItem().is(Items.TOTEM_OF_UNDYING), "Tocsin keeps the totem");
				helper.assertValueEqual(souls(owner), 2, "Tocsin takes no souls");
				helper.assertValueEqual(ManaService.centi(owner), before, "Tocsin takes no Ether from the axe owner");

				ward.removeAttached(VeldarAttachments.EDGE);
				ward.setItemSlot(EquipmentSlot.CHEST, ItemStack.EMPTY);
				ward.damageCooldownTime = 0;
				ManaService.set(owner, 799);
				helper.assertTrue(ServerLivingEntityEvents.ALLOW_DEATH.invoker().allowDeath(ward,
					level.damageSources().generic(), 20), "799 centi-Ether is insufficient");
				helper.assertValueEqual(souls(owner), 2, "an unaffordable rescue keeps both souls");
				ManaService.set(owner, 800);
				CombatClock.start(ward);
				helper.assertTrue(ServerLivingEntityEvents.ALLOW_DEATH.invoker().allowDeath(ward,
					level.damageSources().generic(), 20), "combat on the ward disables Return");
				CombatClock.clear(ward);
				ward.hurtServer(level, level.damageSources().generic(), 20);
				helper.assertValueEqual(ward.getHealth(), 2F, "Return raises the ward to one heart");
				helper.assertValueEqual(ManaService.centi(owner), 0, "Return may use the last eight Ether");
				helper.assertTrue(ward.getOffhandItem().is(Items.TOTEM_OF_UNDYING), "Return keeps the totem");
				helper.assertValueEqual(ward.getAttached(VeldarAttachments.SOUL_RETURN_END), level.getGameTime() + 12_000,
					"the ten-minute lock is stored on the ward");
				helper.assertFalse(owner.hasAttached(VeldarAttachments.SOUL_RETURN_END), "the owner has no Return lock");
				full(owner);
				killRisen(helper, owner);
				killRisen(helper, owner);
				helper.assertTrue(ServerLivingEntityEvents.ALLOW_DEATH.invoker().allowDeath(ward,
					level.damageSources().generic(), 20), "the ward's lock prevents a repeat rescue");
				helper.assertValueEqual(souls(owner), 2, "the ward's lock preserves both new souls");
			} finally {
				CombatClock.clear(ward);
				source.leave();
				victim.leave();
			}
		}, "windfall", "iron_heart");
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

	private static void killRisen(GameTestHelper helper, ServerPlayer owner) {
		Zombie zombie = zombie(helper, 5.5, 1.5);
		zombie.hurtServer(helper.getLevel(), helper.getLevel().damageSources().playerAttack(owner), 100);
		zombie.discard();
	}

	private static void tickOnceHuman(GameTestHelper helper) {
		try {
			var tick = OnceHuman.class.getDeclaredMethod("tick", MinecraftServer.class);
			tick.setAccessible(true);
			tick.invoke(null, helper.getLevel().getServer());
		} catch (ReflectiveOperationException e) {
			throw new AssertionError(e);
		}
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
