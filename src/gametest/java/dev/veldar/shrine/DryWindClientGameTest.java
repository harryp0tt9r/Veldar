package dev.veldar.shrine;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import dev.veldar.Veldar;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.client.gametest.v1.world.TestWorldSave;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.phys.Vec3;

@SuppressWarnings("UnstableApiUsage")
public final class DryWindClientGameTest implements FabricClientGameTest {
	private static final BlockPos ACTIVATION = arena(135, 38, 61);
	private static final BlockPos STONE = arena(135, 37, 63);
	private static final BlockPos LEVER = arena(128, 21, 45);
	private static final BlockPos CHEST = arena(15, 3, 43);
	private static final List<BlockPos> APPROACH = List.of(
		arena(135, 44, 129), arena(135, 50, 116), arena(135, 41, 94), arena(143, 38, 94),
		arena(143, 38, 90), arena(135, 38, 90), arena(135, 38, 65));
	private static final List<BlockPos> DESCENT = List.of(
		arena(149, 38, 64), arena(149, 38, 76), arena(183, 30, 76), arena(183, 20, 45), arena(130, 20, 45), arena(130, 20, 44));
	private static final List<BlockPos> GALLERY = List.of(
		arena(130, 20, 43), arena(41, 3, 43), arena(41, 3, 57), arena(17, 3, 57), arena(17, 3, 44));

	@Override
	public void runTest(ClientGameTestContext context) {
		String remote = System.getProperty("veldar.drywind.live", "");
		if (!remote.isBlank()) {
			runPair(context, remote);
			return;
		}
		TestWorldSave save;
		try (var world = context.worldBuilder().adjustSettings(settings -> {
			settings.setName("Veldar 0.9.2 — Суховей");
			settings.setSeed("27923");
			settings.setWorldType(settings.getNormalPresetList().stream()
				.filter(entry -> entry.preset() != null && entry.preset().is(WorldPresets.NORMAL)).findFirst().orElseThrow());
			settings.setGenerateStructures(true);
			settings.setDifficulty(Difficulty.NORMAL);
			settings.setGameMode(WorldCreationUiState.SelectedGameMode.SURVIVAL);
		}).create()) {
			world.getConnection().waitForChunksDownload();
			world.getServer().runOnServer(server -> setup(world.getConnection().getServerPlayer()));
			world.getConnection().waitForChunksRender();
			save = world.getWorldSave();
		}
		export(save);
		try (var world = save.open()) {
			world.getConnection().waitForChunksRender();
			context.getInput().lookAt(arena(135, 50, 116));
			context.takeScreenshot("092_approach");
			walk(context, APPROACH);
			walk(context, List.of(ACTIVATION));
			useBlock(context, STONE);
			fight(context, true);
			checkVictory(world);
			rewardAndExit(context, true);
		}
	}

	private static void runPair(ClientGameTestContext context, String address) {
		context.runOnClient(mc -> ConnectScreen.startConnecting(mc.gui.screen(), mc,
			ServerAddress.parseString(address), new ServerData("Arena 0.9.1", address, ServerData.Type.OTHER), false, null));
		context.waitFor(mc -> mc.player != null && mc.level != null && mc.player.getX() >= 243 && mc.player.getMainHandItem().is(Items.IRON_SWORD), 3600);
		var host = context.computeOnClient(mc -> mc.player.getName().getString().equals("ReviewA"));
		context.getInput().lookAt(arena(135, 50, 116));
		context.takeScreenshot("092_legacy_approach");
		walk(context, APPROACH);
		walk(context, List.of(host ? ACTIVATION : ACTIVATION.north(2)));
		if (host) {
			context.waitFor(mc -> mc.level.players().stream().anyMatch(player -> player != mc.player
				&& player.distanceTo(mc.player) < 3), 500);
			useBlock(context, STONE);
		}
		context.waitFor(mc -> {
			var spirit = spirit(mc.level.entitiesForRendering());
			return spirit != null && spirit.getMaxHealth() == 56;
		}, 600);
		fight(context, host);
		rewardAndExit(context, host);
	}

