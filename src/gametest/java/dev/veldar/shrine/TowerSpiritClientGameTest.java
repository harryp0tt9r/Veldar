package dev.veldar.shrine;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import dev.veldar.Veldar;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.client.gametest.v1.world.TestWorldSave;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;

@SuppressWarnings("UnstableApiUsage")
public final class TowerSpiritClientGameTest implements FabricClientGameTest {
	private static final String SEED = "716403";
	private static final Tower IRON = new Tower("iron_heart", "Железное Сердце", at(2384, 24, 2719), Rotation.COUNTERCLOCKWISE_90);
	private static final Tower STAR = new Tower("starfall", "Звездопад", at(-624, 25, 2464), Rotation.NONE);
	private static final BlockPos ENTRANCE = at(2, 45, 51);
	private static final BlockPos APPROACH = at(50, 71, 34);
	private static final BlockPos BOSS = at(50, 71, 42);
	private static final BlockPos LEVER = at(48, 32, 94);
	private static final BlockPos PORT = at(36, 29, 94);
	private static final BlockPos CHEST = at(46, 4, 192);
	private static final List<BlockPos> STAIRS = List.of(
		at(52, 71, 34), at(52, 71, 47), at(51, 71, 47), at(51, 71, 48), at(47, 71, 48),
		at(47, 66, 39), at(53, 61, 39), at(53, 56, 45), at(47, 51, 45), at(47, 46, 39),
		at(53, 41, 39), at(53, 36, 45), at(47, 31, 45), at(47, 31, 61), at(48, 31, 61),
		at(48, 31, 62), at(50, 31, 62), at(50, 31, 64), at(66, 31, 64),
		at(66, 31, 82), at(63, 31, 82), at(63, 31, 83), at(61, 31, 83),
		at(61, 31, 87), at(60, 31, 87), at(60, 31, 89), at(52, 31, 89),
		at(52, 31, 90), at(47, 31, 90), at(47, 31, 94));
	private static final List<BlockPos> GALLERY = List.of(
		at(45, 31, 94), at(45, 4, 153), at(40, 4, 153), at(40, 4, 154),
		at(39, 4, 154), at(39, 4, 188), at(46, 5, 188), at(46, 5, 190));

	@Override
	public void runTest(ClientGameTestContext context) {
		String remote = System.getProperty("veldar.towers.live", "");
		if (!remote.isBlank()) {
			runPair(context, remote, Boolean.getBoolean("veldar.towers.starfall") ? STAR : IRON);
			return;
		}
		portraits(context);
		AssertionError failure = null;
		for (Tower tower : List.of(IRON, STAR)) {
			try {
				testTower(context, tower);
			} catch (AssertionError error) {
				if (failure == null) failure = new AssertionError("Natural tower checks failed");
				failure.addSuppressed(error);
				Veldar.LOGGER.error("Tower scenario failed for " + tower.id(), error);
			}
		}
		if (failure != null) throw failure;
	}

