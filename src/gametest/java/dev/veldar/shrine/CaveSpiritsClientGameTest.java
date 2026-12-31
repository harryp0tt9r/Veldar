package dev.veldar.shrine;

import java.util.List;
import java.util.Set;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.client.gametest.v1.screenshot.TestScreenshotOptions;
import net.fabricmc.fabric.api.client.gametest.v1.world.TestWorldSave;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.Vec3;

@SuppressWarnings("UnstableApiUsage")
public final class CaveSpiritsClientGameTest implements FabricClientGameTest {
	private static final List<ShrineMasters> MASTERS = List.of(
		ShrineMasters.GREAT_SERPENT, ShrineMasters.EARTH_RUMBLE, ShrineMasters.NIGHT_HAG);
	private static final BlockPos HUB = new BlockPos(0, 64, 0);

	@Override
	public void runTest(ClientGameTestContext context) {
		TestWorldSave save;
		try (var world = context.worldBuilder().adjustSettings(settings -> {
			settings.setName("Veldar 0.9.6 — Стенд духов пещер");
			settings.setDifficulty(Difficulty.NORMAL);
			settings.setGameMode(WorldCreationUiState.SelectedGameMode.SURVIVAL);
			settings.setAllowCommands(true);
		}).create()) {
			world.getConnection().waitForChunksDownload();
			world.getServer().runOnServer(server -> setup(world.getConnection().getServerPlayer()));
			save = world.getWorldSave();
		}
		DryWindClientGameTest.export(save, "Veldar-096-Cave-Stand");
		try (var world = save.open()) {
			world.getConnection().waitForChunksDownload();
			int fov = context.computeOnClient(mc -> mc.options.fov().get());
			context.getInput().pressKey(options -> options.keyToggleGui);
			try {
				context.runOnClient(mc -> mc.options.fov().set(56));
				for (int index = 0; index < MASTERS.size(); index++) {
					portraits(context, world, MASTERS.get(index), room(index));
				}
			} finally {
				context.runOnClient(mc -> mc.options.fov().set(fov));
				context.getInput().pressKey(options -> options.keyToggleGui);
			}
			for (int index = 0; index < MASTERS.size(); index++) {
				encounter(context, world, MASTERS.get(index), room(index));
			}
		}
	}

	private static void setup(ServerPlayer player) {
		ServerLevel level = player.level();
		level.getGameRules().set(GameRules.SPAWN_MOBS, false, level.getServer());
		level.getGameRules().set(GameRules.RESPAWN_RADIUS, 0, level.getServer());
		level.getGameRules().set(GameRules.KEEP_INVENTORY, true, level.getServer());
		for (int x = -44; x <= 44; x++) {
			for (int z = -2; z <= 2; z++) {
				level.setBlockAndUpdate(HUB.offset(x, -1, z), Blocks.POLISHED_DEEPSLATE.defaultBlockState());
			}
		}
		for (int x = -44; x <= 44; x++) {
			if (x != 0) level.setBlockAndUpdate(HUB.offset(x, 0, 2), Blocks.DEEPSLATE_TILE_WALL.defaultBlockState());
			if (Math.abs(x) % 40 > 1 && Math.abs(x) % 40 < 39) {
				level.setBlockAndUpdate(HUB.offset(x, 0, -2), Blocks.DEEPSLATE_TILE_WALL.defaultBlockState());
			}
		}
		for (int index = 0; index < MASTERS.size(); index++) {
			buildRoom(level, room(index), MASTERS.get(index));
		}
		level.getServer().getCommands().performPrefixedCommand(level.getServer().createCommandSourceStack(),
			"setworldspawn 0 64 0 180 0");
		DryWindClientGameTest.equip(player);
		DryWindClientGameTest.placeSupplyChest(level, HUB.south(2));
		move(player, HUB);
	}

