package dev.veldar.shrine;

import java.util.Comparator;
import java.util.Set;
import java.util.UUID;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.client.gametest.v1.screenshot.TestScreenshotOptions;
import net.fabricmc.fabric.api.client.gametest.v1.world.TestWorldSave;
import net.minecraft.client.CameraType;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

@SuppressWarnings("UnstableApiUsage")
public final class ArtifactArtsClientGameTest implements FabricClientGameTest {
	private static final int ARENA_Y = 180;

	@Override
	public void runTest(ClientGameTestContext context) {
		var camera = context.computeOnClient(mc -> mc.options.getCameraType());
		boolean hudHidden = context.computeOnClient(mc -> mc.gui.hud.isHidden());
		try {
			context.runOnClient(mc -> {
				mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
				if (!mc.gui.hud.isHidden()) mc.gui.hud.toggle();
			});
			recordArtsAndReload(context);
		} finally {
			context.runOnClient(mc -> {
				mc.options.setCameraType(camera);
				if (mc.gui.hud.isHidden() != hudHidden) mc.gui.hud.toggle();
			});
		}
	}

	private static void recordArtsAndReload(ClientGameTestContext context) {
		var masters = ShrineMasters.values();
		var last = arena(masters.length - 1);
		var lastMaster = masters[masters.length - 1];
		TestWorldSave save;
		EncounterIds before;
		try (var world = context.worldBuilder().adjustSettings(settings -> {
			settings.setName("Veldar 0.9.11 — приёмы мастеров");
			settings.setDifficulty(Difficulty.NORMAL);
			settings.setGameMode(WorldCreationUiState.SelectedGameMode.SURVIVAL);
		}).create()) {
			world.getConnection().waitForChunksDownload();
			for (int index = 0; index < masters.length; index++) {
				record(context, world, arena(index), masters[index]);
			}
			before = ids(world, last, lastMaster);
			save = world.getWorldSave();
		}
		try (var world = save.open()) {
			world.getConnection().waitForChunksRender();
			context.waitFor(mc -> {
				for (var entity : mc.level.entitiesForRendering()) {
					if (entity instanceof DryWindSpirit spirit && spirit.getUUID().equals(before.helper())
							&& spirit.helperTint() == (0xff000000 | lastMaster.color)) return true;
				}
				return false;
			}, 120);
			if (!before.equals(ids(world, last, lastMaster))) {
				throw new AssertionError("Reopening the world must keep the same active master and helper");
			}
		}
	}

	private static BlockPos arena(int index) {
		return new BlockPos(8 + index * 32, ARENA_Y, 8);
	}

	private static EncounterIds ids(TestSingleplayerContext world, BlockPos center, ShrineMasters master) {
		return world.getServer().computeOnServer(server -> {
			var level = world.getConnection().getServerPlayer().level();
			var owner = boss(level, center);
			var helpers = level.getEntitiesOfClass(DryWindSpirit.class, new AABB(center).inflate(10),
				spirit -> spirit.summoned() && spirit.isAlive() && spirit.helperRole() == master);
			if (helpers.size() != 1 || !owner.secondPhase()) throw new AssertionError("One helper persists in the active second phase");
			return new EncounterIds(owner.getUUID(), helpers.getFirst().getUUID());
		});
	}

