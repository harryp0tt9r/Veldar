package dev.veldar.test;

import java.nio.file.Files;

import com.mojang.blaze3d.platform.InputConstants;

import dev.veldar.item.VeldarBlocks;
import eu.pb4.graves.grave.GraveState;
import eu.pb4.graves.registry.GraveAppearance;
import eu.pb4.graves.registry.GraveBlock;
import eu.pb4.graves.registry.GraveBlockEntity;
import eu.pb4.graves.registry.GravesRegistry;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.phys.Vec3;

/** A disposable showroom with the reference row, all at the same stage and power. */
@SuppressWarnings("UnstableApiUsage")
public final class ObeliskGalleryClientGameTest implements FabricClientGameTest {
	private static final int SPACING = 2;
	private record Stage(GraveState state, int power) {}
	private static final Stage REST = new Stage(GraveState.OPEN, 100);
	private static final Stage WAKING = new Stage(GraveState.FRESH, 100);
	private static final Stage ACTIVE = new Stage(GraveState.ROOTED, 54);
	private static final Stage BLOOM = new Stage(GraveState.ROOTED, 92);
	private static final Stage FADING = new Stage(GraveState.ROOTED, 17);

	@Override
	public void runTest(ClientGameTestContext context) {
		try (TestSingleplayerContext world = context.worldBuilder().create()) {
			world.getConnection().waitForChunksRender();
			BlockPos origin = world.getServer().computeOnServer(server -> {
				ServerPlayer player = world.getConnection().getServerPlayer();
				player.setGameMode(GameType.SPECTATOR);
				var source = server.createCommandSourceStack().withSuppressedOutput();
				server.getCommands().performPrefixedCommand(source, "time set 6000");
				server.getCommands().performPrefixedCommand(source, "weather clear");
				return player.blockPosition().above(20);
			});
			int fov = context.computeOnClient(mc -> mc.options.fov().get());
			context.runOnClient(mc -> mc.options.fov().set(35));
			context.getInput().pressKey(InputConstants.KEY_F1);
			try {
				reviewBase(context, world);
				GraveAppearance[] all = GraveAppearance.values();
				capture(context, world, origin.east(40), all, 0, 1, "obelisk_reference_closeup");
				capture(context, world, origin, all, 0, all.length, "obelisk_variants_all");
				capture(context, world, origin.south(44), all, 0, 4, "obelisk_variants_1_to_4");
				capture(context, world, origin.north(44), all, 4, 4, "obelisk_variants_5_to_8");
			} finally {
				context.getInput().pressKey(InputConstants.KEY_F1);
				context.runOnClient(mc -> mc.options.fov().set(fov));
			}
		}
	}

