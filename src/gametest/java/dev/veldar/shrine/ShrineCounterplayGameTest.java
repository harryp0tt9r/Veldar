package dev.veldar.shrine;

import java.util.ArrayList;
import java.util.List;

import dev.veldar.Veldar;
import dev.veldar.test.TestUtil;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

public final class ShrineCounterplayGameTest {
	private static final int CYCLES = 3;
	private static final double STEP = .30;

	@GameTest(padding = 28, maxTicks = 1950)
	public void dryWind(GameTestHelper helper) {
		run(helper, ShrineMasters.DRY_WIND);
	}

	@GameTest(padding = 28, maxTicks = 1950)
	public void windfall(GameTestHelper helper) {
		run(helper, ShrineMasters.WINDFALL);
	}

	@GameTest(padding = 28, maxTicks = 1950)
	public void stormPetrel(GameTestHelper helper) {
		run(helper, ShrineMasters.STORM_PETREL);
	}

	@GameTest(padding = 28, maxTicks = 1950)
	public void greatSerpent(GameTestHelper helper) {
		run(helper, ShrineMasters.GREAT_SERPENT);
	}

	@GameTest(padding = 28, maxTicks = 1950)
	public void earthRumble(GameTestHelper helper) {
		run(helper, ShrineMasters.EARTH_RUMBLE);
	}

	@GameTest(padding = 28, maxTicks = 1950)
	public void nightHag(GameTestHelper helper) {
		run(helper, ShrineMasters.NIGHT_HAG);
	}

	@GameTest(padding = 28, maxTicks = 1950)
	public void ironHeart(GameTestHelper helper) {
		run(helper, ShrineMasters.IRON_HEART);
	}

	@GameTest(padding = 28, maxTicks = 1950)
	public void starfall(GameTestHelper helper) {
		run(helper, ShrineMasters.STARFALL);
	}

	@GameTest(padding = 28, maxTicks = 1950)
	public void lodestar(GameTestHelper helper) {
		run(helper, ShrineMasters.LODESTAR);
	}

	@GameTest(padding = 28, maxTicks = 1950)
	public void snakeTongue(GameTestHelper helper) {
		run(helper, ShrineMasters.SNAKE_TONGUE);
	}

	private static void run(GameTestHelper test, ShrineMasters master) {
		var level = test.getLevel();
		var fixture = test.absolutePos(new BlockPos(4, 1, 4));
		var chunk = ChunkPos.containing(fixture);
		var arena = new BlockPos(chunk.getMinBlockX() + 7, fixture.getY(), chunk.getMinBlockZ() + 7);
		var centre = Vec3.atBottomCenterOf(arena);
		// Keep the full movement course in the encounter's entity-ticking chunk.
		for (int x = -7; x <= 7; x++) {
			for (int z = -7; z <= 7; z++) {
				level.setBlockAndUpdate(arena.offset(x, -1, z), Blocks.STONE.defaultBlockState());
				for (int y = 0; y <= 4; y++) {
					boolean wall = y <= 2 && (Math.abs(x) == 7 || Math.abs(z) == 7);
					level.setBlockAndUpdate(arena.offset(x, y, z), (wall ? Blocks.STONE : Blocks.AIR).defaultBlockState());
				}
			}
		}
		var chest = arena.offset(-6, 0, -6);
		level.setBlockAndUpdate(chest, Blocks.CHEST.defaultBlockState());
		ShrineTrials.placeDemoSite(level, arena, arena, chest, master.id());
		var site = new ShrineTrialData.Site(level, arena);
		var first = TestUtil.connect(test);
		var second = TestUtil.connect(test);
		equip(first.player());
		equip(second.player());
		first.player().snapTo(centre.add(3, 0, 0));
		second.player().setGameMode(GameType.SPECTATOR);
		second.player().snapTo(centre.add(0, 3, 0));
		test.startSequence().thenWaitUntil(() -> {
			var attempt = ShrineTrialData.get(level).attempt(site);
			test.assertTrue(attempt.isPresent(), "the site awakens through the normal entry point");
		}).thenExecute(() -> {
			var attempt = ShrineTrialData.get(level).attempt(site).orElseThrow();
			var boss = (DryWindSpirit) level.getEntity(attempt.boss());
			test.assertTrue(boss != null && boss.engaged(), "the encounter begins");
			new Scenario(test, boss, arena, first, second).start();
		});
	}

