package dev.veldar.test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.ToLongFunction;

import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.gametest.v1.GameTest;

import dev.veldar.combat.CombatClock;
import dev.veldar.cooldown.CooldownService;
import dev.veldar.drought.Drought;
import dev.veldar.mana.ManaService;
import dev.veldar.power.DispatchReport;
import dev.veldar.power.DispatchReport.Outcome;
import dev.veldar.power.KeyPressHandler;
import dev.veldar.power.PowerKey;

public class ThirstGameTest {
	private static final Identifier THIRST = TestUtil.id("thirst");

	@GameTest
	public void spendsAndDamagesThroughArmorOnce(GameTestHelper helper) {
		scene(helper, 2, s -> {
			Zombie target = s.zombie(4.5, 2.5);
			// A full, paid swing supplies the first stack and puts the mob in vanilla damage cooldown.
			s.player.getAttribute(Attributes.ATTACK_SPEED).setBaseValue(100);
			s.player.attack(target);
			helper.assertTrue(Drought.stacks(target) == 1 && Drought.paidBy(target, s.player), "the first stack is paid");
			Drought.lay(target, 4);
			target.getAttribute(Attributes.ARMOR).setBaseValue(20);
			target.setHealth(20);
			helper.assertTrue(target.damageCooldownTime > 10, "target still protected by the sword hit's damage cooldown");
			helper.assertTrue(target.getScale() < 1 && Drought.dried(target), "five stacks shrank the target");
			s.aim(target.getBoundingBox().getCenter());
			int mana = ManaService.fill(s.player);

			s.press(Outcome.FIRED);
			helper.assertTrue(target.getHealth() == 12.5F, "five stacks deal exactly 7.5 to an armored dried mob");
			helper.assertTrue(ManaService.centi(s.player) == mana - 500, "five Ether, with no Drought payment");
			helper.assertTrue(s.player.getFoodData().getFoodLevel() == 20, "food unchanged");
			helper.assertTrue(s.player.getHealth() == 10, "health unchanged");
			helper.assertTrue(Drought.stacks(target) == 0 && Drought.expires(target) == 0 && !Drought.paidBy(target, s.player),
				"stack count, timer and paid set cleared");
			helper.assertTrue(target.getScale() == 1 && target.getAttribute(Attributes.MOVEMENT_SPEED).getModifier(Drought.SLOW) == null,
				"scale and speed modifiers cleared");
			helper.assertTrue(CooldownService.remainingTicks(s.player, THIRST) == 0, "no recast lock");

			Drought.lay(target, 2);
			s.press(Outcome.FIRED);
			helper.assertTrue(target.getHealth() == 9.5F && Drought.stacks(target) == 0, "a fresh set of stacks powers a new burst");
			helper.assertTrue(s.player.getHealth() == 10 && s.player.getFoodData().getFoodLevel() == 20
				&& ManaService.centi(s.player) == mana - 1000, "the second burst costs another five Ether");
			Drought.lay(target, 2);
			ManaService.set(s.player, 499);
			s.press(Outcome.NO_MANA);
			helper.assertTrue(target.getHealth() == 9.5F && Drought.stacks(target) == 2
				&& ManaService.centi(s.player) == 499, "an unaffordable burst preserves the target and Ether");
		});
	}

	@GameTest
	public void lethalBurstDoesNotSpreadFromTheCenterEvenWithNoFood(GameTestHelper helper) {
		scene(helper, 2, s -> {
			Zombie target = s.zombie(4.5, 2.5);
			Zombie neighbor = s.zombie(4.5, 3.5);
			target.setHealth(4);
			Drought.lay(target, 3);
			s.player.getFoodData().setFoodLevel(0);
			s.aim(target.getEyePosition());
			s.press(Outcome.FIRED);
			helper.assertTrue(!target.isAlive() && Drought.stacks(neighbor) == 0, "drain killed the target without spreading ash");
			helper.assertTrue(neighbor.getHealth() == 15.5F, "the neighbor took one burst hit");
			helper.assertTrue(s.player.getFoodData().getFoodLevel() == 0 && s.player.getHealth() == 10,
				"burst went through with an empty food bar");
			CooldownService.resetAll(s.player);
			s.aim(neighbor.getBoundingBox().getCenter());
			s.refusal(neighbor, Outcome.REFUSED);
		});
	}

