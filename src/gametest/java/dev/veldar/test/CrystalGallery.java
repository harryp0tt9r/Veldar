package dev.veldar.test;

import java.util.ArrayList;
import java.util.HashSet;

import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import net.minecraft.util.RandomSource;
import net.minecraft.util.Unit;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.AmethystClusterBlock;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import dev.veldar.crucible.CrucibleLighting;
import dev.veldar.crystal.CrystalKind;
import dev.veldar.item.Svetets;
import dev.veldar.item.VeldarBlocks;
import dev.veldar.item.VeldarComponents;

@SuppressWarnings("UnstableApiUsage")
final class CrystalGallery {
	private CrystalGallery() {
	}

	static void verify(ClientGameTestContext context, TestSingleplayerContext world, BlockPos center, Item[] cuts) {
		Svetets[] lights = {Svetets.JACINTH, Svetets.AMBER, Svetets.SERPENTINE, Svetets.ROCK_CRYSTAL, Svetets.MORION};
		context.runOnClient(mc -> checkCrystalModels(mc, center, cuts, lights));
		showLights(context, world, center.south(10), cuts, lights);
		showCruciblePair(context, world, center.south(22));
		// In the flat test world these positions sample every druse shape in each column.
		showDruses(context, world, new BlockPos(-11, center.getY(), 57));
	}

	private static void checkCrystalModels(Minecraft mc, BlockPos center, Item[] cuts, Svetets[] lights) {
		for (Item cut : cuts) {
			ItemStack stack = new ItemStack(cut);
			var icons = new HashSet<Identifier>();
			for (boolean charged : new boolean[]{false, true}) {
				if (charged) stack.set(VeldarComponents.CRYSTAL_CHARGED, Unit.INSTANCE);
				var render = new ItemStackRenderState();
				mc.getItemModelResolver().updateForTopItem(render, stack, ItemDisplayContext.GUI, mc.level, mc.player, 0);
				var icon = render.pickParticleMaterial(RandomSource.create(0)).sprite().contents().name();
				check(icon.getNamespace().equals("veldar"), "missing cut crystal sprite " + cut);
				icons.add(icon);
			}
			check(icons.size() == 2, "charge must change the sprite for " + cut);
		}
		var glass = new HashSet<Identifier>();
		for (Svetets light : lights) {
			var state = light.block().defaultBlockState();
			var model = mc.getModelManager().getBlockStateModelSet().get(state);
			var parts = new ArrayList<BlockStateModelPart>();
			model.collectParts(RandomSource.create(0), parts);
			var sprite = model.particleMaterial().sprite().contents().name();
			check(sprite.getNamespace().equals("veldar") && glass.add(sprite), "unique glass for " + light);
			for (Direction face : Direction.values()) {
				var quads = parts.getFirst().getQuads(face);
				check(quads.size() == 1 && quads.getFirst().materialInfo().sprite().contents().name().equals(sprite),
					"matching flush faces for " + light);
			}
		}
		for (CrystalKind kind : CrystalKind.values()) {
			for (Direction face : Direction.values()) {
				checkDruseVariants(mc, kind.druse().defaultBlockState().setValue(AmethystClusterBlock.FACING, face), center);
			}
		}
	}

	private static void showLights(ClientGameTestContext context, TestSingleplayerContext world,
			BlockPos center, Item[] cuts, Svetets[] lights) {
		world.getServer().runOnServer(server -> {
			var player = world.getConnection().getServerPlayer();
			player.teleportTo(center.getX() + .5, center.getY(), center.getZ() - 5);
			player.getInventory().clearContent();
			for (int i = 0; i < cuts.length; i++) {
				ItemStack charged = new ItemStack(cuts[i]);
				charged.set(VeldarComponents.CRYSTAL_CHARGED, Unit.INSTANCE);
				player.getInventory().setItem(11 + i, new ItemStack(cuts[i]));
				player.getInventory().setItem(20 + i, charged);
				player.getInventory().setItem(29 + i, new ItemStack(lights[i].item()));
			}
			var level = player.level();
			var beam = Blocks.STRIPPED_SPRUCE_LOG.defaultBlockState().setValue(RotatedPillarBlock.AXIS, Direction.Axis.X);
			for (int x = -7; x <= 7; x++) {
				var base = center.west(x);
				level.setBlockAndUpdate(base, Blocks.POLISHED_TUFF.defaultBlockState());
				level.setBlockAndUpdate(base.above(), Blocks.TUFF_BRICKS.defaultBlockState());
				level.setBlockAndUpdate(base.above(2), Blocks.TUFF_BRICKS.defaultBlockState());
				level.setBlockAndUpdate(base.above(3), beam);
				level.setBlockAndUpdate(base.above(4), Blocks.DARK_OAK_PLANKS.defaultBlockState());
				for (int z = 1; z <= 7; z++) {
					level.setBlockAndUpdate(base.north(z).below(), Blocks.STONE_BRICKS.defaultBlockState());
					level.setBlockAndUpdate(base.north(z).above(4), Blocks.SPRUCE_PLANKS.defaultBlockState());
				}
			}
			for (int i = 0; i < lights.length; i++) {
				var pos = center.west((i - 2) * 2);
				level.setBlockAndUpdate(pos.above(), lights[i].block().defaultBlockState());
				level.setBlockAndUpdate(pos.above(3), Svetets.AMBER.block().defaultBlockState());
				level.setBlockAndUpdate(pos.north(3).below(), Svetets.ROCK_CRYSTAL.block().defaultBlockState());
			}
		});
		context.getInput().lookAt(0, 6);
		context.waitFor(mc -> mc.level.getBlockState(center.above()).is(lights[2].block()), 60);
		world.getConnection().waitForChunksRender();
		context.waitTicks(5);
		context.takeScreenshot("svetets_interior");
		context.getInput().pressKey(options -> options.keyInventory);
		context.waitForScreen(InventoryScreen.class);
		context.waitTicks(3);
		context.takeScreenshot("crystal_cuts_and_svetets");
		context.runOnClient(mc -> mc.player.closeContainer());
		context.waitFor(mc -> mc.gui.screen() == null, 60);
	}

