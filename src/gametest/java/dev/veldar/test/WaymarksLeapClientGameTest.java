package dev.veldar.test;

import java.nio.file.Files;
import java.util.List;

import net.minecraft.client.CameraType;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;

import dev.veldar.Veldar;
import dev.veldar.client.ClientSigns;
import dev.veldar.client.SignRow;
import dev.veldar.client.VeldarKeys;
import dev.veldar.cooldown.CooldownService;
import dev.veldar.data.VeldarAttachments;
import dev.veldar.item.VeldarItems;
import dev.veldar.mana.ManaService;
import dev.veldar.master.MasterService;
import dev.veldar.master.Masters;
import dev.veldar.sign.Sign;
import dev.veldar.sign.SignIds;
import dev.veldar.starfall.CatchFall;
import dev.veldar.trail.TrailMemory;

@SuppressWarnings("UnstableApiUsage")
public final class WaymarksLeapClientGameTest implements FabricClientGameTest {
	@Override
	public void runTest(ClientGameTestContext context) {
		boolean autoJump = context.computeOnClient(mc -> mc.options.autoJump().get());
		try (TestSingleplayerContext world = context.worldBuilder().create()) {
			world.getConnection().waitForChunksRender();
			BlockPos origin = prepareScene(world);
			context.waitFor(mc -> VeldarKeys.gateOpen(mc) && mc.player.onGround() && mc.player.blockPosition().equals(origin)
				&& mc.player.getItemBySlot(EquipmentSlot.LEGS).is(VeldarItems.STORM_PETREL), 80);
			context.runOnClient(mc -> {
				mc.options.autoJump().set(false);
				mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
				mc.gui.hud.getChat().clearMessages(false);
			});
			road(context, world, origin);
			blockedStep(context, world, origin.west(4), "a one-block rise under a low ceiling");
			blockedStep(context, world, origin.west(2), "a two-block wall");
			leap(context, world, origin);
		} finally {
			context.runOnClient(mc -> {
				mc.options.autoJump().set(autoJump);
				mc.options.setCameraType(CameraType.FIRST_PERSON);
			});
		}
	}

	private static BlockPos prepareScene(TestSingleplayerContext world) {
		return world.getServer().computeOnServer(server -> {
			ServerPlayer player = world.getConnection().getServerPlayer();
			player.setGameMode(GameType.SURVIVAL);
			BlockPos origin = player.blockPosition().above(24);
			var level = player.level();
			for (BlockPos floor : BlockPos.betweenClosed(origin.offset(-6, -1, -6), origin.offset(13, -1, 63))) {
				level.setBlockAndUpdate(floor, floor.getZ() < origin.getZ() + 7 ? Blocks.GRASS_BLOCK.defaultBlockState()
					: Blocks.STONE.defaultBlockState());
			}
			for (BlockPos step : BlockPos.betweenClosed(origin.offset(-1, 0, 7), origin.offset(1, 0, 12))) {
				level.setBlockAndUpdate(step, Blocks.POLISHED_DEEPSLATE.defaultBlockState());
			}
			level.setBlockAndUpdate(roadView(origin).below(), Blocks.STONE.defaultBlockState());
			level.setBlockAndUpdate(origin.west(4).south(4), Blocks.STONE.defaultBlockState());
			for (int z = 3; z <= 5; z++) level.setBlockAndUpdate(origin.west(4).south(z).above(2), Blocks.STONE.defaultBlockState());
			level.setBlockAndUpdate(origin.west(2).south(4), Blocks.STONE.defaultBlockState());
			level.setBlockAndUpdate(origin.west(2).south(4).above(), Blocks.STONE.defaultBlockState());
			for (BlockPos roof : BlockPos.betweenClosed(origin.offset(6, 2, 6), origin.offset(11, 2, 10))) {
				level.setBlockAndUpdate(roof, Blocks.POLISHED_DEEPSLATE.defaultBlockState());
			}
			for (BlockPos wall : BlockPos.betweenClosed(origin.offset(10, 0, 6), origin.offset(10, 1, 10))) {
				level.setBlockAndUpdate(wall, Blocks.POLISHED_DEEPSLATE.defaultBlockState());
			}
			teleport(player, origin);
			player.setItemSlot(EquipmentSlot.LEGS, master(player, "storm_petrel"));
			ChillTestUtil.credits(player, 40);
			ManaService.fill(player);
			return origin;
		});
	}