	@GameTest
	public void pvpClockDoesNotSilenceBurstAgainstMobs(GameTestHelper helper) {
		scene(helper, 2, s -> {
			MinecraftServer server = helper.getLevel().getServer();
			boolean pvp = server.getGameRules().get(GameRules.PVP);
			server.getGameRules().set(GameRules.PVP, true, server);
			try {
				ServerPlayer other = s.connect(1.5, 3.5);
				other.hurtServer(helper.getLevel(), helper.getLevel().damageSources().playerAttack(s.player), 3);
				helper.assertTrue(CombatClock.inCombat(s.player) && !CombatClock.inCombat(other), "only the PvP aggressor has a running clock");
				Zombie target = s.zombie(4.5, 2.5);
				Drought.lay(target, 2);
				s.aim(target.getEyePosition());
				int mana = ManaService.centi(s.player);
				s.press(Outcome.FIRED);
				helper.assertTrue(s.player.getHealth() == 10, "burst does not heal");
				helper.assertTrue(target.getHealth() == 17 && Drought.stacks(target) == 0, "damage and drain went through");
				helper.assertTrue(s.player.getFoodData().getFoodLevel() == 20 && ManaService.centi(s.player) == mana - 500,
					"one Ether payment and no food payment");
				helper.assertTrue(CooldownService.remainingTicks(s.player, THIRST) == 0, "no recast lock");
			} finally {
				server.getGameRules().set(GameRules.PVP, pvp, server);
			}
		});
	}

	@GameTest
	public void lowEtherRefusesWithoutChangingState(GameTestHelper helper) {
		scene(helper, 2, s -> {
			Zombie target = s.zombie(4.5, 2.5);
			Drought.lay(target, 5);
			s.aim(target.getBoundingBox().getCenter());
			ManaService.set(s.player, 299);
			s.refusal(target, Outcome.NO_MANA);
		});
	}

	@GameTest
	public void zeroDamageOverrideRefusesWithoutSpendingStacks(GameTestHelper helper) {
		scene(helper, 2, s -> {
			Zombie target = s.zombie(4.5, 2.5);
			Zombie neighbor = s.zombie(4.5, 3.5);
			Drought.lay(target, 3);
			s.aim(target.getEyePosition());
			TestUtil.withTable(table -> TestUtil.withParams(table, "thirst", Map.of("damage_per_stack", 0F)), () -> {
				s.refusal(target, Outcome.REFUSED);
				helper.assertTrue(neighbor.getHealth() == 20 && neighbor.damageCooldownTime == 0, "the refused burst never touched its neighbor");
			});
		});
	}

	@GameTest
	public void aRefusedDamageCallPreservesTheOriginalDrought(GameTestHelper helper) {
		scene(helper, 2, s -> {
			Zombie target = s.zombie(4.5, 2.5);
			s.player.getAttribute(Attributes.ATTACK_SPEED).setBaseValue(100);
			s.player.attack(target);
			Drought.lay(target, 4);
			Zombie neighbor = s.zombie(4.5, 3.5);
			helper.assertTrue(Drought.paidBy(target, s.player) && Drought.dried(target), "the target carries paid, drying stacks");
			s.aim(target.getBoundingBox().getCenter());
			target.setPermanentlyInvulnerable(true);
			ManaService.fill(s.player);
			s.refusal(target, Outcome.REFUSED);
			helper.assertTrue(Drought.paidBy(target, s.player), "the original paid marker remains");
			helper.assertTrue(neighbor.getHealth() == 20, "a refused center does not hit its neighbors");
			target.setPermanentlyInvulnerable(false);
			s.press(Outcome.FIRED);
			helper.assertTrue(!Drought.paidBy(target, s.player) && Drought.stacks(target) == 0, "a later successful hit consumes the stacks");
			helper.assertTrue(neighbor.getHealth() == 12.5F, "the neighbor took one hit when the center accepted");
		});
	}

	@GameTest
	public void refusalKeepsWitheringAndSuccessCancelsIt(GameTestHelper helper) {
		scene(helper, 2, s -> {
			ToLongFunction<MinecraftServer> previous = Drought.setClock(server -> s.now);
			try {
				Zombie target = s.zombie(4.5, 2.5);
				Drought.lay(target, 5);
				target.setHealth(5);
				s.aim(target.getBoundingBox().getCenter());
				target.setPermanentlyInvulnerable(true);
				s.refusal(target, Outcome.REFUSED);
				target.setPermanentlyInvulnerable(false);
				s.now += 20;
				Drought.pass(helper.getLevel().getServer(), mob -> mob == target);
				helper.assertFalse(target.isAlive(), "the original withering still ran at its original time");

				Zombie surviving = s.zombie(4.5, 3.5);
				surviving.getAttribute(Attributes.MAX_HEALTH).setBaseValue(100);
				surviving.setHealth(25);
				Drought.lay(surviving, 5);
				s.aim(surviving.getBoundingBox().getCenter());
				s.press(Outcome.FIRED);
				s.now += 20;
				Drought.pass(helper.getLevel().getServer(), mob -> mob == surviving);
				helper.assertTrue(surviving.getHealth() == 17.5F, "a successful burst prevents the pending execution");
				CooldownService.resetAll(s.player);
				s.refusal(surviving, Outcome.REFUSED);
			} finally {
				Drought.setClock(previous);
			}
		});
	}