	private static void portraits(ClientGameTestContext context) {
		try (var world = context.worldBuilder().adjustSettings(settings -> {
			settings.setName("Veldar 0.9.7 — модели духов башни");
			settings.setSeed(SEED);
			settings.setDifficulty(Difficulty.NORMAL);
		}).create()) {
			world.getConnection().waitForChunksDownload();
			BlockPos center = world.getServer().computeOnServer(server -> {
				var player = world.getConnection().getServerPlayer();
				var level = player.level();
				BlockPos floor = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, player.blockPosition()).above(4);
				for (int x = -6; x <= 6; x++) {
					for (int z = -3; z <= 6; z++) {
						level.setBlockAndUpdate(floor.offset(x, -1, z), Blocks.POLISHED_DEEPSLATE.defaultBlockState());
						if (z == -3) {
							for (int y = 0; y < 5; y++) level.setBlockAndUpdate(floor.offset(x, y, z), Blocks.DEEPSLATE_TILES.defaultBlockState());
							if (x % 4 == 2 || x % 4 == -2) level.setBlockAndUpdate(floor.offset(x, 1, z + 1), Blocks.SOUL_LANTERN.defaultBlockState());
						}
					}
				}
				player.setGameMode(GameType.CREATIVE);
				player.teleportTo(level, floor.getX() + .5, floor.getY(), floor.getZ() + 4.5, Set.of(), 180, 0, true);
				level.getGameRules().set(GameRules.SPAWN_MOBS, false, server);
				return floor;
			});
			world.getConnection().waitForChunksRender();
			int fov = context.computeOnClient(mc -> mc.options.fov().get());
			context.runOnClient(mc -> mc.options.fov().set(56));
			context.getInput().pressKey(options -> options.keyToggleGui);
			try {
				for (Tower tower : List.of(IRON, STAR)) capturePortraits(context, world, center, tower);
			} finally {
				context.runOnClient(mc -> mc.options.fov().set(fov));
				context.getInput().pressKey(options -> options.keyToggleGui);
			}
		}
	}

	private static void capturePortraits(ClientGameTestContext context, TestSingleplayerContext world, BlockPos center, Tower tower) {
		var boss = world.getServer().computeOnServer(server -> {
			var level = world.getConnection().getServerPlayer().level();
			var spirit = DryWindSpirit.TYPE.create(level, EntitySpawnReason.EVENT);
			check(spirit != null, "Can construct an exhibit spirit");
			spirit.configure(ShrineMasters.byId(tower.master()), false);
			spirit.setNoAi(true);
			spirit.setNoGravity(true);
			spirit.snapTo(center.getX() + .5, center.getY(), center.getZ() + .5, -24, 0);
			spirit.setYBodyRot(-24);
			spirit.setYHeadRot(-24);
			check(level.addFreshEntity(spirit), "Can place exhibit spirit");
			return spirit;
		});
		context.waitFor(mc -> spirit(mc.level.entitiesForRendering(), tower) != null, 60);
		context.getInput().lookAt(180, 6);
		for (var pose : List.of(new Pose(DryWindSpirit.Phase.EMERGE, .70, false, "emerge"),
			new Pose(DryWindSpirit.Phase.WINDUP, .85, false, "brace"),
			new Pose(DryWindSpirit.Phase.WINDUP, .85, true, "second_windup"),
			new Pose(DryWindSpirit.Phase.STRIKE, 0, true, "strike"),
			new Pose(DryWindSpirit.Phase.RECOVER, .65, true, "recover"))) {
			double lift = tower == STAR && pose.phase() == DryWindSpirit.Phase.STRIKE ? 1.65 : 0;
			int duration = pose.phase() == DryWindSpirit.Phase.STRIKE ? (tower == STAR ? 29 : 16) : 1000;
			context.getInput().lookAt(180, lift > 0 ? -12 : 7);
			world.getServer().runOnServer(server -> {
				boss.secondPhase(pose.secondPhase());
				boss.setPos(center.getX() + .5, center.getY() + lift, center.getZ() + .5);
				boss.phase(pose.phase(), boss.level().getGameTime() - (int) (pose.progress() * duration), duration);
			});
			context.waitFor(mc -> mc.level.getEntity(boss.getId()) instanceof DryWindSpirit spirit
				&& spirit.phase() == pose.phase() && spirit.secondPhase() == pose.secondPhase(), 60);
			context.waitTicks(4);
			context.takeScreenshot(tower.id() + "_portrait_" + pose.name());
		}
		world.getServer().runOnServer(server -> boss.discard());
	}

	private static void testTower(ClientGameTestContext context, Tower tower) {
		TestWorldSave save;
		try (var world = context.worldBuilder().adjustSettings(settings -> {
			settings.setName("Veldar 0.9.7 — " + tower.name());
			settings.setSeed(SEED);
			settings.setWorldType(settings.getNormalPresetList().stream()
				.filter(entry -> entry.preset() != null && entry.preset().is(WorldPresets.NORMAL)).findFirst().orElseThrow());
			settings.setGenerateStructures(true);
			settings.setDifficulty(Difficulty.NORMAL);
			settings.setGameMode(WorldCreationUiState.SelectedGameMode.SURVIVAL);
		}).create()) {
			world.getConnection().waitForChunksDownload();
			world.getServer().runOnServer(server -> setup(world.getConnection().getServerPlayer(), tower));
			world.getConnection().waitForChunksRender();
			save = world.getWorldSave();
		}
		export(save, tower);
		Encounter beforeRestart;
		try (var world = save.open()) {
			world.getConnection().waitForChunksRender();
			context.getInput().lookAt(tower.position(at(20, 54, 46)));
			context.takeScreenshot(tower.id() + "_tower");
			world.getServer().runOnServer(server -> move(world.getConnection().getServerPlayer(), tower.position(at(52, 71, 34))));
			world.getConnection().waitForChunksRender();
			walk(context, tower, List.of(APPROACH, at(50, 71, 38)));
			context.waitFor(mc -> spirit(mc.level.entitiesForRendering(), tower) != null, 120);
			capturePhase(context, tower, DryWindSpirit.Phase.WINDUP, "_windup");
			if (Boolean.getBoolean("veldar.towers.solo")) {
				fight(context, tower, true);
			} else {
				world.getServer().runOnServer(server -> {
					var player = world.getConnection().getServerPlayer();
					var boss = spirit(player.level().getEntities(DryWindSpirit.TYPE, DryWindSpirit::isAlive), tower);
					check(boss != null, "Natural tower spawned its assigned spirit");
					boss.setHealth(boss.getMaxHealth() / 2);
				});
			}
			context.waitFor(mc -> {
				var boss = spirit(mc.level.entitiesForRendering(), tower);
				return boss != null && boss.secondPhase();
			}, 240);
			context.takeScreenshot(tower.id() + "_phase_two");
			beforeRestart = encounter(world, tower);
		}
		try (var world = save.open()) {
			world.getConnection().waitForChunksRender();
			context.waitFor(mc -> spirit(mc.level.entitiesForRendering(), tower) != null, 120);
			check(beforeRestart.equals(encounter(world, tower)), "Second phase, health and unique identity survive restart");
			if (Boolean.getBoolean("veldar.towers.solo")) {
				fight(context, tower, false);
			} else {
				world.getServer().runOnServer(server -> finishControlledEncounter(world.getConnection().getServerPlayer(), tower));
			}
			context.waitFor(mc -> spirit(mc.level.entitiesForRendering(), tower) == null, 100);
			walk(context, tower, List.of(APPROACH));
			walk(context, tower, STAIRS);
			useBlock(context, tower.position(LEVER));
			context.waitFor(mc -> mc.level.getBlockState(tower.position(LEVER))
				.getOptionalValue(BlockStateProperties.POWERED).orElse(false), 80);
			context.waitFor(mc -> mc.level.getBlockState(tower.position(PORT)).is(Blocks.REDSTONE_BLOCK), 100);
			context.waitTicks(45);
			context.takeScreenshot(tower.id() + "_shutter");
			walk(context, tower, GALLERY);
			openReward(context, tower);
			walk(context, tower, new ArrayList<>(GALLERY.reversed()).subList(1, GALLERY.size()));
			walk(context, tower, new ArrayList<>(STAIRS.reversed()).subList(1, STAIRS.size()));
			walk(context, tower, List.of(APPROACH));
		}
		try (var world = save.open()) {
			world.getConnection().waitForChunksDownload();
			world.getServer().runOnServer(server -> {
				var player = world.getConnection().getServerPlayer();
				var level = player.level();
				check(ShrineTrials.completed(level, tower.position(APPROACH).below()), "Victory survives restart");
				check(level.getEntities(DryWindSpirit.TYPE, DryWindSpirit::isAlive).isEmpty(), "Defeated tower has no respawn");
			});
		}
	}

	private static void runPair(ClientGameTestContext context, String address, Tower tower) {
		context.runOnClient(mc -> ConnectScreen.startConnecting(mc.gui.screen(), mc, ServerAddress.parseString(address),
			new ServerData("Veldar 0.9.7", address, ServerData.Type.OTHER), false, null));
		context.waitFor(mc -> mc.player != null && mc.level != null && mc.player.getMainHandItem().is(Items.IRON_SWORD)
			&& Math.abs(mc.player.getY() - tower.position(APPROACH).getY()) < 2, 1800);
		boolean lead = context.computeOnClient(mc -> mc.player.getName().getString().equals("ReviewA"));
		context.waitFor(mc -> mc.getConnection().getOnlinePlayers().size() == 2, 600);
		context.waitFor(mc -> spirit(mc.level.entitiesForRendering(), tower) != null, 600);
		long started = context.computeOnClient(mc -> mc.level.getGameTime());
		if (lead) {
			aimAtSpirit(context, tower);
			context.getInput().pressKey(options -> options.keyToggleGui);
			try {
				context.takeScreenshot(tower.id() + "_pair");
			} finally {
				context.getInput().pressKey(options -> options.keyToggleGui);
			}
		}
		fight(context, tower, false);
		Veldar.LOGGER.info("{} pair survived after {} ticks", tower.id(), context.computeOnClient(mc -> mc.level.getGameTime()) - started);
		if (lead) {
			walk(context, tower, List.of(at(50, 71, 38), APPROACH));
			walk(context, tower, STAIRS);
			useBlock(context, tower.position(LEVER));
			context.waitFor(mc -> mc.level.getBlockState(tower.position(PORT)).is(Blocks.REDSTONE_BLOCK), 100);
			context.waitTicks(45);
			walk(context, tower, GALLERY);
			openReward(context, tower);
		}
		context.runOnClient(mc -> {
			mc.level.disconnect(Component.empty());
			mc.disconnectWithSavingScreen();
		});
		context.waitFor(mc -> mc.level == null);
		context.setScreen(TitleScreen::new);
	}

	private static void fight(ClientGameTestContext context, Tower tower, boolean untilSecondPhase) {
		for (int exchange = 0; exchange < 240; exchange++) {
			check(context.computeOnClient(mc -> mc.player.isAlive()), tower.id() + " player survives");
			var style = context.computeOnClient(mc -> {
				var boss = spirit(mc.level.entitiesForRendering(), tower);
				if (boss == null || (untilSecondPhase && boss.secondPhase())) return null;
				return boss.phase();
			});
			if (style == null) return;
			aimAtSpirit(context, tower);
			if (style == DryWindSpirit.Phase.WINDUP || style == DryWindSpirit.Phase.STRIKE) {
				context.getInput().holdKey(options -> options.keyUse);
				try {
					for (int tick = 0; tick < 16; tick++) {
						boolean attacking = context.computeOnClient(mc -> {
							var boss = spirit(mc.level.entitiesForRendering(), tower);
							return boss != null && (boss.phase() == DryWindSpirit.Phase.WINDUP || boss.phase() == DryWindSpirit.Phase.STRIKE);
						});
						if (!attacking) break;
						aimAtSpirit(context, tower);
						context.waitTicks(3);
					}
				} finally {
					context.getInput().releaseKey(options -> options.keyUse);
				}
				continue;
			}
			if (context.computeOnClient(mc -> !(mc.hitResult instanceof EntityHitResult hit && hit.getEntity() instanceof DryWindSpirit))) {
				context.getInput().holdKeyFor(options -> options.keyUp, 3);
				aimAtSpirit(context, tower);
			}
			context.getInput().pressKey(options -> options.keyAttack);
			context.waitTicks(9);
		}
		throw new AssertionError(tower.id() + " did not end after 240 exchanges");
	}

	private static void aimAtSpirit(ClientGameTestContext context, Tower tower) {
		var point = context.computeOnClient(mc -> {
			var boss = spirit(mc.level.entitiesForRendering(), tower);
			return boss == null ? null : boss.position().add(0, 1.15, 0);
		});
		if (point != null) lookAt(context, point, true);
	}

	private static void setup(ServerPlayer player, Tower tower) {
		var level = player.level();
		BlockPos spawn = tower.position(ENTRANCE);
		level.getGameRules().set(GameRules.SPAWN_MOBS, false, level.getServer());
		level.getGameRules().set(GameRules.RESPAWN_RADIUS, 0, level.getServer());
		level.getServer().getCommands().performPrefixedCommand(level.getServer().createCommandSourceStack(),
			"setworldspawn " + spawn.getX() + " " + spawn.getY() + " " + spawn.getZ() + " 0 0");
		move(player, spawn);
		DryWindClientGameTest.equip(player);
		DryWindClientGameTest.placeSupplyChest(level, tower.position(at(3, 45, 49)));
		var stone = tower.position(APPROACH).below();
		check(!level.getBlockState(stone).is(ShrineTrials.STARTER), "Tower needs no trial button");
		var chest = tower.position(CHEST);
		var chestChunk = level.getChunk(chest.getX() >> 4, chest.getZ() >> 4);
		check(chestChunk.getBlockState(chest).is(Blocks.CHEST), "Natural tower has its authored reward chest at " + chest
			+ ", found " + chestChunk.getBlockState(chest));
		check(ShrineMasters.select(level, stone, tower.position(BOSS)).id().equals(tower.master()), "Tower matches expected seed assignment");
	}

	private static void move(ServerPlayer player, BlockPos pos) {
		player.teleportTo(player.level(), pos.getX() + .5, pos.getY(), pos.getZ() + .5, Set.of(), 0, 0, true);
	}

	private static void capturePhase(ClientGameTestContext context, Tower tower, DryWindSpirit.Phase phase, String suffix) {
		context.waitFor(mc -> {
			var boss = spirit(mc.level.entitiesForRendering(), tower);
			return boss != null && boss.phase() == phase;
		}, 160);
		var position = context.computeOnClient(mc -> spirit(mc.level.entitiesForRendering(), tower).position());
		lookAt(context, position.add(0, 1.15, 0), true);
		context.takeScreenshot(tower.id() + suffix);
	}

	private static Encounter encounter(TestSingleplayerContext world, Tower tower) {
		return world.getServer().computeOnServer(server -> {
			var bosses = world.getConnection().getServerPlayer().level().getEntities(DryWindSpirit.TYPE,
				boss -> boss.isAlive() && boss.masterId().equals(tower.master()));
			check(bosses.size() == 1, "Exactly one matching spirit");
			var boss = bosses.getFirst();
			return new Encounter(boss.getUUID(), boss.getHealth(), boss.secondPhase());
		});
	}

	// Finish with a credited player blow so the route checks exercise the regular victory and reward pipeline.
	private static void finishControlledEncounter(ServerPlayer player, Tower tower) {
		var level = player.level();
		var boss = spirit(level.getEntities(DryWindSpirit.TYPE, DryWindSpirit::isAlive), tower);
		check(boss != null, "Tower spirit is active");
		long now = level.getGameTime();
		boss.phase(DryWindSpirit.Phase.RECOVER, now, 24);
		check(boss.hurtServer(level, player.damageSources().playerAttack(player), boss.getMaxHealth() * 4),
			"Player can finish the recovering tower spirit");
	}

	private static void openReward(ClientGameTestContext context, Tower tower) {
		useBlock(context, tower.position(CHEST));
		context.waitFor(mc -> mc.gui.screen() instanceof ContainerScreen, 60);
		context.takeScreenshot(tower.id() + "_imprint");
		context.runOnClient(mc -> {
			var menu = ((ContainerScreen) mc.gui.screen()).getMenu();
			var slots = menu.slots.stream().limit(27)
				.filter(slot -> tower.master().equals(slot.getItem().get(MasterImprint.MASTER))).toList();
			check(slots.size() == 1 && slots.getFirst().getItem().getCount() == 1, "Chest holds exactly one matching imprint");
			mc.gameMode.handleContainerInput(menu.containerId, slots.getFirst().index, 0, ContainerInput.QUICK_MOVE, mc.player);
		});
		context.waitFor(mc -> mc.player.getInventory().contains(stack -> tower.master().equals(stack.get(MasterImprint.MASTER))), 80);
		context.getInput().pressKey(options -> options.keyInventory);
		useBlock(context, tower.position(CHEST));
		context.waitFor(mc -> mc.gui.screen() instanceof ContainerScreen, 60);
		check(context.computeOnClient(mc -> ((ContainerScreen) mc.gui.screen()).getMenu().slots.stream().limit(27)
			.noneMatch(slot -> slot.hasItem())), "Reopening an emptied chest does not issue another imprint");
		context.getInput().pressKey(options -> options.keyInventory);
	}

	private static void useBlock(ClientGameTestContext context, BlockPos position) {
		Vec3 hitPoint = context.computeOnClient(mc -> mc.level.getBlockState(position)
			.getShape(mc.level, position).bounds().getCenter().add(position.getX(), position.getY(), position.getZ()));
		lookAt(context, hitPoint, true);
		context.waitFor(mc -> mc.hitResult instanceof BlockHitResult hit && hit.getBlockPos().equals(position), 30);
		context.getInput().pressKey(options -> options.keyUse);
	}

	private static void walk(ClientGameTestContext context, Tower tower, List<BlockPos> points) {
		for (BlockPos point : points) {
			Vec3 target = Vec3.atBottomCenterOf(tower.position(point));
			double previous = Double.POSITIVE_INFINITY;
			int attempts = 0;
			int budget = 32 + (int) Math.ceil(context.computeOnClient(mc -> mc.player.position().subtract(target).horizontalDistance()));
			while (context.computeOnClient(mc -> mc.player.position().subtract(target).horizontalDistance()) > .36) {
				if (++attempts > budget) throw new AssertionError(tower.id() + " cannot reach " + point + " from "
					+ context.computeOnClient(mc -> mc.player.position()));
				lookAt(context, target, false);
				double distance = context.computeOnClient(mc -> mc.player.position().subtract(target).horizontalDistance());
				boolean jump = previous - distance < .04 && context.computeOnClient(mc -> mc.player.onGround());
				if (jump) context.getInput().holdKey(options -> options.keyJump);
				try {
					context.getInput().holdKeyFor(options -> options.keyUp, distance > 2 ? 8 : 2);
				} finally {
					if (jump) context.getInput().releaseKey(options -> options.keyJump);
				}
				previous = distance;
			}
			check(context.computeOnClient(mc -> Math.abs(mc.player.getY() - target.y) < 1.45), "Reached the correct tower floor at " + point
				+ ", actual " + context.computeOnClient(mc -> mc.player.position()));
			Veldar.LOGGER.info("{} reached tower waypoint {}", tower.id(), point);
		}
	}

	private static void lookAt(ClientGameTestContext context, Vec3 point, boolean pitch) {
		float[] angles = context.computeOnClient(mc -> {
			Vec3 delta = point.subtract(mc.player.getEyePosition());
			return new float[] {(float) Math.toDegrees(Math.atan2(-delta.x, delta.z)),
				pitch ? (float) Math.toDegrees(Math.atan2(-delta.y, delta.horizontalDistance())) : 7f};
		});
		context.getInput().lookAt(angles[0], angles[1]);
	}

	private static DryWindSpirit spirit(Iterable<? extends net.minecraft.world.entity.Entity> entities, Tower tower) {
		for (var entity : entities) {
			if (entity instanceof DryWindSpirit spirit && spirit.isAlive() && spirit.masterId().equals(tower.master())) return spirit;
		}
		return null;
	}

	private static void export(TestWorldSave save, Tower tower) {
		String destination = System.getenv("VELDAR_097_DEMO");
		if (destination == null) return;
		Path source = save.getSaveDirectory();
		Path output = Path.of(destination).resolve("Veldar-097-" + tower.id());
		try (var paths = Files.walk(source)) {
			for (Path path : paths.toList()) {
				if (path.getFileName().toString().equals("session.lock")) continue;
				Path target = output.resolve(source.relativize(path));
				if (Files.isDirectory(path)) Files.createDirectories(target);
				else Files.copy(path, target);
			}
		} catch (IOException error) {
			throw new UncheckedIOException(error);
		}
	}

	private static BlockPos at(int x, int y, int z) {
		return new BlockPos(x, y, z);
	}

	private static void check(boolean condition, String reason) {
		if (!condition) throw new AssertionError(reason);
	}

	private record Tower(String id, String name, BlockPos origin, Rotation rotation) {
		BlockPos position(BlockPos local) {
			return origin.offset(local.rotate(rotation));
		}

		Identifier master() {
			return Veldar.id(id);
		}
	}

	private record Pose(DryWindSpirit.Phase phase, double progress, boolean secondPhase, String name) {
	}

	private record Encounter(java.util.UUID uuid, float health, boolean secondPhase) {
	}
}
