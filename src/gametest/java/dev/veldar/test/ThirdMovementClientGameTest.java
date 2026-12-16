package dev.veldar.test;

import static dev.veldar.test.ThirdPowerClientTestSupport.awaitCooldown;
import static dev.veldar.test.ThirdPowerClientTestSupport.check;
import static dev.veldar.test.ThirdPowerClientTestSupport.give;
import static dev.veldar.test.ThirdPowerClientTestSupport.shot;
import static dev.veldar.test.ThirdPowerClientTestSupport.stand;

import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.client.gametest.v1.world.TestWorldSave;

import dev.veldar.Veldar;
import dev.veldar.client.ClientSigns;
import dev.veldar.client.ClientStarRoad;
import dev.veldar.client.VeldarKeys;
import dev.veldar.cooldown.CooldownService;
import dev.veldar.data.VeldarAttachments;
import dev.veldar.item.VeldarBlocks;
import dev.veldar.item.VeldarComponents;
import dev.veldar.data.HearthData;
import dev.veldar.channel.PersonalAnchor;
import dev.veldar.item.VeldarItems;
import dev.veldar.mana.ManaService;
import dev.veldar.mana.reserve.ReserveSources;

/** Stage-III movement from the same keys and equipment used in survival. */
@SuppressWarnings("UnstableApiUsage")
public final class ThirdMovementClientGameTest implements FabricClientGameTest {

	@Override
	public void runTest(ClientGameTestContext context) {
		TestWorldSave save;
		BlockPos start;
		try (TestSingleplayerContext world = context.worldBuilder().create()) {
			world.getConnection().waitForChunksRender();
			start = prepare(world);
			plant(context, world, start);
			plant(context, world, start.south(9));
			save = world.getWorldSave();
		}
		try (TestSingleplayerContext world = save.open()) {
			world.getConnection().waitForChunksRender();
			fly(context, world, start, start.south(9));
			blockedFlights(context, world, start, start.south(9));
			bounceWithoutBoots(context, world, start);
			relay(context, world, start.east(5));
			flare(context, world, start.east(10));
		}
	}