	private static void road(ClientGameTestContext context, TestSingleplayerContext world, BlockPos origin) {
		context.getInput().lookAt(0F, 13F);
		context.getInput().holdKey(options -> options.keyUp);
		try {
			context.waitTicks(45);
			check(context.computeOnClient(mc -> mc.player.getZ() > origin.getZ() + 6 && mc.player.getZ() < origin.getZ() + 7
				&& Math.abs(mc.player.getY() - origin.getY()) < .01), "ordinary W reaches the same one-block rise but cannot walk up");
		} finally {
			context.getInput().releaseKey(options -> options.keyUp);
		}
		resetRun(context, world, origin);
		context.getInput().lookAt(0F, 13F);
		startRun(context);
		context.getInput().holdKey(options -> options.keyUp);
		try {
			context.waitFor(mc -> mc.player.getZ() >= origin.getZ() + 8.5 && mc.player.onGround(), 55);
			check(context.computeOnClient(mc -> Math.abs(mc.player.getY() - origin.getY() - 1) < .01),
				"running W climbed the full block without a jump");
			context.waitFor(mc -> mc.player.getZ() >= origin.getZ() + 15.0 && mc.player.onGround(), 40);
			check(context.computeOnClient(mc -> Math.abs(mc.player.getY() - origin.getY()) < .01),
				"running off the ledge lands naturally one block lower");
		} finally {
			context.getInput().releaseKey(options -> options.keyUp);
		}
		TestUtil.Connected connection = world.getServer().computeOnServer(server -> {
			ServerPlayer wearer = world.getConnection().getServerPlayer();
			var viewer = TestUtil.connect(wearer.level(), Vec3.atBottomCenterOf(origin.south(9).above()), "RoadGuest");
			viewer.player().setGameMode(GameType.SURVIVAL);
			viewer.player().connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
			viewer.player().setOnGround(true);
			return viewer;
		});
		try {
			BlockPos view = roadView(origin);
			world.getServer().runOnServer(server -> teleport(world.getConnection().getServerPlayer(), view));
			context.waitFor(mc -> mc.player.onGround() && mc.player.blockPosition().equals(view), 60);
			context.runOnClient(mc -> {
				mc.options.setCameraType(CameraType.FIRST_PERSON);
				mc.gui.hud.getChat().clearMessages(false);
			});
			context.getInput().lookAt(90F, 42F);
			context.waitTicks(15);
			shot(context, "waymarks_road");
			context.runOnClient(mc -> mc.options.setCameraType(CameraType.THIRD_PERSON_BACK));
			world.getServer().runOnServer(server -> {
				ServerPlayer wearer = world.getConnection().getServerPlayer();
				check(VeldarAttachments.runtime(wearer).lastReport().fired().equals(List.of(Veldar.id("waymarks"))), "real Z started the run");
				var marks = TrailMemory.marksOf(server, wearer.getUUID());
				check(marks.stream().anyMatch(mark -> mark.kind().equals("start")
					&& mark.pos().distanceToSqr(Vec3.atBottomCenterOf(origin)) < 1),
					"the fresh grass start is decorated");
				check(marks.stream().anyMatch(mark -> !mark.kind().equals("start") && mark.pos().y < origin.getY() + 1)
					&& marks.stream().anyMatch(mark -> !mark.kind().equals("start") && mark.pos().y > origin.getY() + 1),
					"directed marks are present on both grass and stone");
				check(Math.abs(speedRatio(connection.player()) - 1.25) < 1E-5, "a second player received +25%");
				teleport(connection.player(), origin.south(9).east(3));
				teleport(wearer, origin.south(9).above());
			});
			context.waitFor(mc -> mc.player.onGround() && mc.player.blockPosition().equals(origin.south(9).above())
				&& Math.abs(mc.player.getAttributeValue(Attributes.MOVEMENT_SPEED)
					/ mc.player.getAttributeBaseValue(Attributes.MOVEMENT_SPEED) - 1.25) < 1E-5
				&& ClientSigns.get().stream().anyMatch(shown -> shown.sign().id().equals(SignIds.WAYMARKS)
					&& shown.sign().remaining() > 23800 && SignRow.spriteOf(shown.sign()).equals(Veldar.id("sign/waymarks"))), 60);
			world.getServer().runOnServer(server -> {
				ServerPlayer wearer = world.getConnection().getServerPlayer();
				check(Math.abs(speedRatio(wearer) - 1.25) < 1E-5, "the owner receives the shared bonus after stopping the personal run");
				check(Math.abs(speedRatio(connection.player()) - 1) < 1E-5, "the guest outside the road has ordinary speed");
			});
		} finally {
			world.getServer().runOnServer(server -> connection.leave());
		}
	}

	private static BlockPos roadView(BlockPos origin) {
		return origin.east(9).south(7).above(7);
	}

	private static void blockedStep(ClientGameTestContext context, TestSingleplayerContext world, BlockPos origin, String obstacle) {
		resetRun(context, world, origin);
		context.getInput().lookAt(0F, 0F);
		startRun(context);
		context.getInput().holdKey(options -> options.keyUp);
		try {
			context.waitTicks(28);
			check(context.computeOnClient(mc -> mc.player.getZ() > origin.getZ() + 3 && mc.player.getZ() < origin.getZ() + 4
				&& Math.abs(mc.player.getY() - origin.getY()) < .01), "the run stops at " + obstacle);
		} finally {
			context.getInput().releaseKey(options -> options.keyUp);
		}
	}

