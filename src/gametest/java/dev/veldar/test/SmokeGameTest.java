package dev.veldar.test;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.ai.goal.MeleeAttackGoal;
import net.minecraft.world.entity.ai.goal.RangedBowAttackGoal;
import net.minecraft.world.entity.ai.goal.WrappedGoal;
import net.minecraft.world.entity.monster.skeleton.Skeleton;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.gametest.v1.GameTest;

import dev.veldar.cooldown.CooldownService;
import dev.veldar.mana.ManaService;
import dev.veldar.mixin.MeleeAttackGoalAccessor;
import dev.veldar.power.DispatchReport.Outcome;
import dev.veldar.power.KeyPressHandler;
import dev.veldar.power.PowerKey;
import dev.veldar.windfall.Berserk;
import dev.veldar.windfall.Smoke;

public class SmokeGameTest {
	@GameTest
	public void meleeGoalWaitsThenResumesAgainstTheSameTarget(GameTestHelper helper) {
		scene(helper, s -> {
			Zombie zombie = s.spawn(EntityTypes.ZOMBIE, 3.7, 2.5);
			WrappedGoal goal = s.start(zombie, MeleeAttackGoal.class);
			MeleeAttackGoalAccessor melee = (MeleeAttackGoalAccessor) goal.getGoal();
			// A real prior hit starts the vanilla melee cooldown. Tick the real goal up to its next strike.
			zombie.getGoalSelector().tickRunningGoals(true);
			helper.assertTrue(s.player.getHealth() < 20 && melee.veldar$attackCooldown() == 20, "the vanilla melee hit started its timer");
			s.player.setHealth(20);
			s.player.damageCooldownTime = 0;
			s.aim(zombie);
			s.press(PowerKey.H, Smoke.POWER, Outcome.REFUSED);
			for (int tick = 0; tick < 16; tick++) zombie.getGoalSelector().tickRunningGoals(true);
			int mana = ManaService.centi(s.player);
			s.press(PowerKey.H, Smoke.POWER, Outcome.FIRED);
			helper.assertTrue(melee.veldar$attackCooldown() == 12 && zombie.getTarget() == s.player && goal.isRunning(),
				"only the current melee attack timer moved");
			helper.assertTrue(ManaService.centi(s.player) == mana - 1100 && CooldownService.remainingTicks(s.player, Smoke.POWER) == 300,
				"the real H press spent eleven Ether and started a 15 second lock");
			for (int tick = 0; tick < 11; tick++) zombie.getGoalSelector().tickRunningGoals(true);
			helper.assertTrue(s.player.getHealth() == 20, "no blow during the smoke window");
			zombie.getGoalSelector().tickRunningGoals(true);
			helper.assertTrue(s.player.getHealth() < 20 && goal.isRunning() && zombie.getTarget() == s.player, "normal attack resumed");
		});
	}