	private static void equip(ServerPlayer player) {
		player.setGameMode(GameType.SURVIVAL);
		player.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
		player.setInvulnerableTime(0);
		player.damageCooldownTime = 0;
		player.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.IRON_SWORD));
		player.getAttribute(Attributes.MAX_HEALTH).setBaseValue(100);
		player.setHealth(100);
		player.getFoodData().setFoodLevel(17);
		player.getFoodData().setSaturation(0);
	}

	private static final class Scenario {
		private final GameTestHelper test;
		private final DryWindSpirit boss;
		private final BlockPos arena;
		private final TestUtil.Connected first;
		private final TestUtil.Connected second;
		private final List<String> beats = new ArrayList<>();
		private List<ServerPlayer> players;
		private Vec3 flank;
		private DryWindSpirit.Phase previous;
		private int mode;
		private int elapsed;
		private int attacks;
		private int cancelled;
		private float damage;
		private int fullHits;
		private int longestQuiet;
		private int quiet;
		private float previousHealth;
		private boolean struck;

		Scenario(GameTestHelper test, DryWindSpirit boss, BlockPos arena,
				TestUtil.Connected first, TestUtil.Connected second) {
			this.test = test;
			this.boss = boss;
			this.arena = arena;
			this.first = first;
			this.second = second;
		}

		void start() {
			long now = test.getLevel().getGameTime();
			boss.reset(arena, now);
			boss.resumeMigratedFight(mode % 2 == 0 ? 1 : .48F, now);
			boss.secondPhase(mode % 2 != 0);
			boolean pair = mode >= 2;
			second.player().setGameMode(pair ? GameType.SURVIVAL : GameType.SPECTATOR);
			players = pair ? List.of(first.player(), second.player()) : List.of(first.player());
			first.player().snapTo(boss.position().add(3, 0, 0));
			second.player().snapTo(boss.position().add(pair ? 3.65 : 0, pair ? 0 : 3, 0));
			for (var player : players) player.setHealth(player.getMaxHealth());
			previous = boss.phase();
			beats.clear();
			attacks = 0;
			cancelled = 0;
			elapsed = 0;
			struck = false;
			tick();
		}

		private void tick() {
			test.assertTrue(++elapsed < 470, "three declared attacks complete for " + boss.masterId()
				+ " mode " + mode + " in " + boss.phase() + " after " + beats);
			for (var player : players) player.doTick();
			var phase = boss.phase();
			boolean newWindup = phase == DryWindSpirit.Phase.WINDUP && previous != phase;
			if (previous == DryWindSpirit.Phase.WINDUP && phase == DryWindSpirit.Phase.RECOVER) cancelled++;
			if (newWindup) {
				if (struck) {
					beats.add(String.format(java.util.Locale.ROOT, "%d/%.1f/%d", fullHits, damage, longestQuiet));
					attacks++;
					if (attacks >= CYCLES) {
						finish();
						return;
					}
				}
				var direction = boss.forward();
				flank = new Vec3(-direction.z, 0, direction.x);
				fullHits = 0;
				damage = 0;
				quiet = 0;
				longestQuiet = 0;
				previousHealth = 0;
				struck = false;
			}
			if (flank != null) {
				if (phase == DryWindSpirit.Phase.STRIKE) struck = true;
				boolean evade = !struck || phase == DryWindSpirit.Phase.STRIKE
					&& test.getLevel().getGameTime() - boss.phaseStarted() < 4;
				float health = 0;
				for (int index = 0; index < players.size(); index++) {
					var player = players.get(index);
					health += player.getHealth();
					double side = index == 0 ? 1 : -1;
					var target = boss.position().add(flank.scale(side * (evade ? 3.6 : 1.75)));
					var fromArena = target.subtract(Vec3.atBottomCenterOf(arena)).multiply(1, 0, 1);
					double fromCentre = fromArena.horizontalDistance();
					if (fromCentre > 5.9) target = target.subtract(fromArena.scale((fromCentre - 5.9) / fromCentre));
					var toTarget = target.subtract(player.position()).multiply(1, 0, 1);
					double horizontal = toTarget.horizontalDistance();
					if (horizontal > .01) {
						var step = toTarget.scale(Math.min(STEP, horizontal) / horizontal);
						player.move(net.minecraft.world.entity.MoverType.SELF, step);
					}
					if (!evade && player.distanceToSqr(boss) <= 2.8 * 2.8
							&& player.getAttackStrengthScale(.5F) >= .99F && player.hasLineOfSight(boss)) {
						float before = boss.getHealth();
						player.attack(boss);
						if (boss.getHealth() < before) fullHits++;
					}
				}
				if (!newWindup) {
					float loss = Math.max(0, previousHealth - health);
					damage += loss;
					quiet = loss > 0 ? 0 : quiet + 1;
					longestQuiet = Math.max(longestQuiet, quiet);
				}
				previousHealth = health;
			}
			previous = phase;
			test.runAfterDelay(1, this::tick);
		}

		private void finish() {
			Veldar.LOGGER.info("Shrine counterplay {} phase={} players={} hits/damage/quietTicks={} cancelled={}",
				boss.masterId().getPath(), mode % 2 + 1, players.size(), String.join(" ", beats), cancelled);
			flank = null;
			if (++mode < 4) {
				start();
			} else {
				first.leave();
				second.leave();
				test.succeed();
			}
		}
	}
}