	private static void checkDruseVariants(Minecraft mc, BlockState state, BlockPos center) {
		var model = mc.getModelManager().getBlockStateModelSet().get(state);
		var sprites = new HashSet<Identifier>();
		for (int x = 0; x < 64; x++) {
			var parts = new ArrayList<BlockStateModelPart>();
			model.collectParts(RandomSource.create(state.getSeed(center.east(x))), parts);
			for (var part : parts) {
				for (var quad : part.getQuads(null)) {
					var material = quad.materialInfo();
					var sprite = material.sprite().contents().name();
					check(sprite.getNamespace().equals("veldar"), "missing sprite for " + state);
					sprites.add(sprite);
				}
			}
		}
		check(sprites.size() >= 3, "expected three textures for " + state + ", got " + sprites);
	}

	private static void showDruses(ClientGameTestContext context, TestSingleplayerContext world, BlockPos center) {
		CrystalKind[] kinds = {CrystalKind.JACINTH, CrystalKind.AMBER, CrystalKind.SERPENTINE,
			CrystalKind.ROCK_CRYSTAL, CrystalKind.MORION};
		world.getServer().runOnServer(server -> {
			var player = world.getConnection().getServerPlayer();
			var level = player.level();
			server.getCommands().performPrefixedCommand(server.createCommandSourceStack().withSuppressedOutput(), "time set noon");
			level.setBlockAndUpdate(center.north(3), Blocks.TUFF.defaultBlockState());
			player.teleportTo(center.getX() + .5, center.getY() + 1, center.getZ() - 2.5);
			for (int i = 0; i < kinds.length; i++) {
				for (int row = 0; row < 3; row++) {
					var pos = center.west(i - 2).south(row).above(row);
					for (int depth = 1; depth <= row + 1; depth++) {
						level.setBlockAndUpdate(pos.below(depth), Blocks.TUFF.defaultBlockState());
					}
					level.setBlockAndUpdate(pos, kinds[i].druse().defaultBlockState());
				}
			}
		});
		context.getInput().lookAt(0, 20);
		context.waitFor(mc -> mc.level.getBlockState(center).is(kinds[2].druse()), 60);
		world.getConnection().waitForChunksRender();
		context.waitTicks(5);
		context.takeScreenshot("crystal_druse_variants");
	}

	private static void showCruciblePair(ClientGameTestContext context, TestSingleplayerContext world, BlockPos basin) {
		world.getServer().runOnServer(server -> {
			var player = world.getConnection().getServerPlayer();
			player.teleportTo(basin.getX() + 1.35, basin.getY(), basin.getZ() - 1.5);
			player.level().setBlockAndUpdate(basin.east(), VeldarBlocks.CRUCIBLE.defaultBlockState());
			player.level().setBlockAndUpdate(basin.west(), VeldarBlocks.PEDESTAL.defaultBlockState());
			server.getCommands().performPrefixedCommand(server.createCommandSourceStack().withSuppressedOutput(), "time set noon");
		});
		context.getInput().lookAt(19, 26);
		context.waitFor(mc -> mc.level.getBlockState(basin.east()).is(VeldarBlocks.CRUCIBLE), 60);
		world.getConnection().waitForChunksRender();
		context.waitTicks(5);
		context.takeScreenshot("crucible_pair_day");
		world.getServer().runOnServer(server -> {
			CrucibleLighting.set(server.overworld(), basin.east(), true);
			CrucibleLighting.set(server.overworld(), basin.west(), true);
			server.getCommands().performPrefixedCommand(server.createCommandSourceStack().withSuppressedOutput(), "time set midnight");
		});
		context.waitFor(mc -> CrucibleLighting.isLit(mc.level.getBlockState(basin.west())), 60);
		world.getConnection().waitForChunksRender();
		context.waitTicks(10);
		context.takeScreenshot("crucible_pair_lit");
	}

	private static void check(boolean condition, String reason) {
		if (!condition) throw new AssertionError(reason);
	}
}
