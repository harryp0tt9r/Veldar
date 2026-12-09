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

@SuppressWarnings("UnstableApiUsage")
public final class WaymarksLeapClientGameTest implements FabricClientGameTest {
	@Override
	public void runTest(ClientGameTestContext context) {
		try (TestSingleplayerContext world = context.worldBuilder().create()) {
			world.getConnection().waitForChunksRender();
			BlockPos origin = prepareScene(world);
			context.waitFor(mc -> VeldarKeys.gateOpen(mc) && mc.player.onGround() && mc.player.blockPosition().equals(origin)
				&& mc.player.getItemBySlot(EquipmentSlot.LEGS).is(VeldarItems.STORM_PETREL), 80);
			context.runOnClient(mc -> {
				mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
				mc.gui.hud.getChat().clearMessages(false);
			});
			road(context, world, origin);
			leap(context, world, origin);
		} finally {
			context.runOnClient(mc -> mc.options.setCameraType(CameraType.FIRST_PERSON));
		}
	}

	private static BlockPos prepareScene(TestSingleplayerContext world) {
		return world.getServer().computeOnServer(server -> {
			ServerPlayer player = world.getConnection().getServerPlayer();
			player.setGameMode(GameType.SURVIVAL);
			BlockPos origin = player.blockPosition().above(24);
			var level = player.level();
			for (BlockPos floor : BlockPos.betweenClosed(origin.offset(-6, -1, -6), origin.offset(13, -1, 63))) {
				level.setBlockAndUpdate(floor, Blocks.POLISHED_DEEPSLATE.defaultBlockState());
			}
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
			context.waitFor(mc -> mc.player.getZ() >= origin.getZ() + 31.5, 230);
		} finally {
			context.getInput().releaseKey(options -> options.keyUp);
		}
		context.waitTicks(4);
		TestUtil.Connected connection = world.getServer().computeOnServer(server -> {
			ServerPlayer wearer = world.getConnection().getServerPlayer();
			var viewer = TestUtil.connect(wearer.level(), Vec3.atBottomCenterOf(origin.south(22)), "RoadGuest");
			viewer.player().setGameMode(GameType.SURVIVAL);
			viewer.player().connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
			viewer.player().setOnGround(true);
			return viewer;
		});
		try {
			// Turn back to see the line of dust on the cells just walked.
			context.getInput().lookAt(176F, 22F);
			context.waitTicks(3);
			context.getInput().pressKey(VeldarKeys.ARMOR);
			context.waitFor(mc -> ClientSigns.get().stream().anyMatch(shown -> shown.sign().id().equals(SignIds.WAYMARKS)
				&& shown.sign().remaining() > 23900 && SignRow.spriteOf(shown.sign()).equals(Veldar.id("sign/waymarks"))), 60);
			context.waitTicks(12);
			shot(context, "waymarks_road");
			world.getServer().runOnServer(server -> {
				ServerPlayer wearer = world.getConnection().getServerPlayer();
				check(VeldarAttachments.runtime(wearer).lastReport().fired().equals(List.of(Veldar.id("waymarks"))), "Z placed the road");
				check(Math.abs(speedRatio(connection.player()) - 1.25) < 1E-5, "a second player received +25%");
				teleport(connection.player(), origin.south(22).east(3));
			});
			context.waitTicks(25);
			world.getServer().runOnServer(server -> {
				ServerPlayer guest = connection.player();
				double ratio = speedRatio(guest);
				check(Math.abs(ratio - 1) < 1E-5, "guest off the road at " + guest.position() + ", speed ratio " + ratio);
			});
		} finally {
			world.getServer().runOnServer(server -> connection.leave());
		}
	}

	private static void leap(ClientGameTestContext context, TestSingleplayerContext world, BlockPos origin) {
		BlockPos runway = origin.east(3).south(8);
		world.getServer().runOnServer(server -> {
			ServerPlayer player = world.getConnection().getServerPlayer();
			player.setItemSlot(EquipmentSlot.LEGS, ItemStack.EMPTY);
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
			var marks = CatchFall.marksOf(world.getConnection().getServerPlayer());
			check(marks.size() == 1 && marks.getFirst().kind().equals(CatchFall.SMALL), "the first landing made a single small star");
		});
		shot(context, "leap_landed");

		BlockPos underRoof = origin.east(7).south(8);
		world.getServer().runOnServer(server -> {
			ServerPlayer player = world.getConnection().getServerPlayer();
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