	@GameTest
	public void drawIsCutAndBerserkStillEmpowersTheFollowUp(GameTestHelper helper) {
		scene(helper, s -> {
			Skeleton archer = s.spawn(EntityTypes.SKELETON, 4.7, 2.5);
			WrappedGoal goal = s.draw(archer);
			s.aim(archer);
			archer.getAttribute(Attributes.ARMOR).setBaseValue(0);
			s.player.getAttribute(Attributes.ATTACK_SPEED).setBaseValue(100);
			s.player.attack(archer);
			float ordinary = 20 - archer.getHealth();
			helper.assertTrue(ordinary > 0, "baseline is one actual axe hit");
			archer.setHealth(20);
			archer.damageCooldownTime = 0;
			s.press(PowerKey.X, Berserk.POWER, Outcome.FIRED);
			helper.assertTrue(Berserk.raging(s.player), "X activated Berserk");
			s.press(PowerKey.H, Smoke.POWER, Outcome.FIRED);
			helper.assertTrue(s.arrows() == 0 && !archer.isUsingItem() && goal.isRunning() && archer.getTarget() == s.player,
				"H canceled the actual bow draw without releasing an arrow or dropping aggro");
			s.player.attack(archer);
			helper.assertTrue(Math.abs(20 - archer.getHealth() - ordinary * 1.3F) < 0.001F,
				"the next real axe hit still got Berserk's 30% damage bonus");
			helper.assertTrue(Berserk.raging(s.player), "H kept Berserk running");
			for (int tick = 0; tick < 11; tick++) archer.getGoalSelector().tickRunningGoals(true);
			helper.assertTrue(!archer.isUsingItem() && s.arrows() == 0, "the archer could not redraw within the window");
			archer.getGoalSelector().tickRunningGoals(true);
			helper.assertTrue(archer.isUsingItem() && archer.getTarget() == s.player, "the same goal can redraw when the window ends");
			archer.setNoAi(true);
			for (int tick = 0; tick < 20; tick++) archer.tick();
			archer.getGoalSelector().tickRunningGoals(true);
			helper.assertTrue(s.arrows() == 1, "the same archer resumed firing normally");
		});
	}

	@GameTest
	public void onlyVisibleAttackingEnemiesInFrontCountTowardTheLimit(GameTestHelper helper) {
		scene(helper, s -> {
			Skeleton behind = s.spawn(EntityTypes.SKELETON, 1.2, 2.5);
			Skeleton blocked = s.spawn(EntityTypes.SKELETON, 4.5, 0.85);
			Skeleton outside = s.spawn(EntityTypes.SKELETON, 7.0, 2.5);
			Skeleton side = s.spawn(EntityTypes.SKELETON, 2.5, 4.7);
			for (Skeleton mob : List.of(behind, blocked, outside, side)) s.draw(mob);
			for (int y = 1; y <= 3; y++) helper.setBlock(new BlockPos(4, y, 1), Blocks.STONE);
			var cow = s.spawn(EntityTypes.COW, 3.3, 2.5);
			var boss = s.spawn(EntityTypes.WARDEN, 3.3, 3.0);
			MeleeAttackGoalAccessor cowMelee = s.excludedAttack(cow);
			MeleeAttackGoalAccessor bossMelee = s.excludedAttack(boss);
			ServerPlayer other = s.connect(3.9, 3.1);
			s.player.lookAt(EntityAnchorArgument.Anchor.EYES, helper.absoluteVec(new Vec3(6, 2.6, 2.5)));
			int mana = ManaService.centi(s.player);
			s.press(PowerKey.H, Smoke.POWER, Outcome.REFUSED);
			helper.assertTrue(ManaService.centi(s.player) == mana && CooldownService.ready(s.player, Smoke.POWER), "miss is free");
			helper.assertTrue(cowMelee.veldar$attackCooldown() == 0 && bossMelee.veldar$attackCooldown() == 0 && other.getHealth() == other.getMaxHealth(),
				"peaceful mobs, bosses and players were unaffected");

			Skeleton first = s.spawn(EntityTypes.SKELETON, 4.0, 2.5);
			Skeleton second = s.spawn(EntityTypes.SKELETON, 4.0, 3.35);
			Skeleton third = s.spawn(EntityTypes.SKELETON, 4.8, 2.5);
			Skeleton fourth = s.spawn(EntityTypes.SKELETON, 5.6, 2.5);
			for (Skeleton mob : List.of(first, second, third, fourth)) s.draw(mob);
			s.press(PowerKey.H, Smoke.POWER, Outcome.FIRED);
			for (Skeleton hit : List.of(first, second, third)) helper.assertFalse(hit.isUsingItem(), "closest interruptible enemy");
			for (Skeleton missed : List.of(fourth, behind, blocked, outside, side)) helper.assertTrue(missed.isUsingItem(), "outside sector, wall or limit");
		});
	}