	private static void rewardAndExit(ClientGameTestContext context, boolean collectsReward) {
		walk(context, List.of(APPROACH.getLast()));
		walk(context, DESCENT);
		context.getInput().lookAt(LEVER);
		context.takeScreenshot("092_shutter");
		if (collectsReward) useBlock(context, LEVER);
		context.waitFor(mc -> mc.level.getBlockState(LEVER).getOptionalValue(
			net.minecraft.world.level.block.state.properties.BlockStateProperties.POWERED).orElse(false), 80);
		context.waitFor(mc -> mc.level.getBlockState(arena(126, 18, 33)).is(Blocks.REDSTONE_BLOCK), 80);
		context.waitTicks(45);
		walk(context, GALLERY);
		context.getInput().lookAt(CHEST);
		context.takeScreenshot("092_reward_room");
		if (collectsReward) {
			useBlock(context, CHEST);
			context.waitFor(mc -> mc.gui.screen() instanceof ContainerScreen, 60);
			var slots = context.computeOnClient(mc -> {
				var screen = (ContainerScreen) mc.gui.screen();
				return screen.getMenu().slots.stream().limit(27)
					.filter(slot -> MasterImprint.master(slot.getItem()).isPresent()).map(slot -> slot.index).toList();
			});
			check(slots.size() == 1, "the opened chest holds one imprint with a registered master");
			context.takeScreenshot("092_imprint");
			context.runOnClient(mc -> {
				var menu = ((ContainerScreen) mc.gui.screen()).getMenu();
				mc.gameMode.handleContainerInput(menu.containerId, slots.getFirst(), 0, ContainerInput.QUICK_MOVE, mc.player);
			});
			context.waitFor(mc -> mc.player.getInventory().contains(stack -> MasterImprint.master(stack).isPresent()), 60);
			context.getInput().pressKey(options -> options.keyInventory);
		}
		var returnRoute = new ArrayList<BlockPos>();
		returnRoute.addAll(APPROACH);
		returnRoute.addAll(DESCENT);
		returnRoute.addAll(GALLERY);
		Collections.reverse(returnRoute);
		walk(context, returnRoute);
	}

	private static void checkVictory(TestSingleplayerContext world) {
		world.getServer().runOnServer(server -> {
			var player = world.getConnection().getServerPlayer();
			check(player.isAlive(), "the iron-equipped player survives");
			check(player.level().getEntities(DryWindSpirit.TYPE, DryWindSpirit::isAlive).isEmpty(), "the player defeats the spirit");
		});
	}