	@GameTest
	public void burstHitsThreeClosestVisibleEnemiesOnce(GameTestHelper helper) {
		scene(helper, 2, s -> {
			Zombie center = s.zombie(4.5, 2.5);
			Zombie first = s.zombie(4.5, 3.3);
			Zombie second = s.zombie(5.5, 2.0);
			Zombie third = s.zombie(5.7, 3.2);
			Zombie fourth = s.zombie(6.6, 3.8);
			Zombie wallTarget = s.zombie(4.5, 0.6);
			for (int height = 1; height <= 3; height++) helper.setBlock(new BlockPos(4, height, 1), Blocks.STONE);
			Mob cow = EntityTypes.COW.create(helper.getLevel(), EntitySpawnReason.COMMAND);
			s.spawn(cow, 5.2, 2.5);
			Mob boss = EntityTypes.WARDEN.create(helper.getLevel(), EntitySpawnReason.COMMAND);
			s.spawn(boss, 5.0, 3.0);
			ServerPlayer other = s.connect(3.9, 3.1);
			Drought.lay(center, 3);
			s.aim(center.getBoundingBox().getCenter());
			s.press(Outcome.FIRED);
			for (Zombie hit : List.of(center, first, second, third)) helper.assertTrue(hit.getHealth() == 15.5F, "one burst hit per target");
			for (Zombie missed : List.of(fourth, wallTarget)) helper.assertTrue(missed.getHealth() == 20, "out of the limit or behind the wall");
			for (var excluded : List.of(cow, boss, other)) helper.assertTrue(excluded.getHealth() == excluded.getMaxHealth(),
				"peaceful mobs, bosses and players are excluded from the burst");
		});
	}

	@GameTest
	public void aLivingBossCannotStartABurst(GameTestHelper helper) {
		scene(helper, 2, s -> {
			Mob boss = EntityTypes.WARDEN.create(helper.getLevel(), EntitySpawnReason.COMMAND);
			s.spawn(boss, 4.5, 2.5);
			Drought.lay(boss, 3);
			s.aim(boss.getEyePosition());
			s.refusal(boss, Outcome.REFUSED);
		});
	}

	@GameTest
	public void oneStackAndExpiredStacksRefuseWithoutChangingState(GameTestHelper helper) {
		scene(helper, 2, s -> {
			Zombie target = s.zombie(4.5, 2.5);
			s.aim(target.getBoundingBox().getCenter());
			ToLongFunction<MinecraftServer> previous = Drought.setClock(server -> s.now);
			try {
				Drought.lay(target, 1);
				s.refusal(target, Outcome.REFUSED);
				Drought.lay(target, 4);
				s.now = Drought.expires(target);
				s.aim(target.getBoundingBox().getCenter());
				// The cleanup scheduler has not run. Thirst must check the actual deadline.
				helper.assertTrue(Drought.stacks(target) == 5 && Drought.dried(target), "expired state awaits its cleanup pass");
				s.refusal(target, Outcome.REFUSED);
			} finally {
				Drought.setClock(previous);
			}
		});
	}

	@GameTest
	public void wallPlayerAndDistanceRefuseWithoutChangingState(GameTestHelper helper) {
		scene(helper, 2, s -> {
			Zombie target = s.zombie(4.5, 2.5);
			Drought.lay(target, 2);
			s.aim(target.getEyePosition());
			BlockPos wall = new BlockPos(3, 2, 2);
			helper.setBlock(wall, Blocks.STONE);
			s.refusal(target, Outcome.REFUSED);
			helper.setBlock(wall, Blocks.AIR);
			ServerPlayer other = s.connect(3.0, 2.5);
			s.aim(other.getEyePosition());
			s.refusal(target, Outcome.REFUSED);
			helper.assertTrue(other.getHealth() == other.getMaxHealth(), "player in aim unharmed");
			s.move(other, 3.0, 4.5);
			s.move(target, 6.5, 2.5);
			s.aim(target.getEyePosition());
			s.refusal(target, Outcome.REFUSED);
		});
	}