	private static void record(ClientGameTestContext context, TestSingleplayerContext world, BlockPos center,
			ShrineMasters master) {
		world.getServer().runOnServer(server -> {
			var player = world.getConnection().getServerPlayer();
			var level = player.level();
			level.getGameRules().set(GameRules.SPAWN_MOBS, false, server);
			level.getGameRules().set(GameRules.ADVANCE_TIME, false, server);
			for (int x = -11; x <= 11; x++) {
				for (int z = -11; z <= 11; z++) {
					var tile = Math.abs(x) == 10 || Math.abs(z) == 10 ? Blocks.CHISELED_STONE_BRICKS
						: (x + z) % 2 == 0 ? Blocks.POLISHED_DEEPSLATE : Blocks.DEEPSLATE_TILES;
					level.setBlockAndUpdate(center.offset(x, -1, z), tile.defaultBlockState());
				}
			}
			var vault = center.offset(7, 0, 7);
			level.setBlockAndUpdate(vault, Blocks.CHEST.defaultBlockState());
			ShrineTrials.placeDemoSite(level, center, center, vault, master.id());
			DryWindClientGameTest.equip(player);
			player.getAttribute(Attributes.MAX_HEALTH).setBaseValue(160);
			player.setHealth(player.getMaxHealth());
			var start = Vec3.atBottomCenterOf(center.north(3));
			player.teleportTo(level, start.x, start.y, start.z, Set.of(), 0, 0, true);
		});
		world.getConnection().waitForChunksRender();
		context.waitFor(mc -> {
			for (var entity : mc.level.entitiesForRendering()) {
				if (entity instanceof DryWindSpirit spirit && !spirit.summoned() && spirit.masterId().equals(master.id())) return true;
			}
			return false;
		}, 100);
		world.getServer().runOnServer(server -> {
			var level = world.getConnection().getServerPlayer().level();
			boss(level, center).setHealth(149);
		});
		String prefix = "0911_" + master.id().getPath();
		boolean needsTechnique = switch (master) {
			case WINDFALL, STORM_PETREL, EARTH_RUMBLE, IRON_HEART, SNAKE_TONGUE -> true;
			default -> false;
		};
		boolean needsBeam = master == ShrineMasters.LODESTAR;
		boolean capturedHelper = false;
		boolean capturedArt = false;
		boolean capturedTechnique = !needsTechnique;
		boolean capturedBeam = !needsBeam;
		for (int step = 0; step < 360 && (!capturedHelper || !capturedArt || !capturedTechnique || !capturedBeam); step++) {
			boolean breakShield = master == ShrineMasters.IRON_HEART && capturedHelper && capturedArt && !capturedTechnique;
			var shot = world.getServer().computeOnServer(server -> {
				var player = world.getConnection().getServerPlayer();
				var level = player.level();
				var boss = boss(level, center);
				if (player.getHealth() < 65) player.setHealth(player.getMaxHealth());
				if (!ShrineTrials.inArena(player, boss.getAttachedOrThrow(ShrineTrials.BOSS))) {
					player.snapTo(Vec3.atBottomCenterOf(center.north(3)));
					player.setDeltaMovement(Vec3.ZERO);
				}
				if (breakShield && boss.helperTransferRemaining() > 0) {
					var shield = boss.relicHelper(level);
					if (shield != null) shield.hurtServer(level, level.damageSources().playerAttack(player), 40);
				}
				var helpers = level.getEntitiesOfClass(DryWindSpirit.class, new AABB(center).inflate(10),
					spirit -> spirit.summoned() && spirit.isAlive() && spirit.helperRole() == master
						&& spirit.phase() != DryWindSpirit.Phase.EMERGE && spirit.distanceToSqr(player) > 1.5);
				var points = boss.artifactPoints();
				Vec3 art = points.isEmpty() ? null : points.get(points.size() / 2);
				Vec3 companion = helpers.isEmpty() ? null : helpers.getFirst().position().add(0, .7, 0);
				Vec3 technique = null;
				if (master == ShrineMasters.SNAKE_TONGUE) {
					var snakes = level.getEntitiesOfClass(ShrineSnake.class, new AABB(center).inflate(10),
						snake -> snake.isAlive() && snake.belongsTo(boss));
					var eye = player.getEyePosition();
					var toOwner = boss.getEyePosition().subtract(eye).normalize();
					technique = snakes.stream().map(snake -> snake.position().add(0, .25, 0))
						.max(Comparator.comparingDouble(point -> point.subtract(eye).normalize().cross(toOwner).lengthSqr()))
						.orElse(null);
				} else if (needsTechnique && boss.phase() == DryWindSpirit.Phase.TECHNIQUE) {
					technique = boss.techniqueOrigin();
					if (master == ShrineMasters.EARTH_RUMBLE || master == ShrineMasters.IRON_HEART) {
						technique = technique.add(boss.techniqueDirection().scale(2));
					}
				}
				Vec3 beam = helpers.stream().filter(spirit -> spirit.phase() == DryWindSpirit.Phase.CHANNEL).findFirst()
					.map(spirit -> spirit.position().lerp(boss.position(), .5).add(0, .8, 0)).orElse(null);
				return new Frame(art, companion, boss.position().add(0, 1, 0), technique, beam);
			});
			if (!capturedTechnique && shot.technique() != null) {
				if (master == ShrineMasters.SNAKE_TONGUE) {
					foregroundScreenshot(context, shot.technique(), prefix + "_technique");
				} else {
					DryWindClientGameTest.lookAt(context, shot.technique(), true);
					context.waitTicks(4);
					context.takeScreenshot(TestScreenshotOptions.of(prefix + "_technique").withSize(1600, 900));
					if (master == ShrineMasters.EARTH_RUMBLE) {
						context.waitTicks(16);
						context.takeScreenshot(TestScreenshotOptions.of(prefix + "_thrust").withSize(1600, 900));
					}
				}
				capturedTechnique = true;
			}
			if (!capturedBeam && shot.beam() != null) {
				foregroundScreenshot(context, shot.beam(), prefix + "_healing");
				capturedBeam = true;
			}
			if (!capturedArt && shot.art() != null) {
				DryWindClientGameTest.lookAt(context, shot.art().lerp(shot.boss(), .34), true);
				context.waitTicks(4);
				context.takeScreenshot(TestScreenshotOptions.of(prefix + "_art").withSize(1600, 900));
				capturedArt = true;
			}
			if (!capturedHelper && shot.helper() != null) {
				foregroundScreenshot(context, shot.helper().lerp(shot.boss(), .12), prefix + "_helper");
				capturedHelper = true;
			}
			context.waitTicks(2);
		}
		if (!capturedHelper || !capturedArt || !capturedTechnique || !capturedBeam) {
			throw new AssertionError(master + " helper captured=" + capturedHelper + ", art captured=" + capturedArt
				+ ", technique captured=" + capturedTechnique + ", beam captured=" + capturedBeam);
		}
	}

	private static void foregroundScreenshot(ClientGameTestContext context, Vec3 point, String name) {
		context.runOnClient(mc -> mc.options.setCameraType(CameraType.FIRST_PERSON));
		try {
			DryWindClientGameTest.lookAt(context, point, true);
			context.waitTicks(2);
			context.takeScreenshot(TestScreenshotOptions.of(name).withSize(1600, 900));
		} finally {
			context.runOnClient(mc -> mc.options.setCameraType(CameraType.THIRD_PERSON_BACK));
		}
	}

	private static DryWindSpirit boss(ServerLevel level, BlockPos center) {
		var attempt = ShrineTrialData.get(level).attempt(new ShrineTrialData.Site(level, center)).orElseThrow();
		return (DryWindSpirit) level.getEntity(attempt.boss());
	}

	private record Frame(Vec3 art, Vec3 helper, Vec3 boss, Vec3 technique, Vec3 beam) {}

	private record EncounterIds(UUID boss, UUID helper) {}
}
