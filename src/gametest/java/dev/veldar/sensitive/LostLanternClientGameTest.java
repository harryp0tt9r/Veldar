package dev.veldar.sensitive;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.UUID;
import javax.imageio.ImageIO;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.screenshot.TestScreenshotOptions;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

@SuppressWarnings("UnstableApiUsage")
public final class LostLanternClientGameTest implements FabricClientGameTest {
	@Override
	public void runTest(ClientGameTestContext context) {
		try (var world = context.worldBuilder().create()) {
			world.getConnection().waitForChunksRender();
			var origin = world.getServer().computeOnServer(server -> {
				var player = world.getConnection().getServerPlayer();
				var level = player.level();
				var source = server.createCommandSourceStack().withSuppressedOutput();
				server.getCommands().performPrefixedCommand(source, "time set midnight");
				server.getCommands().performPrefixedCommand(source, "weather clear");
				player.setGameMode(GameType.SPECTATOR);
				var base = player.blockPosition().above(26);
				for (var pos : BlockPos.betweenClosed(base.offset(-14, -1, -12), base.offset(14, -1, 60))) {
					level.setBlockAndUpdate(pos, Blocks.GRASS_BLOCK.defaultBlockState());
				}
				var feet = Vec3.atBottomCenterOf(base);
				player.teleportTo(feet.x, feet.y, feet.z + 16);
				var lost = SensitiveKind.LOST.type().create(level, EntitySpawnReason.COMMAND);
				lost.setUUID(new UUID(953, 80));
				lost.snapTo(feet, 0, 0);
				lost.setNoAi(true);
				lost.setPersistenceRequired();
				level.addFreshEntity(lost);
				return feet;
			});
			world.getConnection().waitForChunksRender();
			int fov = context.computeOnClient(mc -> mc.options.fov().get());
			int intensity = context.computeOnClient(mc -> LostLanternLighting.intensity());
			var cameraType = context.computeOnClient(mc -> mc.options.getCameraType());
			context.getInput().pressKey(InputConstants.KEY_F1);
			context.waitTicks(15);
			world.getServer().runOnServer(server -> server.tickRateManager().setFrozen(true));
			try {
				context.waitFor(mc -> mc.level.tickRateManager().isFrozen(), 20);
				// Occlude the lamp, leaving the grass to either side in plain view.
				var obstacle = BlockPos.containing(origin).south();
				world.getServer().runOnServer(server -> world.getConnection().getServerPlayer().level()
					.setBlockAndUpdate(obstacle, Blocks.STONE.defaultBlockState()));
				world.getConnection().waitForChunksRender();
				SensitiveCombatScene.pointCamera(context, origin.add(0, .85, 0), new Vec3(0, .77, 4));
				context.runOnClient(mc -> mc.options.fov().set(70));
				context.waitTicks(10);
				var unlit = frame(context, "foreground", 0);
				var illuminated = frame(context, "foreground", intensity);
				int softlyLit = 0;
				for (int y = 510; y < 740; y++) {
					for (int x = 400; x < 1200; x++) {
						int gain = (illuminated.getRGB(x, y) & 255) - (unlit.getRGB(x, y) & 255);
						if (gain > 35) throw new AssertionError("Lost lantern overbright on nearby ground");
						if (gain > 6) softlyLit++;
					}
				}
				if (softlyLit < 500) throw new AssertionError("Foreground block extinguished the pool of light");
				world.getServer().runOnServer(server -> world.getConnection().getServerPlayer().level()
					.setBlockAndUpdate(obstacle, Blocks.AIR.defaultBlockState()));
				world.getConnection().waitForChunksRender();
				for (int distance : new int[]{8, 32, 56}) {
					SensitiveCombatScene.pointCamera(context, origin.add(0, 1, 0), new Vec3(0, .62, distance));
					context.runOnClient(mc -> mc.options.fov().set(70));
					context.waitTicks(10);
					String scene = distance + "m";
					var dark = frame(context, scene, 0);
					var lit = frame(context, scene, intensity);
					if (brighterPixels(dark, lit) < 4) throw new AssertionError("Lost lantern missing at " + distance + " blocks");
				}
				world.getServer().runOnServer(server -> {
					var level = world.getConnection().getServerPlayer().level();
					var wall = BlockPos.containing(origin).south(3);
					for (var pos : BlockPos.betweenClosed(wall.west(4), wall.east(4).above(3))) {
						level.setBlockAndUpdate(pos, Blocks.STONE.defaultBlockState());
					}
				});
				world.getConnection().waitForChunksRender();
				context.waitTicks(10);
				var wall = frame(context, "wall", 0);
				if (brighterPixels(wall, frame(context, "wall", intensity)) != 0) {
					throw new AssertionError("Lost lantern visible through opaque wall");
				}
			} finally {
				world.getServer().runOnServer(server -> server.tickRateManager().setFrozen(false));
				context.getInput().pressKey(InputConstants.KEY_F1);
				context.runOnClient(mc -> {
					LostLanternLighting.setIntensity(intensity);
					mc.setCameraEntity(mc.player);
					mc.options.setCameraType(cameraType);
					mc.options.fov().set(fov);
				});
			}
		}
	}

	private static int brighterPixels(BufferedImage dark, BufferedImage lit) {
		int count = 0;
		for (int y = 360; y < 550; y++) {
			for (int x = 710; x < 890; x++) {
				if ((lit.getRGB(x, y) & 255) > (dark.getRGB(x, y) & 255) + 20) count++;
			}
		}
		return count;
	}

	private static BufferedImage frame(ClientGameTestContext context, String scene, int strength) {
		context.runOnClient(mc -> LostLanternLighting.setIntensity(strength));
		context.waitTicks(4);
		String name = "lost_lamp_" + scene + "_" + strength;
		try {
			return ImageIO.read(context.takeScreenshot(TestScreenshotOptions.of(name).withSize(1600, 900)).toFile());
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}
}
