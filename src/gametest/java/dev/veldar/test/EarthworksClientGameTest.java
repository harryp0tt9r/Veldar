package dev.veldar.test;

import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

import com.mojang.blaze3d.platform.InputConstants;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.client.gametest.v1.world.TestWorldSave;

import dev.veldar.Veldar;
import dev.veldar.client.AbilityScreen;
import dev.veldar.client.ClientEarthworks;
import dev.veldar.client.EarthworksAreaScreen;
import dev.veldar.client.VeldarKeys;
import dev.veldar.data.VeldarAttachments;
import dev.veldar.item.VeldarItems;
import dev.veldar.mana.ManaService;
import dev.veldar.master.MasterService;
import dev.veldar.master.Masters;
import dev.veldar.rumble.EarthworksArea;

@SuppressWarnings("UnstableApiUsage")
public final class EarthworksClientGameTest implements FabricClientGameTest {
	@Override
	public void runTest(ClientGameTestContext context) {
		TestWorldSave save;
		try (TestSingleplayerContext solo = context.worldBuilder().create()) {
			solo.getConnection().waitForChunksRender();
			BlockPos here = solo.getServer().computeOnServer(server -> solo.getConnection().getServerPlayer().blockPosition().above(25));
			mine(context, solo, here);
			build(context, solo, here.above(8), EarthworksArea.STRIP);
			selectSquare(context, solo);
			build(context, solo, here.above(8).east(12), EarthworksArea.SQUARE);
			save = solo.getWorldSave();
		}
		try (TestSingleplayerContext solo = save.open()) {
			solo.getConnection().waitForChunksRender();
			if (selection(solo) != EarthworksArea.SQUARE) throw new AssertionError("square selection did not survive rejoining");
			openArea(context);
			context.waitFor(mc -> button(mc, "✓ 3×3") != null, 60);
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
		context.waitFor(mc -> mc.hitResult instanceof BlockHitResult hit && hit.getBlockPos().equals(first)
			&& rendersSolidSection(mc, first) && rendersSolidSection(mc, first.below()), 80);
		context.waitTick();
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

	private static boolean rendersSolidSection(Minecraft client, BlockPos pos) {
		BlockPos origin = SectionPos.of(pos).origin();
		long fadeMillis = (long) (1000 * client.options.chunkSectionFadeInTime().get());
		// A mesh cached before the fixture was placed can count as compiled even when it is empty.
		return client.levelRenderer.isSectionCompiledAndVisible(pos, fadeMillis)
			&& client.levelRenderer.visibleSections().stream().anyMatch(section -> section.getRenderOrigin().equals(origin)
				&& section.getSectionMesh().getSectionDraw(ChunkSectionLayer.SOLID) != null);
	}

	private static void build(ClientGameTestContext context, TestSingleplayerContext solo, BlockPos anchor, EarthworksArea area) {
		BlockPos feet = anchor.south(4);
		List<BlockPos> footprint = new ArrayList<>();
		for (int row = 1; row <= area.length(); row++) {
			BlockPos center = anchor.south(row);
			footprint.addAll(List.of(center, center.east(), center.west()));
		}
		int supply = footprint.size() + 1;
		String label = area.getSerializedName();
		solo.getServer().runOnServer(server -> {
			ServerPlayer player = solo.getConnection().getServerPlayer();
			for (BlockPos cell : BlockPos.betweenClosed(anchor.offset(-3, -1, -3), anchor.offset(3, -1, 5))) {
				player.level().setBlockAndUpdate(cell, Blocks.STONE.defaultBlockState());
			}
			for (BlockPos cell : BlockPos.betweenClosed(anchor.offset(-2, 0, -2), anchor.offset(2, 0, 0))) {
				player.level().setBlockAndUpdate(cell, Blocks.GRASS_BLOCK.defaultBlockState());
			}
			player.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.DIRT, supply));
			equip(player, "earth_rumble", 2, feet);
		});
		solo.getConnection().waitForChunksRender();
		context.waitFor(mc -> mc.player.getMainHandItem().is(VeldarItems.EARTH_RUMBLE)
			&& mc.player.blockPosition().equals(feet) && mc.level.getBlockState(anchor).is(Blocks.GRASS_BLOCK), 80);
		context.getInput().lookAt(anchor);
		context.waitTicks(4);
		context.getInput().pressKey(VeldarKeys.THIRD);
		context.waitFor(mc -> ClientEarthworks.cells().equals(footprint), 40);
		context.runOnClient(mc -> {
			if (footprint.stream().anyMatch(pos -> !mc.level.getBlockState(pos).isAir()) || mc.player.getOffhandItem().getCount() != supply) {
				throw new AssertionError("preview placed blocks or used the ground");
			}
		});
		shot(context, "earthworks_preview_" + label);
		context.getInput().pressKey(VeldarKeys.THIRD);
		context.waitFor(mc -> ClientEarthworks.cells().isEmpty()
			&& footprint.stream().allMatch(pos -> mc.level.getBlockState(pos).is(Blocks.DIRT))
			&& mc.player.getOffhandItem().getCount() == 1, 40);
		shot(context, "earthworks_placed_" + label);
	}

