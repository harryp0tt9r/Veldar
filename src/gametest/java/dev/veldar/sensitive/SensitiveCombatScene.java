package dev.veldar.sensitive;

import java.nio.file.Files;
import java.util.function.BiPredicate;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.client.gametest.v1.screenshot.TestScreenshotOptions;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.Marker;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.Vec3;

@SuppressWarnings("UnstableApiUsage")
abstract class SensitiveCombatScene implements FabricClientGameTest {
	private static final int GALLERY_FOV = 37;

	@Override
	public void runTest(ClientGameTestContext context) {
		try (var world = context.worldBuilder().create()) {
			world.getConnection().waitForChunksRender();
			var origin = makeScene(world);
			world.getConnection().waitForChunksRender();
			int fov = context.computeOnClient(mc -> mc.options.fov().get());
			var cameraType = context.computeOnClient(mc -> mc.options.getCameraType());
			context.getInput().pressKey(InputConstants.KEY_F1);
			try {
				encounter(context, world, origin, "original", 0, 0);
				encounter(context, world, origin, "tainted", 1, 4);
				encounter(context, world, origin, "warped", 2, 7);
			} finally {
				context.getInput().pressKey(InputConstants.KEY_F1);
				context.runOnClient(mc -> {
					mc.setCameraEntity(mc.player);
					mc.options.setCameraType(cameraType);
					mc.options.fov().set(fov);
				});
			}
		}
	}

	private static Vec3 makeScene(TestSingleplayerContext world) {
		return world.getServer().computeOnServer(server -> {
			var player = world.getConnection().getServerPlayer();
			var level = player.level();
			var origin = player.blockPosition().above(26);
			server.setDifficulty(Difficulty.NORMAL, true);
			server.getGameRules().set(GameRules.SPAWN_MOBS, false, server);
			var source = server.createCommandSourceStack().withSuppressedOutput();
			server.getCommands().performPrefixedCommand(source, "time set 6000");
			server.getCommands().performPrefixedCommand(source, "weather clear");
			for (var pos : BlockPos.betweenClosed(origin.offset(-8, -1, -7), origin.offset(9, -1, 13))) {
				level.setBlockAndUpdate(pos, Blocks.SMOOTH_STONE.defaultBlockState());
			}
			for (var pos : BlockPos.betweenClosed(origin.offset(-8, 0, -7), origin.offset(-8, 4, 13))) {
				level.setBlockAndUpdate(pos, Blocks.STONE_BRICKS.defaultBlockState());
			}
			for (var pos : BlockPos.betweenClosed(origin.offset(-7, 0, -7), origin.offset(9, 4, -7))) {
				level.setBlockAndUpdate(pos, Blocks.STONE_BRICKS.defaultBlockState());
			}
			player.setGameMode(GameType.SPECTATOR);
			var feet = Vec3.atBottomCenterOf(origin.south(8));
			player.teleportTo(feet.x, feet.y, feet.z);
			return Vec3.atBottomCenterOf(origin);
		});
	}

	static void await(ClientGameTestContext context, int id, String phase, int ticks,
			BiPredicate<Minecraft, SensitiveMob> ready) {
		try {
			context.waitFor(mc -> mc.level.getEntity(id) instanceof SensitiveMob mob && ready.test(mc, mob), ticks);
		} catch (AssertionError timeout) {
			throw new AssertionError("did not receive " + phase, timeout);
		}
	}

	static void phaseShot(ClientGameTestContext context, TestSingleplayerContext world, String name, Runnable aim) {
		// Screenshot readback can advance test ticks, so hold the server and client during capture.
		world.getServer().runOnServer(server -> server.tickRateManager().setFrozen(true));
		try {
			context.waitFor(mc -> mc.level.tickRateManager().isFrozen(), 20);
			aim.run();
			shot(context, name);
		} finally {
			context.runOnClient(mc -> mc.setCameraEntity(mc.player));
			world.getServer().runOnServer(server -> server.tickRateManager().setFrozen(false));
		}
	}

	static void trackMob(ClientGameTestContext context, int id, double centerHeight, Vec3 offset) {
		Vec3 middle = context.computeOnClient(mc -> mc.level.getEntity(id).position().add(0, centerHeight, 0));
		pointCamera(context, middle, offset);
		context.waitTicks(8);
	}

	static void pointCamera(ClientGameTestContext context, Vec3 target, Vec3 offset) {
		context.runOnClient(mc -> {
			mc.options.fov().set(GALLERY_FOV);
			mc.options.setCameraType(CameraType.FIRST_PERSON);
			var camera = new Marker(EntityTypes.MARKER, mc.level);
			camera.snapTo(target.add(offset).subtract(0, camera.getEyeHeight(), 0));
			camera.lookAt(EntityAnchorArgument.Anchor.EYES, target);
			camera.setOldPosAndRot();
			mc.setCameraEntity(camera);
		});
	}

	static void shot(ClientGameTestContext context, String name) {
		if (!Files.isRegularFile(context.takeScreenshot(TestScreenshotOptions.of(name).withSize(1600, 900)))) {
			throw new AssertionError("missing screenshot " + name);
		}
	}

	abstract void encounter(ClientGameTestContext context, TestSingleplayerContext world, Vec3 origin,
			String variant, int stage, int uuidRoll);
}