	private static void buildRoom(ServerLevel level, BlockPos center, ShrineMasters master) {
		var accent = switch (master) {
			case GREAT_SERPENT -> Blocks.MOSSY_COBBLESTONE;
			case EARTH_RUMBLE -> Blocks.POLISHED_TUFF;
			case NIGHT_HAG -> Blocks.MUD_BRICKS;
			default -> throw new IllegalArgumentException(master.name());
		};
		for (int x = -7; x <= 7; x++) {
			for (int z = -7; z <= 7; z++) {
				boolean wall = z == -7 || Math.abs(x) == 7;
				level.setBlockAndUpdate(center.offset(x, -1, z), accent.defaultBlockState());
				for (int y = 0; y <= 3; y++) {
					var block = wall || y == 3 ? Blocks.DEEPSLATE_TILES : Blocks.AIR;
					level.setBlockAndUpdate(center.offset(x, y, z), block.defaultBlockState());
				}
			}
		}
		for (int z = 8; z <= 43; z++) {
			level.setBlockAndUpdate(center.offset(-1, 0, z), Blocks.DEEPSLATE_TILE_WALL.defaultBlockState());
			level.setBlockAndUpdate(center.offset(1, 0, z), Blocks.DEEPSLATE_TILE_WALL.defaultBlockState());
			for (int x = -1; x <= 1; x++) {
				level.setBlockAndUpdate(center.offset(x, -1, z), accent.defaultBlockState());
				for (int y = 0; y < 3; y++) {
					if (x == 0 || y > 0) level.setBlockAndUpdate(center.offset(x, y, z), Blocks.AIR.defaultBlockState());
				}
				if (z <= 17) level.setBlockAndUpdate(center.offset(x, 2, z), Blocks.DEEPSLATE_TILES.defaultBlockState());
			}
		}
		for (int side : new int[]{-1, 1}) {
			level.setBlockAndUpdate(center.offset(side * 4, 0, -4), Blocks.CHISELED_DEEPSLATE.defaultBlockState());
			level.setBlockAndUpdate(center.offset(side * 4, 1, -4), Blocks.SOUL_LANTERN.defaultBlockState());
			level.setBlockAndUpdate(center.offset(side * 5, 0, 2), accent.defaultBlockState());
			level.setBlockAndUpdate(center.offset(side * 5, 0, 3), accent.defaultBlockState());
		}
		BlockPos chest = center.offset(5, 0, -5);
		level.setBlockAndUpdate(chest, Blocks.CHEST.defaultBlockState());
		ShrineTrials.placeDemoSite(level, center.north(), center, chest, master.id());
	}

	private static void encounter(ClientGameTestContext context, TestSingleplayerContext world, ShrineMasters master,
			BlockPos center) {
		world.getServer().runOnServer(server -> {
			var player = world.getConnection().getServerPlayer();
			player.setHealth(player.getMaxHealth());
			move(player, center.south(6));
			player.setGameMode(GameType.SURVIVAL);
		});
		world.getConnection().waitForChunksRender();
		context.waitFor(mc -> {
			for (var entity : mc.level.entitiesForRendering()) {
				if (entity instanceof DryWindSpirit spirit && spirit.masterId().equals(master.id())
						&& spirit.phase() == DryWindSpirit.Phase.WINDUP && !spirit.isInvisible()) return true;
			}
			return false;
		}, 200);
		var boss = world.getServer().computeOnServer(server -> {
			var player = world.getConnection().getServerPlayer();
			var bosses = player.level().getEntities(DryWindSpirit.TYPE,
				spirit -> spirit.isAlive() && spirit.masterId().equals(master.id()));
			if (bosses.size() != 1) throw new AssertionError("Expected one stand encounter for " + master.id());
			return bosses.getFirst();
		});
		if (master == ShrineMasters.EARTH_RUMBLE) {
			world.getServer().runOnServer(server -> boss.setHealth(145));
			context.waitFor(mc -> mc.level.getEntity(boss.getId()) instanceof DryWindSpirit spirit
				&& spirit.phase() == DryWindSpirit.Phase.WINDUP
				&& spirit.phaseDuration() == CaveMasterAttacks.RIDGE_WINDUP_TICKS, 220);
			world.getServer().runOnServer(server -> moveToFlank(world.getConnection().getServerPlayer(), boss, 4.1, 3.4));
			context.waitFor(mc -> mc.level.getEntity(boss.getId()) instanceof DryWindSpirit spirit
				&& spirit.secondPhase() && spirit.phase() == DryWindSpirit.Phase.STRIKE
				&& spirit.phaseDuration() == CaveMasterAttacks.RIDGE_STRIKE_TICKS
				&& mc.level.getGameTime() - spirit.phaseStarted() >= 12, 100);
			context.takeScreenshot(TestScreenshotOptions.of("099_earth_rumble_ridge").withSize(1600, 900));
		}
		if (master == ShrineMasters.GREAT_SERPENT) {
			world.getServer().runOnServer(server -> {
				var player = world.getConnection().getServerPlayer();
				move(player, center.south(4));
				boss.setHealth(145);
			});
			context.waitFor(mc -> mc.level.getEntity(boss.getId()) instanceof DryWindSpirit spirit
				&& spirit.secondPhase() && spirit.phase() == DryWindSpirit.Phase.WINDUP
				&& spirit.phaseDuration() == CaveMasterAttacks.windupTicks(master), 200);
			world.getServer().runOnServer(server -> moveToFlank(world.getConnection().getServerPlayer(), boss, 0, 2.45));
			context.waitFor(mc -> mc.level.getEntity(boss.getId()) instanceof DryWindSpirit spirit
				&& spirit.phase() == DryWindSpirit.Phase.STRIKE
				&& spirit.phaseDuration() == CaveMasterAttacks.SIDE_STRIKE_TICKS, 120);
			context.takeScreenshot(TestScreenshotOptions.of("099_great_serpent_side").withSize(1600, 900));
		}
		world.getServer().runOnServer(server -> world.getConnection().getServerPlayer().setGameMode(GameType.CREATIVE));
	}