	private static void selectSquare(ClientGameTestContext context, TestSingleplayerContext solo) {
		openArea(context);
		context.waitFor(mc -> button(mc, "✓ 3×2") != null, 60);
		int keyPresses = context.computeOnClient(mc -> VeldarKeys.sent());
		context.getInput().pressKey(VeldarKeys.THIRD);
		context.runOnClient(mc -> click(mc, "3×3"));
		context.waitFor(mc -> button(mc, "✓ 3×3") != null, 60);
		if (selection(solo) != EarthworksArea.SQUARE) throw new AssertionError("the server did not save the selected square");
		if (context.computeOnClient(mc -> VeldarKeys.sent()) != keyPresses) throw new AssertionError("H fired from inside the settings");
		shot(context, "earthworks_area_selection");
		context.getInput().pressKey(InputConstants.KEY_ESCAPE);
		context.waitFor(mc -> mc.gui.screen() instanceof AbilityScreen, 40);
		context.getInput().pressKey(InputConstants.KEY_ESCAPE);
		context.waitFor(mc -> mc.gui.screen() == null, 40);
	}

	private static EarthworksArea selection(TestSingleplayerContext solo) {
		return solo.getServer().computeOnServer(server -> solo.getConnection().getServerPlayer()
			.getAttachedOrElse(VeldarAttachments.EARTHWORKS_AREA, EarthworksArea.STRIP));
	}

	private static void openArea(ClientGameTestContext context) {
		context.waitFor(mc -> mc.gui.screen() == null && mc.player.getMainHandItem().is(VeldarItems.EARTH_RUMBLE), 80);
		String label = Component.translatable("veldar.abilities.area").getString();
		context.runOnClient(mc -> {
			if (!AbilityScreen.open()) throw new AssertionError("the abilities channel is unavailable");
		});
		context.waitFor(mc -> button(mc, label) != null, 60);
		context.runOnClient(mc -> click(mc, label));
		context.waitFor(mc -> mc.gui.screen() instanceof EarthworksAreaScreen, 40);
	}

	private static Button button(Minecraft client, String label) {
		if (client.gui.screen() == null) return null;
		return client.gui.screen().children().stream().filter(Button.class::isInstance).map(Button.class::cast)
			.filter(button -> button.getMessage().getString().equals(label)).findFirst().orElse(null);
	}

	private static void click(Minecraft client, String label) {
		Button button = button(client, label);
		if (button == null || !button.active || !client.gui.screen().mouseClicked(
			new MouseButtonEvent(button.getX() + button.getWidth() / 2.0, button.getY() + button.getHeight() / 2.0,
				new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, 0)), false)) {
			throw new AssertionError("the screen did not accept " + label);
		}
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
