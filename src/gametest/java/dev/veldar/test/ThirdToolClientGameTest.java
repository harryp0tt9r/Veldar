package dev.veldar.test;

import static dev.veldar.test.ThirdPowerClientTestSupport.check;
import static dev.veldar.test.ThirdPowerClientTestSupport.give;
import static dev.veldar.test.ThirdPowerClientTestSupport.shot;
import static dev.veldar.test.ThirdPowerClientTestSupport.stand;

import java.util.Optional;

import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;

import dev.veldar.Veldar;
import dev.veldar.artifact.Artifacts;
import dev.veldar.client.ClientEarthworks;
import dev.veldar.client.ClientSigns;
import dev.veldar.client.VeldarKeys;
import dev.veldar.item.VeldarItems;
import dev.veldar.mana.ManaService;
import dev.veldar.power.AbilityPreferencesService;
import dev.veldar.power.PowerKey;
import dev.veldar.power.PowerPreferences;
import dev.veldar.rumble.Radunitsa;
import dev.veldar.sign.SignIds;

/** Tool prototypes through regular prospecting and construction inputs. */
@SuppressWarnings("UnstableApiUsage")
public final class ThirdToolClientGameTest implements FabricClientGameTest {
	@Override
	public void runTest(ClientGameTestContext context) {
		try (TestSingleplayerContext world = context.worldBuilder().create()) {
			world.getConnection().waitForChunksRender();
			BlockPos entrance = prepareTunnel(world);
			openWindow(context, world, entrance);
			levelSlope(context, world, entrance.east(15));
			guardLights(context, world);
		}
	}

	private static BlockPos prepareTunnel(TestSingleplayerContext world) {
		return world.getServer().computeOnServer(server -> {
			var player = world.getConnection().getServerPlayer();
			player.setGameMode(GameType.SURVIVAL);
			BlockPos entrance = player.blockPosition().above(26);
			for (BlockPos cell : BlockPos.betweenClosed(entrance.offset(-3, -1, -3), entrance.offset(3, 4, 13))) {
				int dz = cell.getZ() - entrance.getZ();
				boolean passage = cell.getX() == entrance.getX() && cell.getY() >= entrance.getY()
					&& cell.getY() <= entrance.getY() + 1 && dz >= -1 && dz < 7;
				player.level().setBlockAndUpdate(cell, (passage ? Blocks.AIR : Blocks.STONE).defaultBlockState());
			}
			for (int distance : new int[]{0, 4, 6}) {
				player.level().setBlockAndUpdate(entrance.south(distance).below(), Blocks.SEA_LANTERN.defaultBlockState());
			}
			player.level().setBlockAndUpdate(entrance.south(8).above(), Blocks.IRON_ORE.defaultBlockState());
			give(world, VeldarItems.GREAT_SERPENT, "great_serpent", EquipmentSlot.MAINHAND);
			ChillTestUtil.credits(player, 40);
			ManaService.fill(player);
			return entrance;
		});
	}

	private static void openWindow(ClientGameTestContext context, TestSingleplayerContext world, BlockPos entrance) {
		BlockPos wall = entrance.south(7).above();
		BlockPos ore = wall.south();
		stand(context, world, entrance);
		context.waitFor(mc -> mc.player.getMainHandItem().is(VeldarItems.GREAT_SERPENT), 60);
		context.getInput().lookAt(wall);
		context.getInput().pressKey(VeldarKeys.ABILITY);
		context.waitFor(mc -> ClientSigns.get().stream().anyMatch(sign -> sign.sign().id().equals(SignIds.BINDWEED)), 60);
		context.getInput().holdKey(options -> options.keyUp);
		try {
			context.waitFor(mc -> ClientSigns.get().stream().anyMatch(sign -> sign.sign().id().equals(SignIds.BINDWEED_WALL)), 110);
		} finally {
			context.getInput().releaseKey(options -> options.keyUp);
		}
		context.getInput().lookAt(wall);
		context.waitFor(mc -> mc.hitResult instanceof BlockHitResult hit && hit.getBlockPos().equals(wall), 50);
		shot(context, "stage8g_bindweed_at_the_wall");
		context.getInput().pressKey(VeldarKeys.THIRD);
		context.waitFor(mc -> mc.level.getBlockState(wall).isAir() && mc.level.getBlockState(ore).is(Blocks.IRON_ORE), 60);
		context.waitTicks(16);
		shot(context, "stage8g_window_exposes_intact_vein");
	}