	private static void setup(ServerPlayer player) {
		var level = player.level();
		BlockPos start = arena(135, 44, 132);
		level.getChunk(start.getX() >> 4, start.getZ() >> 4);
		int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, start.getX(), start.getZ());
		check(y > level.getMinY(), "the start has solid terrain");
		player.teleportTo(level, start.getX() + .5, y, start.getZ() + .5, java.util.Set.of(), 90, 0, true);
		player.getInventory().setItem(0, new ItemStack(Items.IRON_SWORD));
		player.getInventory().setItem(1, new ItemStack(Items.COOKED_BEEF, 16));
		player.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
		player.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.IRON_HELMET));
		player.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.IRON_CHESTPLATE));
		player.setItemSlot(EquipmentSlot.LEGS, new ItemStack(Items.IRON_LEGGINGS));
		player.setItemSlot(EquipmentSlot.FEET, new ItemStack(Items.IRON_BOOTS));
		level.getGameRules().set(GameRules.SPAWN_MOBS, false, level.getServer());
		level.getGameRules().set(GameRules.RESPAWN_RADIUS, 0, level.getServer());
		level.getServer().getCommands().performPrefixedCommand(level.getServer().createCommandSourceStack(),
			"setworldspawn " + start.getX() + " " + y + " " + start.getZ() + " 90 0");
		check(level.getBlockState(STONE).is(ShrineTrials.STARTER), "the seed naturally generates the trial stone");
		check(level.getBlockState(CHEST).is(Blocks.CHEST), "the seed naturally generates the reward chest");
	}

	private static void useBlock(ClientGameTestContext context, BlockPos block) {
		Vec3 point = context.computeOnClient(mc -> {
			var bounds = mc.level.getBlockState(block).getShape(mc.level, block).bounds();
			var center = bounds.getCenter().add(block.getX(), block.getY(), block.getZ());
			return block.equals(STONE) ? new Vec3(center.x, block.getY() + bounds.maxY - .02, center.z) : center;
		});
		lookAt(context, point, true);
		context.waitTicks(2);
		check(context.computeOnClient(mc -> mc.hitResult instanceof net.minecraft.world.phys.BlockHitResult hit
			&& hit.getBlockPos().equals(block)), "the player can reach " + block + " from "
				+ context.computeOnClient(mc -> mc.player.position()));
		context.getInput().pressKey(options -> options.keyUse);
	}

	private static void fight(ClientGameTestContext context, boolean capture) {
		context.waitFor(mc -> spirit(mc.level.entitiesForRendering()) != null, 65);
		lookAtSpirit(context);
		context.waitFor(mc -> {
			var spirit = spirit(mc.level.entitiesForRendering());
			return spirit != null && spirit.phase() == DryWindSpirit.Phase.EMERGE
				&& mc.level.getGameTime() - spirit.phaseStarted() >= 20;
		}, 45);
		if (capture) context.takeScreenshot("092_emergence");
		context.waitFor(mc -> {
			var spirit = spirit(mc.level.entitiesForRendering());
			return spirit != null && spirit.phase() == DryWindSpirit.Phase.WINDUP
				&& mc.level.getGameTime() - spirit.phaseStarted() >= 13;
		}, 100);
		lookAtSpirit(context);
		if (capture) context.takeScreenshot("092_windup");
		context.getInput().holdKey(options -> options.keyUse);
		try {
			context.waitFor(mc -> {
				var spirit = spirit(mc.level.entitiesForRendering());
				return spirit != null && spirit.phase() == DryWindSpirit.Phase.STRIKE;
			}, 40);
			if (capture) {
				context.waitTicks(3);
				context.takeScreenshot("092_strike");
			}
		} finally {
			context.getInput().releaseKey(options -> options.keyUse);
		}
		for (int swing = 0; swing < 36; swing++) {
			if (!context.computeOnClient(mc -> {
				var spirit = spirit(mc.level.entitiesForRendering());
				return spirit != null && spirit.isAlive();
			})) break;
			lookAtSpirit(context);
			if (context.computeOnClient(mc -> {
				var spirit = spirit(mc.level.entitiesForRendering());
				return spirit != null && mc.player.distanceTo(spirit) > 2.4;
			})) context.getInput().holdKeyFor(options -> options.keyUp, 5);
			lookAtSpirit(context);
			context.getInput().pressKey(options -> options.keyAttack);
			context.waitTicks(12);
		}
		check(context.computeOnClient(mc -> mc.player.isAlive()), "the iron-equipped player survives");
		context.waitFor(mc -> {
			var spirit = spirit(mc.level.entitiesForRendering());
			return spirit == null || !spirit.isAlive();
		}, 60);
	}

	private static DryWindSpirit spirit(Iterable<? extends net.minecraft.world.entity.Entity> entities) {
		for (var entity : entities) {
			if (entity instanceof DryWindSpirit spirit) return spirit;
		}
		return null;
	}

	private static void lookAtSpirit(ClientGameTestContext context) {
		Vec3 point = context.computeOnClient(mc -> {
			var spirit = spirit(mc.level.entitiesForRendering());
			return spirit == null ? null : spirit.position().add(0, 1.15, 0);
		});
		if (point != null) lookAt(context, point, true);
	}

	private static void walk(ClientGameTestContext context, List<BlockPos> points) {
		for (BlockPos point : points) {
			Vec3 target = Vec3.atBottomCenterOf(point);
			int attempts = 0;
			double lastDistance = Double.POSITIVE_INFINITY;
			while (context.computeOnClient(mc -> mc.player.position().subtract(target).horizontalDistance()) > .44) {
				if (++attempts > 150) {
					throw new AssertionError("Walking to " + point + " stuck at " + context.computeOnClient(mc -> mc.player.position()));
				}
				lookAt(context, target, false);
				double distance = context.computeOnClient(mc -> mc.player.position().subtract(target).horizontalDistance());
				boolean jump = lastDistance - distance < .04 && context.computeOnClient(mc -> mc.player.onGround());
				if (jump) context.getInput().holdKey(options -> options.keyJump);
				try {
					context.getInput().holdKeyFor(options -> options.keyUp, distance > 2 ? 8 : 2);
				} finally {
					if (jump) context.getInput().releaseKey(options -> options.keyJump);
				}
				lastDistance = distance;
			}
			Veldar.LOGGER.info("Reached arena waypoint {}", point);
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

	private static BlockPos arena(int x, int y, int z) {
		return new BlockPos(112 + z, 23 + y, 239 - x);
	}

	private static void export(TestWorldSave save) {
		String destination = System.getProperty("veldar.drywind.demo");
		if (destination == null) return;
		Path source = save.getSaveDirectory();
		try (var paths = Files.walk(source)) {
			Path output = Files.createDirectory(Files.createDirectories(Path.of(destination)).resolve("Veldar-092-Dry-Wind"));
			for (Path file : paths.toList()) {
				Path relative = source.relativize(file);
				if (file.getFileName().toString().equals("session.lock")) continue;
				Path target = output.resolve(relative);
				if (Files.isDirectory(file)) Files.createDirectories(target);
				else Files.copy(file, target);
			}
		} catch (IOException error) {
			throw new UncheckedIOException(error);
		}
	}

	private static void check(boolean condition, String reason) {
		if (!condition) throw new AssertionError(reason);
	}
}