	private static void reviewBase(ClientGameTestContext context, TestSingleplayerContext world) {
		BlockPos meadow = world.getServer().computeOnServer(server -> {
			ServerPlayer player = world.getConnection().getServerPlayer();
			BlockPos base = player.blockPosition().offset(0, 2, 0);
			ServerLevel level = player.level();
			for (BlockPos top : BlockPos.betweenClosed(base.offset(-18, -1, -43), base.offset(18, -1, 12))) {
				int x = top.getX() - base.getX();
				int z = top.getZ() - base.getZ();
				int height = meadowHeight(x, z);
				BlockState grass = Blocks.GRASS_BLOCK.defaultBlockState();
				level.setBlockAndUpdate(top.above(height), grass);
				for (int y = 0; y < height; y++) level.setBlockAndUpdate(top.above(y), Blocks.DIRT.defaultBlockState());
				if (z < -3 && Math.floorMod(x * 37 + z * 19, 12) < 4) {
					level.setBlockAndUpdate(top.above(height + 1), Blocks.SHORT_GRASS.defaultBlockState());
				}
			}
			tree(level, base.offset(-5, 0, -2), 5);
			tree(level, base.offset(4, 0, -4), 4);
			tree(level, base.offset(-8, meadowHeight(-8, -12), -12), 5);
			tree(level, base.offset(1, meadowHeight(1, -13), -13), 5);
			tree(level, base.offset(8, meadowHeight(8, -19), -19), 5);
			tree(level, base.offset(-3, meadowHeight(-3, -22), -22), 4);
			level.setBlockAndUpdate(base.offset(-3, 0, 0), Blocks.SHORT_GRASS.defaultBlockState());
			level.setBlockAndUpdate(base.offset(4, 0, 2), Blocks.SHORT_GRASS.defaultBlockState());
			level.setBlockAndUpdate(base.offset(1, 0, -3), Blocks.OXEYE_DAISY.defaultBlockState());
			for (int z = -3; z <= 2; z++) {
				for (int x = -3; x <= 2; x++) {
					if (x * x + z * z + Math.floorMod(x - z, 3) < 12) {
						level.setBlockAndUpdate(base.offset(x, -1, z), VeldarBlocks.BLACKENED_EARTH.defaultBlockState());
					}
				}
			}
			setColumn(level, base);
			return base;
		});
		point(world, meadow, 1.48, 4.45, .62);
		light(world, 6000);
		stage(world, meadow, ACTIVE);
		shot(context, world, meadow, ACTIVE, "obelisk_meadow_day");
		light(world, 18000);
		shot(context, world, meadow, ACTIVE, "obelisk_meadow_night");

		BlockPos slab = meadow.east(46).above(13);
		world.getServer().runOnServer(server -> {
			ServerLevel level = world.getConnection().getServerPlayer().level();
			for (BlockPos tile : BlockPos.betweenClosed(slab.offset(-10, -1, -5), slab.offset(22, -1, 15))) {
				level.setBlockAndUpdate(tile, Blocks.CONCRETE.gray().defaultBlockState());
			}
			for (BlockPos tile : BlockPos.betweenClosed(slab.offset(-10, 0, -4), slab.offset(22, 8, -4))) {
				level.setBlockAndUpdate(tile, Blocks.CONCRETE.lightGray().defaultBlockState());
			}
			setColumn(level, slab);
		});
		light(world, 6000);
		stage(world, slab, REST);
		point(world, slab, 1.5, 4.4, .64);
		shot(context, world, slab, REST, "obelisk_static_stone");
		point(world, slab, 2.5, 4.6, 1.95);
		shot(context, world, slab, REST, "obelisk_static_crown");

		world.getServer().runOnServer(server -> {
			ServerLevel level = world.getConnection().getServerPlayer().level();
			level.setBlockAndUpdate(slab.west(2), Blocks.COBBLED_DEEPSLATE.defaultBlockState());
			level.setBlockAndUpdate(slab.west(2).above(), Blocks.STONE_BRICKS.defaultBlockState());
			level.setBlockAndUpdate(slab.east(2), Blocks.OAK_LOG.defaultBlockState());
			level.setBlockAndUpdate(slab.east(2).above(), Blocks.OAK_PLANKS.defaultBlockState());
		});
		stage(world, slab, ACTIVE);
		point(world, slab, .8, 6.4, .64);
		shot(context, world, slab, ACTIVE, "obelisk_vanilla_scale");

		Stage[] stages = {REST, WAKING, ACTIVE, BLOOM, FADING};
		world.getServer().runOnServer(server -> {
			ServerLevel level = world.getConnection().getServerPlayer().level();
			level.setBlockAndUpdate(slab.west(2).above(), Blocks.AIR.defaultBlockState());
			level.setBlockAndUpdate(slab.west(2), Blocks.AIR.defaultBlockState());
			for (int i = 1; i < stages.length; i++) setColumn(level, slab.east(i * 2));
		});
		for (int i = 0; i < stages.length; i++) stage(world, slab.east(i * 2), stages[i]);
		point(world, slab.east(4), 1.05, 9.8, .9);
		for (int i = 0; i < stages.length; i++) waitForStage(context, slab.east(i * 2), stages[i]);
		shot(context, world, slab, REST, "obelisk_lifecycle");
	}

	private static int meadowHeight(int x, int z) {
		return z >= -5 ? 0 : Math.max(0, Math.min(4, (int) (Math.sin(x * .21) * 1.6 + Math.cos(z * .26) * 1.8 + 1.5)));
	}

	private static void tree(ServerLevel level, BlockPos root, int height) {
		for (int y = 0; y < height; y++) level.setBlockAndUpdate(root.above(y), Blocks.OAK_LOG.defaultBlockState());
		var leaves = Blocks.OAK_LEAVES.defaultBlockState().setValue(LeavesBlock.PERSISTENT, true);
		for (int y = height - 2; y <= height + 1; y++) {
			int radius = y < height ? 2 : 1;
			for (int x = -radius; x <= radius; x++) {
				for (int z = -radius; z <= radius; z++) {
					BlockPos at = root.offset(x, y, z);
					if (Math.abs(x) + Math.abs(z) < radius * 2 && !level.getBlockState(at).is(Blocks.OAK_LOG)) {
						level.setBlockAndUpdate(at, leaves);
					}
				}
			}
		}
	}

	private static void setColumn(ServerLevel level, BlockPos lower) {
		var base = GravesRegistry.GRAVE_BLOCK.defaultBlockState();
		level.setBlockAndUpdate(lower, base);
		level.setBlockAndUpdate(lower.above(), base.setValue(GraveBlock.HALF, DoubleBlockHalf.UPPER));
	}

