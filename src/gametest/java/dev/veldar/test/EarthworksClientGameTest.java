package dev.veldar.test;

import java.nio.file.Files;
import java.util.List;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;

import dev.veldar.Veldar;
import dev.veldar.client.ClientEarthworks;
import dev.veldar.client.VeldarKeys;
import dev.veldar.item.VeldarItems;
import dev.veldar.mana.ManaService;
import dev.veldar.master.MasterService;
import dev.veldar.master.Masters;

@SuppressWarnings("UnstableApiUsage")
public final class EarthworksClientGameTest implements FabricClientGameTest {
	@Override
	public void runTest(ClientGameTestContext context) {
		try (TestSingleplayerContext solo = context.worldBuilder().create()) {
			solo.getConnection().waitForChunksRender();
			BlockPos here = solo.getServer().computeOnServer(server -> solo.getConnection().getServerPlayer().blockPosition().above(25));
			mine(context, solo, here);
			build(context, solo, here.above(8));
		}
	}

	private static void mine(ClientGameTestContext context, TestSingleplayerContext solo, BlockPos first) {
		List<BlockPos> vein = List.of(first, first.east(), first.east(2).north(), first.east(3).north(2), first.east(4).north(3));
		BlockPos feet = first.south(3);
		solo.getServer().runOnServer(server -> {
			ServerPlayer player = solo.getConnection().getServerPlayer();
			player.setGameMode(GameType.SURVIVAL);
			for (BlockPos rock : BlockPos.betweenClosed(first.offset(-1, -1, -4), first.offset(5, -1, 4))) {
				player.level().setBlockAndUpdate(rock, Blocks.STONE.defaultBlockState());
			}
			for (BlockPos ore : vein) player.level().setBlockAndUpdate(ore, Blocks.IRON_ORE.defaultBlockState());
			equip(player, "great_serpent", 1, feet);
		});
		solo.getConnection().waitForChunksRender();
		context.waitFor(mc -> mc.player.getMainHandItem().is(VeldarItems.GREAT_SERPENT)
			&& mc.player.blockPosition().equals(feet) && mc.level.getBlockState(first).is(Blocks.IRON_ORE), 80);
		context.getInput().lookAt(first);
		shot(context, "vein_before_mining");
		context.getInput().holdKey(options -> options.keyAttack);
		try {
			context.waitFor(mc -> mc.level.getBlockState(first).isAir(), 55);
		} finally {
			context.getInput().releaseKey(options -> options.keyAttack);
		}
		context.waitFor(mc -> vein.stream().allMatch(pos -> mc.level.getBlockState(pos).isAir()), 45);
		solo.getServer().runOnServer(server -> {
			ServerPlayer player = solo.getConnection().getServerPlayer();
			if (vein.stream().anyMatch(pos -> !player.level().getBlockState(pos).isAir())) {
				throw new AssertionError("an ore remained on the server after mining the vein");
			}
		});
		shot(context, "vein_last_block_mined");
	}

	private static void build(ClientGameTestContext context, TestSingleplayerContext solo, BlockPos anchor) {
		BlockPos feet = anchor.south(4);
		BlockPos first = anchor.south();
		List<BlockPos> strip = List.of(first, first.east(), first.west(), first.south(), first.south().east(), first.south().west());
		solo.getServer().runOnServer(server -> {
			ServerPlayer player = solo.getConnection().getServerPlayer();
			for (BlockPos cell : BlockPos.betweenClosed(anchor.offset(-3, -1, -3), anchor.offset(3, -1, 5))) {
				player.level().setBlockAndUpdate(cell, Blocks.STONE.defaultBlockState());
			}
			for (BlockPos cell : BlockPos.betweenClosed(anchor.offset(-2, 0, -2), anchor.offset(2, 0, 0))) {
				player.level().setBlockAndUpdate(cell, Blocks.GRASS_BLOCK.defaultBlockState());
			}
			player.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.DIRT, 7));
			equip(player, "earth_rumble", 2, feet);
		});
		solo.getConnection().waitForChunksRender();
		context.waitFor(mc -> mc.player.getMainHandItem().is(VeldarItems.EARTH_RUMBLE)
			&& mc.player.blockPosition().equals(feet) && mc.level.getBlockState(anchor).is(Blocks.GRASS_BLOCK), 80);
		context.getInput().lookAt(anchor);
		context.waitTicks(4);
		context.getInput().pressKey(VeldarKeys.THIRD);
		context.waitFor(mc -> ClientEarthworks.cells().equals(strip), 40);
		context.runOnClient(mc -> {
			if (strip.stream().anyMatch(pos -> !mc.level.getBlockState(pos).isAir()) || mc.player.getOffhandItem().getCount() != 7) {
				throw new AssertionError("preview placed blocks or used the ground");
			}
		});
		shot(context, "earthworks_preview_strip");
		context.getInput().pressKey(VeldarKeys.THIRD);
		context.waitFor(mc -> ClientEarthworks.cells().isEmpty()
			&& strip.stream().allMatch(pos -> mc.level.getBlockState(pos).is(Blocks.DIRT))
			&& mc.player.getOffhandItem().getCount() == 1, 40);
		shot(context, "earthworks_placed_strip");
	}

	private static void equip(ServerPlayer player, String id, int stage, BlockPos feet) {
		ItemStack master = MasterService.reissue(player.level().getServer(), Masters.byId(Veldar.id(id)).orElseThrow(), player.nameAndId(), stage).stack();
		player.setItemInHand(InteractionHand.MAIN_HAND, master);
		ManaService.fill(player);
		Vec3 at = Vec3.atBottomCenterOf(feet);
		player.teleportTo(at.x, at.y, at.z);
	}

	private static void shot(ClientGameTestContext context, String name) {
		if (!Files.isRegularFile(context.takeScreenshot(name))) throw new AssertionError("missing screenshot " + name);
	}
}