	private static void moveToFlank(ServerPlayer player, DryWindSpirit boss, double forwardDistance, double sideDistance) {
		var direction = boss.forward();
		var side = new Vec3(-direction.z, 0, direction.x);
		var point = boss.position().add(direction.scale(forwardDistance)).add(side.scale(sideDistance));
		var toward = boss.position().add(direction.scale(forwardDistance * .55)).subtract(point);
		float yaw = (float) Math.toDegrees(Math.atan2(toward.z, toward.x)) - 90F;
		player.teleportTo(player.level(), point.x, point.y, point.z, Set.of(), yaw, 14, true);
	}

	private static void portraits(ClientGameTestContext context, TestSingleplayerContext world, ShrineMasters master,
			BlockPos center) {
		var exhibit = world.getServer().computeOnServer(server -> {
			ServerPlayer player = world.getConnection().getServerPlayer();
			player.setGameMode(GameType.CREATIVE);
			move(player, center.south(4));
			var spirit = DryWindSpirit.TYPE.create(player.level(), EntitySpawnReason.EVENT);
			if (spirit == null) throw new AssertionError("Could not create " + master.id());
			spirit.configure(master, false);
			spirit.setNoAi(true);
			spirit.snapTo(center.getX() + .5, center.getY(), center.getZ() + .5, -12, 0);
			spirit.setYBodyRot(-12);
			spirit.setYHeadRot(-12);
			if (!player.level().addFreshEntity(spirit)) throw new AssertionError("Could not place " + master.id());
			return spirit;
		});
		world.getConnection().waitForChunksRender();
		context.waitFor(mc -> mc.player.blockPosition().equals(center.south(4))
			&& mc.level.getEntity(exhibit.getId()) instanceof DryWindSpirit, 120);
		context.getInput().lookAt(180, 8);
		capture(context, world, exhibit, "idle", DryWindSpirit.Phase.PURSUE, false, 0, 40);
		capture(context, world, exhibit, "emerge", DryWindSpirit.Phase.EMERGE, false, 23, 32);
		capture(context, world, exhibit, "windup", DryWindSpirit.Phase.WINDUP, false, 20, 32);
		capture(context, world, exhibit, "strike", DryWindSpirit.Phase.STRIKE, false, 1, 20);
		capture(context, world, exhibit, "recover", DryWindSpirit.Phase.RECOVER, false, 5, 30);
		int secondBeat = switch (master) {
			case GREAT_SERPENT -> 21;
			case EARTH_RUMBLE -> 14;
			case NIGHT_HAG -> 12;
			default -> throw new IllegalArgumentException(master.name());
		};
		capture(context, world, exhibit, "phase_2", DryWindSpirit.Phase.STRIKE, true, secondBeat, 50);
		world.getServer().runOnServer(server -> exhibit.discard());
	}

	private static void capture(ClientGameTestContext context, TestSingleplayerContext world, DryWindSpirit exhibit,
			String frame, DryWindSpirit.Phase phase, boolean second, int offset, int duration) {
		world.getServer().runOnServer(server -> {
			exhibit.secondPhase(second);
			exhibit.phase(phase, exhibit.level().getGameTime() - offset, duration);
		});
		context.waitFor(mc -> mc.level.getEntity(exhibit.getId()) instanceof DryWindSpirit spirit
			&& spirit.phase() == phase && spirit.secondPhase() == second, 60);
		context.takeScreenshot(TestScreenshotOptions.of("096_" + exhibit.masterId().getPath() + "_" + frame).withSize(1600, 900));
	}

	private static BlockPos room(int index) {
		return HUB.offset((index - 1) * 40, 0, -44);
	}

	private static void move(ServerPlayer player, BlockPos to) {
		player.teleportTo(player.level(), to.getX() + .5, to.getY(), to.getZ() + .5, Set.of(), 180, 0, true);
	}
}
