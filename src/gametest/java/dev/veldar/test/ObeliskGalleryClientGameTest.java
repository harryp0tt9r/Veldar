package dev.veldar.test;

import java.nio.file.Files;

import com.mojang.blaze3d.platform.InputConstants;

import dev.veldar.crystal.CrystalKind;
import dev.veldar.grave.BlackenedGround;
import dev.veldar.grave.ObeliskRenderer;
import dev.veldar.item.VeldarBlocks;
import eu.pb4.graves.grave.GraveState;
import eu.pb4.graves.registry.GraveAppearance;
import eu.pb4.graves.registry.GraveBlock;
import eu.pb4.graves.registry.GraveBlockEntity;
import eu.pb4.graves.registry.GravesRegistry;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.client.gametest.v1.screenshot.TestScreenshotOptions;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.SweetBerryBushBlock;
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
				GraveAppearance[] all = GraveAppearance.VOID_FORMS.toArray(GraveAppearance[]::new);
				BlockPos row = origin.east(36);
				light(world, 6000);
				capture(context, world, row, all, 0, all.length, "void_obelisks_day");
				for (int i = 0; i < all.length; i++) {
					capture(context, world, row.east(i * SPACING), all, i, 1, "void_detail_" + all[i].getSerializedName());
				}
				light(world, 18000);
				capture(context, world, row, all, 0, all.length, "void_obelisks_night");
				light(world, 6000);
				reviewBase(context, world);
				light(world, 6000);
				GraveAppearance[] original = java.util.Arrays.stream(GraveAppearance.values())
					.filter(form -> !GraveAppearance.VOID_FORMS.contains(form)).toArray(GraveAppearance[]::new);
				if (original.length != 8 || all.length != 6) throw new AssertionError("expected eight original and six Void forms");
				capture(context, world, origin.west(96), original, 0, 1, "obelisk_reference_closeup");
				capture(context, world, origin.west(96).south(48), original, 0, original.length, "obelisk_variants_all");
				capture(context, world, origin.west(96).north(48), original, 0, 4, "obelisk_variants_1_to_4");
				capture(context, world, origin.west(96).north(90), original, 4, 4, "obelisk_variants_5_to_8");
				reviewForest(context, world, origin.north(42));
				reviewStages(context, world, origin.south(45));
				reviewGroundPlants(context, world, origin.south(13).east(116));
				reviewCrystals(context, world, origin.west(40));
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
						level.setBlockAndUpdate(base.offset(x, -1, z), taintedTurf());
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
		forestRow(context, world, meadow);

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
		if (!raisedCrown(context, slab)) throw new AssertionError("base crown rises in open air");
		var ceiling = slab.above(2);
		world.getServer().runOnServer(server -> world.getConnection().getServerPlayer().level()
			.setBlockAndUpdate(ceiling, Blocks.DEEPSLATE_TILES.defaultBlockState()));
		context.waitFor(mc -> mc.level.getBlockState(ceiling).is(Blocks.DEEPSLATE_TILES), 60);
		if (raisedCrown(context, slab)) throw new AssertionError("base crown recesses below a ceiling");
		world.getServer().runOnServer(server -> world.getConnection().getServerPlayer().level()
			.setBlockAndUpdate(ceiling, Blocks.AIR.defaultBlockState()));
		context.waitFor(mc -> mc.level.getBlockState(ceiling).isAir(), 60);
		if (!raisedCrown(context, slab)) throw new AssertionError("base crown rises again");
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

	private static void forestRow(ClientGameTestContext context, TestSingleplayerContext world, BlockPos meadow) {
		var forms = GraveAppearance.VOID_FORMS;
		var start = meadow.west(5);
		world.getServer().runOnServer(server -> {
			var level = world.getConnection().getServerPlayer().level();
			level.removeBlock(meadow.above(), false);
			level.removeBlock(meadow, false);
			for (int x = -9; x <= 9; x += 3) {
				tree(level, meadow.offset(x, 0, -6), 4 + Math.floorMod(x, 4));
			}
			for (int i = 0; i < forms.size(); i++) {
				var lower = start.east(i * SPACING);
				level.setBlockAndUpdate(lower.below(), taintedTurf());
				setColumn(level, lower, forms.get(i));
			}
		});
		point(world, meadow, .35, 11.3, .76);
		for (int i = 0; i < forms.size(); i++) {
			var lower = start.east(i * SPACING);
			stage(world, lower, BLOOM);
			waitForStage(context, lower, BLOOM);
		}
		light(world, 6000);
		screenshot(context, world, "void_forest_row_day");
		light(world, 13500);
		screenshot(context, world, "void_forest_row_dusk");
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
		if (!Files.isRegularFile(context.takeScreenshot(TestScreenshotOptions.of(name).withSize(1280, 720)))) throw new AssertionError("missing screenshot " + name);
	}

	private static void capture(ClientGameTestContext context, TestSingleplayerContext world,
			BlockPos start, GraveAppearance[] appearances, int first, int count, String name) {
		int span = (count - 1) * SPACING;
		double distance = count == 1 ? 4.9 : count == 8 ? 16.0 : count == 6 ? 11.4 : 8.0;
		double offset = count == 1 ? 1.6 : distance * .11;
		world.getServer().runOnServer(server -> {
			var level = world.getConnection().getServerPlayer().level();
			for (BlockPos pos : BlockPos.betweenClosed(start.offset(-12, -1, -6), start.offset(span + 12, -1, 20))) {
				level.setBlockAndUpdate(pos, Blocks.CONCRETE.gray().defaultBlockState());
			}
			for (BlockPos pos : BlockPos.betweenClosed(start.offset(-12, 0, -4), start.offset(span + 12, 9, -4))) {
				level.setBlockAndUpdate(pos, Blocks.CONCRETE.lightGray().defaultBlockState());
			}
			for (int x = 0; x <= span; x += 4) {
				level.setBlockAndUpdate(start.offset(x, -1, 3), Blocks.SEA_LANTERN.defaultBlockState());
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
		if (!Files.isRegularFile(context.takeScreenshot(TestScreenshotOptions.of(name).withSize(1280, 720)))) {
			throw new AssertionError("missing screenshot " + name);
		}
	}

	private static boolean raisedCrown(ClientGameTestContext context, BlockPos lower) {
		return context.computeOnClient(mc -> {
			var entity = (GraveBlockEntity) mc.level.getBlockEntity(lower);
			var state = (ObeliskRenderer.State) mc.getBlockEntityRenderDispatcher().tryExtractRenderState(entity, 0.0F, null, false);
			return state.raisedCrown();
		});
	}

	private static BlockState taintedTurf() {
		return VeldarBlocks.BLACKENED_EARTH.defaultBlockState().setValue(BlackenedGround.TURF, true);
	}

	private static void reviewForest(ClientGameTestContext context, TestSingleplayerContext world, BlockPos start) {
		world.getServer().runOnServer(server -> {
			ServerLevel level = world.getConnection().getServerPlayer().level();
			for (int z = -25; z <= 11; z++) {
				for (int x = -19; x <= 19; x++) {
					BlockPos floor = start.offset(x, -1, z);
					int border = (int) (3.1 * Math.sin(z * .27) + 1.4 * Math.cos(z * .64));
					int drift = x - border;
					boolean tainted = drift > 2 || drift >= -2 && Math.floorMod(x * 7 + z * 9, 6) <= drift + 2;
					boolean bare = drift > 2 && (x >= 7 && x <= 13 && z >= 0 && z <= 5
						&& Math.abs(x - 10) + Math.abs(z - 2) < 5 || x >= 4 && x <= 10 && z < -6 && z > -13
						&& Math.abs(x - 7) + Math.abs(z + 9) < 5);
					BlockState surface = bare ? VeldarBlocks.BLACKENED_EARTH.defaultBlockState() : taintedTurf();
					level.setBlock(floor, tainted ? surface : Blocks.GRASS_BLOCK.defaultBlockState(), Block.UPDATE_CLIENTS);
					level.setBlock(floor.below(), tainted && Math.floorMod(x + z, 5) != 0 ? VeldarBlocks.BLACKENED_EARTH.defaultBlockState()
						: Blocks.DIRT.defaultBlockState(), Block.UPDATE_CLIENTS);
					if (Math.floorMod(x * 31 + z * 19, 13) < 3) {
						level.setBlock(floor.above(), (Math.floorMod(x + z, 6) == 2 ? Blocks.FERN : Blocks.SHORT_GRASS).defaultBlockState(),
							Block.UPDATE_CLIENTS);
					}
				}
			}
			for (int i = 0; i < 5; i++) {
				int z = -4 - i * 4;
				tree(level, start.offset(-4 - Math.floorMod(i * 5, 10), 0, z), 4 + i % 2);
				tree(level, start.offset(4 + Math.floorMod(i * 5, 10), 0, z - 1), 4 + (i + 1) % 2);
			}
			for (int i = 0; i < 3; i++) tree(level, start.offset((i - 1) * 7 - 1, 0, -23), 5);
			tree(level, start.offset(1, 0, -19), 6);
			tree(level, start.offset(-2, 0, -16), 5);
			setColumn(level, start.offset(2, 0, -5), GraveAppearance.FRAGMENTS);
			view(world.getConnection().getServerPlayer(), start, new Vec3(0, 3.5, 9.7), new Vec3(0, 1.4, -8));
		});
		stage(world, start.offset(2, 0, -5), BLOOM);
		shot(context, world, start.offset(2, 0, -5), BLOOM, "void_forest_transition");
		world.getServer().runOnServer(server -> view(world.getConnection().getServerPlayer(), start,
			new Vec3(1, .85, 4.6), new Vec3(1.35, .95, -5)));
		screenshot(context, world, "void_forest_path");
	}

	private static void reviewStages(ClientGameTestContext context, TestSingleplayerContext world, BlockPos start) {
		world.getServer().runOnServer(server -> {
			ServerLevel level = world.getConnection().getServerPlayer().level();
			for (BlockPos pos : BlockPos.betweenClosed(start.offset(-11, -1, -8), start.offset(11, -1, 8))) {
				level.setBlock(pos, Blocks.GRASS_BLOCK.defaultBlockState(), Block.UPDATE_CLIENTS);
			}
			for (int i = 0; i < 3; i++) {
				BlockPos center = start.east((i - 1) * 5);
				// Give the trunk and the fern the same stage, including the far row behind the tree.
				for (int z = -2; z <= 1; z++) {
					for (int x = -1; x <= 1; x++) {
						int distance = Math.abs(x) + Math.min(Math.abs(z), Math.abs(z + 1));
						if (i == 2 || distance <= i) {
							level.setBlock(center.offset(x, -1, z), taintedTurf(), Block.UPDATE_CLIENTS);
						}
					}
				}
				level.setBlockAndUpdate(center, Blocks.FERN.defaultBlockState());
				level.setBlockAndUpdate(center.north(), Blocks.OAK_LOG.defaultBlockState());
				level.setBlockAndUpdate(center.north().above(), Blocks.OAK_LEAVES.defaultBlockState().setValue(LeavesBlock.PERSISTENT, true));
			}
			view(world.getConnection().getServerPlayer(), start, new Vec3(.3, 4.5, 11.2), new Vec3(0, .4, 0));
		});
		world.getConnection().waitForChunksRender();
		for (int i = 0; i < 3; i++) {
			BlockPos center = start.east((i - 1) * 5);
			var expected = BlackenedGround.VisualStage.values()[i];
			context.waitFor(mc -> BlackenedGround.isBlackened(mc.level.getBlockState(center.below()))
				&& BlackenedGround.visualStage(mc.level, center.below()) == expected
				&& BlackenedGround.visualStage(mc.level, center.north().below()) == expected
				&& mc.level.getBlockState(center).is(Blocks.FERN), 100);
		}
		screenshot(context, world, "void_three_stages");
		// Individual views with the same camera and light.
		BlockPos exhibits = start.south(35);
		world.getServer().runOnServer(server -> {
			ServerLevel level = world.getConnection().getServerPlayer().level();
			for (BlockPos pos : BlockPos.betweenClosed(exhibits.offset(-7, -2, -4), exhibits.offset(39, -2, 8))) {
				level.setBlock(pos, Blocks.CONCRETE.gray().defaultBlockState(), Block.UPDATE_CLIENTS);
			}
			for (int i = 0; i < 6; i++) {
				BlockPos stand = exhibits.east(i * 7);
				for (BlockPos pos : BlockPos.betweenClosed(stand.offset(-1, -1, -1), stand.offset(1, -1, 1))) {
					level.setBlockAndUpdate(pos, taintedTurf());
				}
			}
			BlockState[] blocks = { Blocks.OAK_LOG.defaultBlockState(),
				Blocks.BIRCH_LEAVES.defaultBlockState().setValue(LeavesBlock.PERSISTENT, true),
				taintedTurf(), VeldarBlocks.BLACKENED_EARTH.defaultBlockState(), Blocks.FERN.defaultBlockState(),
				VeldarBlocks.BLACKENED_STONE.defaultBlockState() };
			for (int i = 0; i < blocks.length; i++) {
				BlockPos stand = exhibits.east(i * 7);
				level.setBlockAndUpdate(stand, blocks[i]);
				if (i == 0) level.setBlockAndUpdate(stand.above(), Blocks.SPRUCE_LOG.defaultBlockState());
			}
		});
		String[] names = { "log", "leaves", "turf", "soil", "plant", "rock" };
		for (int i = 0; i < names.length; i++) {
			BlockPos stand = exhibits.east(i * 7);
			world.getServer().runOnServer(server -> view(world.getConnection().getServerPlayer(), stand,
				new Vec3(2.3, .5, 3), new Vec3(0, .5, 0)));
			screenshot(context, world, "void_material_" + names[i]);
		}
	}

	private static void reviewGroundPlants(ClientGameTestContext context, TestSingleplayerContext world, BlockPos start) {
		world.getServer().runOnServer(server -> {
			ServerLevel level = world.getConnection().getServerPlayer().level();
			for (BlockPos floor : BlockPos.betweenClosed(start.offset(-9, -1, -5), start.offset(9, -1, 6))) {
				level.setBlock(floor, taintedTurf(), Block.UPDATE_CLIENTS);
			}
			BlockState[] display = {
				Blocks.SHORT_GRASS.defaultBlockState(), Blocks.TALL_DRY_GRASS.defaultBlockState(),
				Blocks.POPPY.defaultBlockState(), Blocks.RED_TULIP.defaultBlockState(), Blocks.OXEYE_DAISY.defaultBlockState(),
				Blocks.BUSH.defaultBlockState(), Blocks.DEAD_BUSH.defaultBlockState(), Blocks.FIREFLY_BUSH.defaultBlockState(),
				Blocks.SWEET_BERRY_BUSH.defaultBlockState().setValue(SweetBerryBushBlock.AGE, 3), Blocks.FLOWERING_AZALEA.defaultBlockState()
			};
			for (int i = 0; i < display.length; i++) {
				BlockPos plant = start.offset(i - 5, 0, i % 2);
				if (i == 3 || i == 5) level.setBlock(plant.below(), Blocks.DIRT.defaultBlockState(), Block.UPDATE_CLIENTS);
				level.setBlock(plant, display[i], Block.UPDATE_CLIENTS);
				level.setBlock(plant.north(2), display[i], Block.UPDATE_CLIENTS);
			}
			DoublePlantBlock.placeAt(level, Blocks.SUNFLOWER.defaultBlockState(), start.offset(-2, 0, -3), Block.UPDATE_CLIENTS);
			DoublePlantBlock.placeAt(level, Blocks.PEONY.defaultBlockState(), start.offset(1, 0, -3), Block.UPDATE_CLIENTS);
			view(world.getConnection().getServerPlayer(), start, new Vec3(1, 2.5, 9), new Vec3(0, .55, -.5));
		});
		screenshot(context, world, "void_ground_plants");
	}

	private static void reviewCrystals(ClientGameTestContext context, TestSingleplayerContext world, BlockPos start) {
		world.getServer().runOnServer(server -> {
			ServerLevel level = world.getConnection().getServerPlayer().level();
			for (BlockPos pos : BlockPos.betweenClosed(start.offset(-10, -1, -5), start.offset(10, -1, 10))) {
				level.setBlockAndUpdate(pos, Blocks.SMOOTH_STONE.defaultBlockState());
			}
			setColumn(level, start.west(4), GraveAppearance.FRAGMENTS);
			int x = -1;
			for (CrystalKind crystal : CrystalKind.values()) {
				level.setBlockAndUpdate(start.east(x), Blocks.TUFF.defaultBlockState());
				level.setBlockAndUpdate(start.east(x).above(), crystal.druse().defaultBlockState());
				x++;
			}
			view(world.getConnection().getServerPlayer(), start, new Vec3(.3, 1.0, 8.0), new Vec3(0, .9, 0));
		});
		stage(world, start.west(4), BLOOM);
		shot(context, world, start.west(4), BLOOM, "void_vs_natural_crystals");
	}

	private static void setColumn(ServerLevel level, BlockPos lower, GraveAppearance appearance) {
		var base = GravesRegistry.GRAVE_BLOCK.defaultBlockState().setValue(GraveBlock.APPEARANCE, appearance);
		level.setBlockAndUpdate(lower, base);
		level.setBlockAndUpdate(lower.above(), base.setValue(GraveBlock.HALF, DoubleBlockHalf.UPPER));
	}

	private static void view(ServerPlayer player, BlockPos center, Vec3 feet, Vec3 aim) {
		Vec3 base = Vec3.atBottomCenterOf(center);
		Vec3 position = base.add(feet);
		player.teleportTo(position.x, position.y, position.z);
		player.lookAt(EntityAnchorArgument.Anchor.EYES, base.add(aim));
	}

	private static void screenshot(ClientGameTestContext context, TestSingleplayerContext world, String name) {
		world.getConnection().waitForChunksRender();
		context.waitTicks(12);
		if (!Files.isRegularFile(context.takeScreenshot(TestScreenshotOptions.of(name).withSize(1280, 720)))) throw new AssertionError("missing screenshot " + name);
	}

}