	private static void levelSlope(ClientGameTestContext context, TestSingleplayerContext world, BlockPos centre) {
		BlockPos high = centre.east().above();
		BlockPos low = centre.west();
		BlockPos masonry = centre.north().above();
		BlockPos view = centre.south(3).above();
		world.getServer().runOnServer(server -> {
			var player = world.getConnection().getServerPlayer();
			for (BlockPos floor : BlockPos.betweenClosed(centre.offset(-5, -1, -5), centre.offset(5, -1, 7))) {
				player.level().setBlockAndUpdate(floor, Blocks.STONE.defaultBlockState());
			}
			for (BlockPos cell : BlockPos.betweenClosed(centre.offset(-1, 0, -1), centre.offset(1, 0, 1))) {
				if (!cell.equals(low)) player.level().setBlockAndUpdate(cell, Blocks.GRASS_BLOCK.defaultBlockState());
			}
			player.level().setBlockAndUpdate(high, Blocks.DIRT.defaultBlockState());
			player.level().setBlockAndUpdate(masonry, Blocks.STONE_BRICKS.defaultBlockState());
			player.level().setBlockAndUpdate(view.below(), Blocks.STONE.defaultBlockState());
			player.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.DIRT));
			give(world, VeldarItems.EARTH_RUMBLE, "earth_rumble", EquipmentSlot.MAINHAND);
			var choice = new PowerPreferences.Choice(Artifacts.data(player.getMainHandItem()).instance(), Veldar.id("radunitsa"));
			check(!AbilityPreferencesService.request(player, PowerKey.H, Optional.of(choice)).rejected(),
				"Level is available on H in the stage-III ability preferences");
			ManaService.fill(player);
		});
		stand(context, world, view);
		context.runOnClient(mc -> mc.player.lookAt(EntityAnchorArgument.Anchor.EYES,
			Vec3.atBottomCenterOf(centre.above()).subtract(0, .02, 0)));
		context.waitFor(mc -> mc.player.getMainHandItem().is(VeldarItems.EARTH_RUMBLE)
			&& mc.hitResult instanceof BlockHitResult hit && hit.getDirection() == Direction.UP && hit.getBlockPos().equals(centre), 60);
		context.getInput().pressKey(VeldarKeys.THIRD);
		context.waitFor(mc -> ClientEarthworks.contourDrawn() && ClientEarthworks.contourCuts().contains(high)
			&& ClientEarthworks.contourFills().contains(low), 60);
		check(context.computeOnClient(mc -> mc.level.getBlockState(high).is(Blocks.DIRT) && mc.level.getBlockState(low).isAir()
			&& mc.player.getOffhandItem().getCount() == 1), "preview leaves the slope and supplied dirt in place");
		shot(context, "stage8g_level_preview");
		context.getInput().pressKey(VeldarKeys.THIRD);
		context.waitFor(mc -> mc.level.getBlockState(high).isAir() && mc.level.getBlockState(low).is(Blocks.DIRT)
			&& mc.level.getBlockState(masonry).is(Blocks.STONE_BRICKS) && mc.player.getOffhandItem().isEmpty(), 80);
		context.waitTicks(16);
		shot(context, "stage8g_level_slope_beside_masonry");
	}

	private static void guardLights(ClientGameTestContext context, TestSingleplayerContext world) {
		check(context.computeOnClient(mc -> ClientSigns.get().stream()
			.noneMatch(sign -> sign.sign().id().equals(SignIds.RADUNITSA_LIGHTS))), "the original shovel has no guard sign");
		world.getServer().runOnServer(server -> {
			check(TestUtil.command(server, server.createCommandSourceStack(), "veldar tune earth_rumble " + Radunitsa.POWER)
				.succeeded(), "the original shovel received the separately unlocked passive");
		});
		context.waitFor(mc -> lights(2), 60);
		world.getServer().runOnServer(server -> {
			var player = world.getConnection().getServerPlayer();
			int floor = (ManaService.maxCenti(player) + 9) / 10;
			ManaService.set(player, floor + 1600);
			player.damageCooldownTime = 0;
			player.hurtServer(player.level(), player.damageSources().fall(), 8);
		});
		context.waitFor(mc -> lights(1), 60);
		shot(context, "066_radunitsa_lights_after_hit");
	}

	private static boolean lights(int count) {
		return ClientSigns.get().stream().anyMatch(shown -> shown.sign().id().equals(SignIds.RADUNITSA_LIGHTS)
			&& shown.sign().number() == count);
	}
}