	@GameTest
	public void stageOneAndPassiveDroughtTargetsAreExcluded(GameTestHelper helper) {
		scene(helper, 1, s -> {
			Zombie target = s.zombie(4.5, 2.5);
			Drought.lay(target, 2);
			s.aim(target.getEyePosition());
			s.refusal(target, Outcome.STAGE);

			s.sword(2);
			s.move(target, 5.5, 4.5);
			Mob cow = EntityTypes.COW.create(helper.getLevel(), EntitySpawnReason.COMMAND);
			s.spawn(cow, 4.5, 2.5);
			Drought.lay(cow, 2);
			s.aim(cow.getEyePosition());
			s.refusal(cow, Outcome.REFUSED);
		});
	}

	private static void scene(GameTestHelper helper, int stage, Consumer<Scene> body) {
		TestUtil.withMasters(helper, () -> {
			try (Scene scene = new Scene(helper, stage)) {
				body.accept(scene);
			}
		}, "dry_wind");
		helper.succeed();
	}

	private static final class Scene implements AutoCloseable {
		final GameTestHelper helper;
		final ServerPlayer player;
		final Difficulty difficulty;
		final List<TestUtil.Connected> players = new ArrayList<>();
		final List<Mob> mobs = new ArrayList<>();
		long now = 100_000;

		Scene(GameTestHelper helper, int stage) {
			this.helper = helper;
			MinecraftServer server = helper.getLevel().getServer();
			difficulty = server.getWorldData().getDifficulty();
			server.setDifficulty(Difficulty.NORMAL, true);
			player = connect(1.5, 2.5);
			sword(stage);
			player.setHealth(10);
			ManaService.fill(player);
		}

		void sword(int stage) {
			player.setItemSlot(EquipmentSlot.MAINHAND, TestUtil.master(helper, "dry_wind", player.nameAndId(), stage));
		}

		ServerPlayer connect(double x, double z) {
			TestUtil.Connected connection = TestUtil.connect(helper);
			players.add(connection);
			ServerPlayer p = connection.player();
			p.setGameMode(GameType.SURVIVAL);
			p.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
			move(p, x, z);
			return p;
		}

		void move(net.minecraft.world.entity.Entity entity, double x, double z) {
			Vec3 at = helper.absoluteVec(new Vec3(x, 1, z));
			entity.snapTo(at.x, at.y, at.z);
		}

		Zombie zombie(double x, double z) {
			Zombie zombie = EntityTypes.ZOMBIE.create(helper.getLevel(), EntitySpawnReason.COMMAND);
			spawn(zombie, x, z);
			return zombie;
		}

		void spawn(Mob mob, double x, double z) {
			move(mob, x, z);
			mob.setNoAi(true);
			helper.getLevel().addFreshEntity(mob);
			mobs.add(mob);
		}

		void aim(Vec3 at) {
			player.lookAt(EntityAnchorArgument.Anchor.EYES, at);
		}

		void press(Outcome expected) {
			DispatchReport report = KeyPressHandler.handle(player, PowerKey.X);
			helper.assertTrue(report.outcome(THIRST).orElse(null) == expected, "Thirst: expected " + expected + ", got " + report.steps());
			helper.assertTrue(report.actionBar().isEmpty() && report.chat().isEmpty(), "no text feedback");
		}

		void refusal(Mob target, Outcome expected) {
			int food = player.getFoodData().getFoodLevel();
			int mana = ManaService.centi(player);
			float health = player.getHealth();
			float targetHealth = target.getHealth();
			int stacks = Drought.stacks(target);
			long expires = Drought.expires(target);
			press(expected);
			helper.assertTrue(player.getFoodData().getFoodLevel() == food && ManaService.centi(player) == mana && player.getHealth() == health,
				"refusal left food, Ether and player health unchanged");
			helper.assertTrue(Drought.stacks(target) == stacks && Drought.expires(target) == expires && target.getHealth() == targetHealth,
				"refusal left target health, stacks and expiry unchanged");
			helper.assertTrue(CooldownService.ready(player, THIRST), "refusal started no cooldown");
		}

		@Override
		public void close() {
			for (Mob mob : mobs) {
				Drought.clear(mob);
				mob.discard();
			}
			for (TestUtil.Connected connection : players) {
				CombatClock.clear(connection.player());
				ManaTestUtil.done(connection.player());
				connection.leave();
			}
			helper.getLevel().getServer().setDifficulty(difficulty, true);
		}
	}
}