	private static void stage(TestSingleplayerContext world, BlockPos lower, Stage stage) {
		world.getServer().runOnServer(server -> server.getCommands().performPrefixedCommand(
			server.createCommandSourceStack().withSuppressedOutput(), "data merge block "
				+ lower.getX() + " " + lower.getY() + " " + lower.getZ()
				+ " {GraveState:'" + stage.state().name() + "',Power:" + stage.power() + "}"));
	}

	private static void point(TestSingleplayerContext world, BlockPos center, double x, double z, double y) {
		world.getServer().runOnServer(server -> {
			ServerPlayer player = world.getConnection().getServerPlayer();
			Vec3 base = Vec3.atBottomCenterOf(center);
			Vec3 feet = base.add(x, y, z);
			player.teleportTo(feet.x, feet.y, feet.z);
			player.lookAt(EntityAnchorArgument.Anchor.EYES, base.add(0, 1.14, 0));
		});
	}

	private static void light(TestSingleplayerContext world, int time) {
		world.getServer().runOnServer(server -> {
			var source = server.createCommandSourceStack().withSuppressedOutput();
			server.getCommands().performPrefixedCommand(source, "gamerule minecraft:advance_time false");
			server.getCommands().performPrefixedCommand(source, "time set " + time);
		});
	}

	private static void waitForStage(ClientGameTestContext context, BlockPos lower, Stage stage) {
		context.waitFor(mc -> mc.level.getBlockEntity(lower) instanceof GraveBlockEntity entity
			&& entity.getGraveState() == stage.state() && entity.getPower() == stage.power(), 100);
	}

	private static void shot(ClientGameTestContext context, TestSingleplayerContext world, BlockPos lower,
			Stage stage, String name) {
		world.getConnection().waitForChunksRender();
		waitForStage(context, lower, stage);
		context.waitTicks(12);
		if (!Files.isRegularFile(context.takeScreenshot(name))) throw new AssertionError("missing screenshot " + name);
	}

	private static void capture(ClientGameTestContext context, TestSingleplayerContext world,
			BlockPos start, GraveAppearance[] appearances, int first, int count, String name) {
		int span = (count - 1) * SPACING;
		double distance = count == 1 ? 4.9 : count == 8 ? 16.0 : 8.0;
		double offset = count == 1 ? 1.6 : distance * .17;
		world.getServer().runOnServer(server -> {
			var level = world.getConnection().getServerPlayer().level();
			for (BlockPos pos : BlockPos.betweenClosed(start.offset(-12, -1, -6), start.offset(span + 12, -1, 20))) {
				level.setBlockAndUpdate(pos, Blocks.CONCRETE.gray().defaultBlockState());
			}
			for (BlockPos pos : BlockPos.betweenClosed(start.offset(-12, 0, -4), start.offset(span + 12, 9, -4))) {
				level.setBlockAndUpdate(pos, Blocks.CONCRETE.lightGray().defaultBlockState());
			}
			var source = server.createCommandSourceStack().withSuppressedOutput();
			for (int i = 0; i < count; i++) {
				BlockPos lower = start.east(i * SPACING);
				var state = GravesRegistry.GRAVE_BLOCK.defaultBlockState().setValue(GraveBlock.APPEARANCE, appearances[first + i]);
				level.setBlockAndUpdate(lower, state);
				level.setBlockAndUpdate(lower.above(), state.setValue(GraveBlock.HALF, DoubleBlockHalf.UPPER));
				server.getCommands().performPrefixedCommand(source, "data merge block "
					+ lower.getX() + " " + lower.getY() + " " + lower.getZ() + " {GraveState:\"ROOTED\",Power:88}");
			}
			var player = world.getConnection().getServerPlayer();
			Vec3 feet = Vec3.atBottomCenterOf(start).add(span / 2.0 + offset, count == 1 ? .9 : .92, distance);
			player.teleportTo(feet.x, feet.y, feet.z);
			player.lookAt(EntityAnchorArgument.Anchor.EYES, Vec3.atBottomCenterOf(start).add(span / 2.0, 1.18, 0));
		});
		world.getConnection().waitForChunksRender();
		context.waitFor(mc -> {
			for (int i = 0; i < count; i++) {
				BlockPos lower = start.east(i * SPACING);
				if (!(mc.level.getBlockEntity(lower) instanceof GraveBlockEntity entity)
					|| entity.getGraveState() != GraveState.ROOTED || entity.getPower() != 88
					|| entity.getBlockState().getValue(GraveBlock.APPEARANCE) != appearances[first + i]
					|| !mc.level.getBlockState(lower.above()).is(GravesRegistry.GRAVE_BLOCK)) {
					return false;
				}
			}
			return true;
		}, 100);
		context.waitTicks(8);
		if (!Files.isRegularFile(context.takeScreenshot(name))) {
			throw new AssertionError("missing screenshot " + name);
		}
	}
}