	private static void scene(GameTestHelper helper, Consumer<Scene> body) {
		TestUtil.withMasters(helper, () -> {
			try (Scene scene = new Scene(helper)) {
				body.accept(scene);
			}
		}, "windfall");
		helper.succeed();
	}

	private static final class Scene implements AutoCloseable {
		final GameTestHelper helper;
		final ServerLevel level;
		final ServerPlayer player;
		final Difficulty difficulty;
		final List<TestUtil.Connected> players = new ArrayList<>();
		final List<Mob> mobs = new ArrayList<>();

		Scene(GameTestHelper helper) {
			this.helper = helper;
			level = helper.getLevel();
			difficulty = level.getServer().getWorldData().getDifficulty();
			level.getServer().setDifficulty(Difficulty.NORMAL, true);
			player = connect(2.5, 2.5);
			player.setItemSlot(EquipmentSlot.MAINHAND, TestUtil.master(helper, "windfall", player.nameAndId(), 2));
			ChillTestUtil.credits(player, 40);
			ManaService.fill(player);
		}

		ServerPlayer connect(double x, double z) {
			TestUtil.Connected connection = TestUtil.connect(helper);
			players.add(connection);
			ServerPlayer p = connection.player();
			p.setGameMode(GameType.SURVIVAL);
			p.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
			Vec3 at = helper.absoluteVec(new Vec3(x, 1, z));
			p.snapTo(at.x, at.y, at.z);
			p.setOnGround(true);
			return p;
		}

		<T extends Mob> T spawn(EntityType<T> type, double x, double z) {
			T mob = type.create(level, EntitySpawnReason.COMMAND);
			Vec3 at = helper.absoluteVec(new Vec3(x, 1, z));
			mob.snapTo(at.x, at.y, at.z);
			level.addFreshEntity(mob);
			mobs.add(mob);
			return mob;
		}

		WrappedGoal start(Mob mob, Class<? extends Goal> type) {
			mob.setTarget(player);
			WrappedGoal goal = mob.getGoalSelector().getAvailableGoals().stream()
				.filter(wrapped -> type.isInstance(wrapped.getGoal())).findFirst().orElseThrow();
			goal.start();
			return goal;
		}

		MeleeAttackGoalAccessor excludedAttack(PathfinderMob mob) {
			MeleeAttackGoal attack = new MeleeAttackGoal(mob, 0, false);
			mob.getGoalSelector().addGoal(0, attack);
			mob.setTarget(player);
			mob.getGoalSelector().getAvailableGoals().stream().filter(wrapped -> wrapped.getGoal() == attack).findFirst().orElseThrow().start();
			return (MeleeAttackGoalAccessor) (Goal) attack;
		}

		WrappedGoal draw(Skeleton mob) {
			mob.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.BOW));
			WrappedGoal goal = start(mob, RangedBowAttackGoal.class);
			mob.getGoalSelector().tickRunningGoals(true);
			helper.assertTrue(mob.isUsingItem(), "real ranged goal started drawing");
			return goal;
		}

		int arrows() {
			return level.getEntitiesOfClass(AbstractArrow.class, player.getBoundingBox().inflate(10)).size();
		}

		void aim(Mob mob) {
			player.lookAt(EntityAnchorArgument.Anchor.EYES, mob.getEyePosition());
		}

		void press(PowerKey key, Identifier power, Outcome expected) {
			var report = KeyPressHandler.handle(player, key);
			helper.assertTrue(report.outcome(power).orElse(null) == expected, key + ": expected " + expected + ", got " + report.steps());
		}

		@Override
		public void close() {
			for (Mob mob : mobs) mob.discard();
			for (var arrow : level.getEntitiesOfClass(AbstractArrow.class, player.getBoundingBox().inflate(10))) arrow.discard();
			for (TestUtil.Connected connection : players) {
				ManaTestUtil.done(connection.player());
				connection.leave();
			}
			level.getServer().setDifficulty(difficulty, true);
		}
	}
}
