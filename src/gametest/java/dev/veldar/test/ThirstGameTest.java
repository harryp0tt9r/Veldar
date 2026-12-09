package dev.veldar.test;

import java.util.ArrayList;
import java.util.List;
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
import dev.veldar.power.LoadoutService;
import dev.veldar.power.PowerDispatcher;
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
			helper.assertTrue(ManaService.centi(s.player) == mana - 300, "three Ether, with no Drought payment");
			helper.assertTrue(s.player.getFoodData().getFoodLevel() == 15, "one food point per stack");
			helper.assertTrue(s.player.getHealth() == 15, "healed five health");
			helper.assertTrue(Drought.stacks(target) == 0 && Drought.expires(target) == 0 && !Drought.paidBy(target, s.player),
				"stack count, timer and paid set cleared");
			helper.assertTrue(target.getScale() == 1 && target.getAttribute(Attributes.MOVEMENT_SPEED).getModifier(Drought.SLOW) == null,
				"scale and speed modifiers cleared");
			helper.assertTrue(CooldownService.remainingTicks(s.player, THIRST) == 200, "ten seconds of cooldown");

			Drought.lay(target, 2);
			s.press(Outcome.ON_COOLDOWN);
			helper.assertTrue(target.getHealth() == 12.5F && Drought.stacks(target) == 2, "repeat leaves damage and stacks alone");
			helper.assertTrue(s.player.getHealth() == 15 && s.player.getFoodData().getFoodLevel() == 15 && ManaService.centi(s.player) == mana - 300,
				"repeat leaves health, food and Ether alone");
			helper.assertTrue(CooldownService.remainingTicks(s.player, THIRST) == 200, "repeat leaves the cooldown alone");
		});
	}

	@GameTest
	public void lethalDrainDoesNotSpreadAndAllowsExactlyEnoughFood(GameTestHelper helper) {
		scene(helper, 2, s -> {
			Zombie target = s.zombie(4.5, 2.5);
			Zombie neighbor = s.zombie(4.5, 3.5);
			target.setHealth(4);
			Drought.lay(target, 3);
			s.player.getFoodData().setFoodLevel(3);
			s.aim(target.getEyePosition());
			s.press(Outcome.FIRED);
			helper.assertTrue(!target.isAlive() && Drought.stacks(neighbor) == 0, "drain killed the target without spreading ash");
			helper.assertTrue(s.player.getFoodData().getFoodLevel() == 0 && s.player.getHealth() == 13,
				"exactly enough food, three health gained");
		});
	}

	@GameTest
	public void pvpClockSilencesOnlyHealing(GameTestHelper helper) {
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
				helper.assertTrue(s.player.getHealth() == 10, "the running clock silenced healing");
				helper.assertTrue(target.getHealth() == 17 && Drought.stacks(target) == 0, "damage and drain went through");
				helper.assertTrue(s.player.getFoodData().getFoodLevel() == 18 && ManaService.centi(s.player) == mana - 300,
					"food and Ether were paid");
				helper.assertTrue(CooldownService.remainingTicks(s.player, THIRST) == 200, "cooldown started");
			} finally {
				server.getGameRules().set(GameRules.PVP, pvp, server);
			}
		});
	}

	@GameTest
	public void lowEtherAndLowFoodRefuseWithoutChangingState(GameTestHelper helper) {
		scene(helper, 2, s -> {
			Zombie target = s.zombie(4.5, 2.5);
			Drought.lay(target, 5);
			s.aim(target.getBoundingBox().getCenter());
			ManaService.set(s.player, 299);
			s.refusal(target, Outcome.NO_MANA);
			ManaService.fill(s.player);
			s.player.getFoodData().setFoodLevel(4);
			s.refusal(target, Outcome.REFUSED);
		});
	}

	@GameTest
	public void aRefusedDamageCallPreservesTheOriginalDrought(GameTestHelper helper) {
		scene(helper, 2, s -> {
			Zombie target = s.zombie(4.5, 2.5);
			s.player.getAttribute(Attributes.ATTACK_SPEED).setBaseValue(100);
			s.player.attack(target);
			Drought.lay(target, 4);
			helper.assertTrue(Drought.paidBy(target, s.player) && Drought.dried(target), "the target carries paid, drying stacks");
			s.aim(target.getBoundingBox().getCenter());
			target.setPermanentlyInvulnerable(true);
			ManaService.fill(s.player);
			s.refusal(target, Outcome.REFUSED);
			helper.assertTrue(Drought.paidBy(target, s.player), "the original paid marker remains");
			target.setPermanentlyInvulnerable(false);
			s.press(Outcome.FIRED);
			helper.assertTrue(!Drought.paidBy(target, s.player) && Drought.stacks(target) == 0, "a later successful hit consumes the stacks");
		});
	}

	@GameTest
	public void oneStackAndExpiredStacksRefuseWithoutChangingState(GameTestHelper helper) {
		scene(helper, 2, s -> {
			Zombie target = s.zombie(4.5, 2.5);
			s.aim(target.getBoundingBox().getCenter());
			Drought.lay(target, 1);
			s.refusal(target, Outcome.REFUSED);
			ToLongFunction<MinecraftServer> previous = Drought.setClock(server -> s.now);
			try {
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
			DispatchReport report = PowerDispatcher.dispatch(player, PowerKey.X, LoadoutService.get(player));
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