	private static BlockPos prepare(TestSingleplayerContext world) {
		return world.getServer().computeOnServer(server -> {
			var player = world.getConnection().getServerPlayer();
			BlockPos start = player.blockPosition().above(22);
			for (BlockPos floor : BlockPos.betweenClosed(start.offset(-5, -1, -5), start.offset(16, -1, 18))) {
				player.level().setBlockAndUpdate(floor, Blocks.DEEPSLATE_TILES.defaultBlockState());
			}
			for (BlockPos footing : new BlockPos[]{start.below(), start.south(9).below()}) {
				player.level().setBlockAndUpdate(footing, Blocks.SMOOTH_QUARTZ.defaultBlockState());
			}
			server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "time set 10500");
			server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "weather clear");
			server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "gamerule minecraft:spawn_mobs false");
			player.setGameMode(GameType.SURVIVAL);
			ReserveSources.awardAnchor(player);
			ChillTestUtil.credits(player, 40);
			give(world, VeldarItems.STARFALL, "starfall", EquipmentSlot.FEET);
			return start;
		});
	}

	private static void plant(ClientGameTestContext context, TestSingleplayerContext world, BlockPos starFeet) {
		BlockPos footing = starFeet.below();
		world.getServer().runOnServer(server -> {
			var player = world.getConnection().getServerPlayer();
			CooldownService.resetAll(player);
			ManaService.fill(player);
		});
		stand(context, world, starFeet.north(3));
		context.runOnClient(mc -> mc.player.lookAt(EntityAnchorArgument.Anchor.EYES,
			Vec3.atBottomCenterOf(starFeet).subtract(0, .02, 0)));
		context.waitFor(mc -> mc.player.getItemBySlot(EquipmentSlot.FEET).is(VeldarItems.STARFALL)
			&& mc.hitResult instanceof BlockHitResult hit && hit.getDirection() == Direction.UP
			&& hit.getBlockPos().equals(footing), 60);
		context.getInput().pressKey(VeldarKeys.THIRD);
		awaitCooldown(context, world, "star_road");
	}

	private static void fly(ClientGameTestContext context, TestSingleplayerContext world, BlockPos start, BlockPos end) {
		stand(context, world, start);
		lookAlongRoad(context, end);
		shot(context, "stage8a_star_road_preview");
		float health = context.computeOnClient(mc -> mc.player.getHealth());
		jump(context);
		context.waitFor(mc -> {
			var feet = ClientStarRoad.cameraFeet(mc.player);
			double cameraZ = mc.gameRenderer.mainCamera().position().z;
			return feet != null && cameraZ > start.getZ() + 1
				&& cameraZ < mc.player.getZ() - .025 && feet.z <= mc.player.getZ();
		}, 60);
		context.waitFor(mc -> mc.player.getY() > start.getY() + 1.3, 60);
		context.waitFor(mc -> mc.player.blockPosition().equals(end) && mc.player.onGround(), 100);
		context.waitTicks(5);
		check(context.computeOnClient(mc -> mc.player.getHealth() == health && mc.player.blockPosition().equals(end)),
			"the persisted stars carry the player safely to the selected landing");
		check(context.computeOnClient(mc -> ClientStarRoad.cameraFeet(mc.player) == null),
			"the landing returns the camera to ordinary movement");
	}

	private static void blockedFlights(ClientGameTestContext context, TestSingleplayerContext world, BlockPos start, BlockPos end) {
		BlockPos fence = start.south();
		BlockPos ceiling = start.south(2).above(3);
		rejectJump(context, world, start, end, fence, Blocks.OAK_FENCE.defaultBlockState());
		rejectJump(context, world, start, end, ceiling, Blocks.DEEPSLATE_TILES.defaultBlockState());

		stand(context, world, start);
		lookAlongRoad(context, end);
		float health = context.computeOnClient(mc -> mc.player.getHealth());
		jump(context);
		context.waitFor(mc -> mc.player.getY() > start.getY() + 1.3, 40);
		BlockPos barrier = start.south(6);
		world.getServer().runOnServer(server -> {
			var level = world.getConnection().getServerPlayer().level();
			for (int y = 0; y < 4; y++) level.setBlockAndUpdate(barrier.above(y), Blocks.DEEPSLATE_TILES.defaultBlockState());
		});
		context.waitFor(mc -> mc.player.onGround() && mc.player.getZ() > start.getZ() + 1
			&& mc.player.getZ() < barrier.getZ(), 80);
		BlockPos stopped = context.computeOnClient(mc -> mc.player.blockPosition());
		context.waitTicks(8);
		check(context.computeOnClient(mc -> mc.player.blockPosition().equals(stopped) && mc.player.getHealth() == health),
			"a wall built midflight stops the active impulse on the near side");
		check(context.computeOnClient(mc -> ClientStarRoad.cameraFeet(mc.player) == null),
			"the camera stops with the interrupted flight");
	}

	private static void rejectJump(ClientGameTestContext context, TestSingleplayerContext world, BlockPos start, BlockPos end,
			BlockPos obstacle, BlockState state) {
		world.getServer().runOnServer(server -> world.getConnection().getServerPlayer().level().setBlockAndUpdate(obstacle, state));
		stand(context, world, start);
		lookAlongRoad(context, end);
		jump(context);
		context.waitTicks(30);
		check(context.computeOnClient(mc -> mc.player.blockPosition().equals(start) && mc.player.onGround()),
			"the road rejects the blocked arc at " + obstacle);
		world.getServer().runOnServer(server -> world.getConnection().getServerPlayer().level()
			.setBlockAndUpdate(obstacle, Blocks.AIR.defaultBlockState()));
	}

	private static void lookAlongRoad(ClientGameTestContext context, BlockPos end) {
		context.runOnClient(mc -> mc.player.lookAt(EntityAnchorArgument.Anchor.EYES, Vec3.atBottomCenterOf(end).add(0, .3, 0)));
		context.waitTicks(12);
	}

	private static void jump(ClientGameTestContext context) {
		context.getInput().holdKey(options -> options.keyJump);
		try {
			context.waitTicks(4);
		} finally {
			context.getInput().releaseKey(options -> options.keyJump);
		}
	}

	private static void bounceWithoutBoots(ClientGameTestContext context, TestSingleplayerContext world, BlockPos star) {
		float health = context.computeOnClient(mc -> mc.player.getHealth());
		world.getServer().runOnServer(server -> {
			var player = world.getConnection().getServerPlayer();
			player.setItemSlot(EquipmentSlot.FEET, ItemStack.EMPTY);
			Vec3 at = Vec3.atBottomCenterOf(star.above(8));
			player.teleportTo(at.x, at.y, at.z);
		});
		context.waitFor(mc -> mc.player.getY() > star.getY() + 5 && mc.player.getItemBySlot(EquipmentSlot.FEET).isEmpty(), 60);
		context.waitFor(mc -> mc.player.getY() < star.getY() + 1.8, 60);
		context.waitFor(mc -> mc.player.getY() > star.getY() + 2.5, 60);
		check(context.computeOnClient(mc -> mc.player.getHealth() == health), "a permanent star bounces a player without the boots safely");
	}

	private static void relay(ClientGameTestContext context, TestSingleplayerContext world, BlockPos start) {
		world.getServer().runOnServer(server -> {
			var player = world.getConnection().getServerPlayer();
			player.setItemSlot(EquipmentSlot.FEET, ItemStack.EMPTY);
			give(world, VeldarItems.STORM_PETREL, "storm_petrel", EquipmentSlot.LEGS);
			ManaService.fill(player);
		});
		stand(context, world, start);
		context.waitFor(mc -> mc.player.getItemBySlot(EquipmentSlot.LEGS).is(VeldarItems.STORM_PETREL), 60);
		context.getInput().lookAt(0F, 15F);
		context.getInput().pressKey(VeldarKeys.ARMOR);
		context.waitFor(mc -> ClientSigns.get().stream().anyMatch(sign -> sign.sign().id().equals(Veldar.id("waymarks_run"))), 60);
		context.getInput().holdKey(options -> options.keyUp);
		try {
			context.waitFor(mc -> mc.player.getZ() > start.getZ() + 6, 55);
		} finally {
			context.getInput().releaseKey(options -> options.keyUp);
		}
		context.waitTicks(6);
		context.getInput().pressKey(VeldarKeys.THIRD);
		awaitCooldown(context, world, "relay");
		context.waitFor(mc -> ClientSigns.get().stream().anyMatch(sign -> sign.sign().id().equals(Veldar.id("relay"))), 60);
		context.getInput().lookAt(180F, 35F);
		shot(context, "stage8a_relay_on_waymarks");
	}

	private static void flare(ClientGameTestContext context, TestSingleplayerContext world, BlockPos start) {
		BlockPos anchor = start.south(6);
		world.getServer().runOnServer(server -> {
			var player = world.getConnection().getServerPlayer();
			player.setItemSlot(EquipmentSlot.LEGS, ItemStack.EMPTY);
			give(world, VeldarItems.LODESTAR, "lodestar", EquipmentSlot.MAINHAND);
			check(TestUtil.command(server, server.createCommandSourceStack(), "veldar tune lodestar veldar:lodestar_anchor").succeeded(),
				"the operator grant enables the stage-II anchor refinement for the scenario");
			player.level().setBlockAndUpdate(anchor, VeldarBlocks.LAST_HEARTH.defaultBlockState());
			HearthData.get(server).register(new PersonalAnchor.Binding(player.getUUID(), net.minecraft.core.GlobalPos.of(player.level().dimension(), anchor)));
			ManaService.fill(player);
		});
		stand(context, world, anchor.north(2));
		context.getInput().lookAt(anchor);
		context.waitFor(mc -> mc.player.getItemInHand(InteractionHand.MAIN_HAND).is(VeldarItems.LODESTAR)
			&& mc.hitResult instanceof BlockHitResult hit && hit.getBlockPos().equals(anchor), 60);
		context.getInput().holdKey(options -> options.keyShift);
		try {
			context.waitTicks(3);
			context.getInput().pressKey(options -> options.keyUse);
			context.waitFor(mc -> mc.player.getMainHandItem().has(VeldarComponents.PERSONAL_ANCHOR), 50);
		} finally {
			context.getInput().releaseKey(options -> options.keyShift);
		}
		stand(context, world, start);
		context.getInput().lookAt(28F, 0F);
		context.getInput().pressKey(VeldarKeys.THIRD);
		awaitCooldown(context, world, "flare");
		context.waitTicks(18);
		shot(context, "stage8a_flare_to_second_hearth");
		world.getServer().runOnServer(server -> {
			var player = world.getConnection().getServerPlayer();
			check(player.blockPosition().equals(start)
				&& VeldarAttachments.runtime(player).lastReport().fired().contains(Veldar.id("flare")),
				"the real H signal points to the anchor while leaving the wearer in place");
		});
	}

}