	private static void resetRun(ClientGameTestContext context, TestSingleplayerContext world, BlockPos origin) {
		world.getServer().runOnServer(server -> {
			ServerPlayer player = world.getConnection().getServerPlayer();
			CooldownService.resetAll(player);
			ManaService.fill(player);
			teleport(player, origin);
		});
		context.waitFor(mc -> mc.player.onGround() && mc.player.blockPosition().equals(origin), 60);
		context.waitTicks(3);
	}

	private static void startRun(ClientGameTestContext context) {
		context.getInput().pressKey(VeldarKeys.ARMOR);
		context.waitFor(mc -> Math.abs(mc.player.getAttributeValue(Attributes.STEP_HEIGHT) - 1.0) < 1E-6
			&& Math.abs(mc.player.getAttributeValue(Attributes.MOVEMENT_SPEED)
				/ mc.player.getAttributeBaseValue(Attributes.MOVEMENT_SPEED) - 1.4) < 1E-5
			&& ClientSigns.get().stream().anyMatch(shown -> shown.sign().id().equals(SignIds.WAYMARKS_RUN)), 30);
	}

	private static void leap(ClientGameTestContext context, TestSingleplayerContext world, BlockPos origin) {
		BlockPos runway = origin.east(3).south(8);
		world.getServer().runOnServer(server -> {
			ServerPlayer player = world.getConnection().getServerPlayer();
			CooldownService.resetAll(player);
			player.setItemSlot(EquipmentSlot.FEET, master(player, "starfall"));
			ManaService.fill(player);
			teleport(player, runway);
		});
		context.waitFor(mc -> mc.player.blockPosition().equals(runway) && mc.player.onGround()
			&& mc.player.getItemBySlot(EquipmentSlot.FEET).is(VeldarItems.STARFALL), 60);
		context.getInput().lookAt(0F, 10F);
		context.waitTicks(3);
		float health = context.computeOnClient(mc -> mc.player.getHealth());
		context.getInput().pressKey(VeldarKeys.ARMOR);
		context.waitFor(mc -> mc.player.getY() > runway.getY() + 4.8, 50);
		shot(context, "leap_airborne");
		context.waitFor(mc -> mc.player.onGround() && starCount() == 1, 60);
		context.waitTicks(3);
		check(context.computeOnClient(mc -> {
			double distance = mc.player.getZ() - (runway.getZ() + 0.5);
			return distance >= 13 && distance <= 18 && mc.player.getHealth() == health;
		}), "a free leap went roughly fifteen blocks along the ground and landed unharmed");
		world.getServer().runOnServer(server -> {
			ServerPlayer player = world.getConnection().getServerPlayer();
			check(VeldarAttachments.runtime(player).lastReport().fired().equals(List.of(Veldar.id("waymarks"), Veldar.id("leap"))),
				"real Z fired the run and then the leap");
			var marks = CatchFall.marksOf(player);
			check(marks.size() == 1 && marks.getFirst().kind().equals(CatchFall.SMALL), "the first landing made a single small star");
		});
		shot(context, "leap_landed");

		BlockPos underRoof = origin.east(7).south(8);
		world.getServer().runOnServer(server -> {
			ServerPlayer player = world.getConnection().getServerPlayer();
			player.setItemSlot(EquipmentSlot.LEGS, ItemStack.EMPTY);
			CooldownService.resetAll(player);
			ManaService.fill(player);
			teleport(player, underRoof);
		});
		context.waitFor(mc -> mc.player.blockPosition().equals(underRoof) && mc.player.onGround(), 60);
		context.getInput().lookAt(-90F, 0F);
		context.waitTicks(3);
		context.getInput().pressKey(VeldarKeys.ARMOR);
		context.waitFor(mc -> mc.player.onGround() && starCount() == 2, 60);
		check(context.computeOnClient(mc -> mc.player.getX() < origin.getX() + 10 && mc.player.getHealth() == health),
			"the obstructed leap stayed short of the wall and still landed unharmed");
		shot(context, "leap_under_roof");
	}

	private static int starCount() {
		return ClientSigns.get().stream().map(ClientSigns.Shown::sign).filter(sign -> sign.id().equals(SignIds.CATCH_FALL))
			.mapToInt(Sign::number).findFirst().orElse(0);
	}

	private static double speedRatio(ServerPlayer player) {
		return player.getAttributeValue(Attributes.MOVEMENT_SPEED) / player.getAttributeBaseValue(Attributes.MOVEMENT_SPEED);
	}

	private static void teleport(ServerPlayer player, BlockPos cell) {
		Vec3 at = Vec3.atBottomCenterOf(cell);
		player.teleportTo(at.x, at.y, at.z);
	}

	private static ItemStack master(ServerPlayer player, String id) {
		return MasterService.reissue(player.level().getServer(), Masters.byId(Veldar.id(id)).orElseThrow(), player.nameAndId(), 2).stack();
	}

	private static void shot(ClientGameTestContext context, String name) {
		check(Files.isRegularFile(context.takeScreenshot(name)), "saved " + name);
	}

	private static void check(boolean passed, String message) {
		if (!passed) throw new AssertionError(message);
	}
}
