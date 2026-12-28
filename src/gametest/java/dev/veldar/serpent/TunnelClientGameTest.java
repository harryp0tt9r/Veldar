package dev.veldar.serpent;

import java.nio.file.Files;
import java.util.List;

import com.mojang.blaze3d.platform.InputConstants;

import net.minecraft.commands.arguments.EntityAnchorArgument.Anchor;
import net.minecraft.core.BlockPos;
import net.minecraft.world.Difficulty;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.client.gametest.v1.world.TestWorldSave;

import dev.veldar.Veldar;
import dev.veldar.artifact.ArtifactSchema;
import dev.veldar.artifact.Artifacts;
import dev.veldar.block.BlockBreaker;
import dev.veldar.client.ClientSigns;
import dev.veldar.client.VeldarKeys;
import dev.veldar.crucible.CrucibleBlockEntity;
import dev.veldar.crucible.CrucibleItemPose;
import dev.veldar.crucible.CrucibleLayout;
import dev.veldar.crucible.PedestalBlockEntity;
import dev.veldar.crystal.CrystalKind;
import dev.veldar.item.VeldarBlocks;
import dev.veldar.item.VeldarComponents;
import dev.veldar.item.VeldarItems;
import dev.veldar.master.MasterService;
import dev.veldar.master.Masters;
import dev.veldar.rumble.WideDig;
import dev.veldar.sign.SignIds;
import dev.veldar.test.TestUtil;

@SuppressWarnings("UnstableApiUsage")
public final class TunnelClientGameTest implements FabricClientGameTest {
	private static final int UPGRADE_SLOT = 9;
	@Override
	public void runTest(ClientGameTestContext context) {
		TestWorldSave save;
		try (TestSingleplayerContext world = context.worldBuilder().create()) {
			world.getConnection().waitForChunksRender();
			verifyInventorySync(context, world);
			tuneAtPedestals(context, world);
			BlockPos start = prepare(world);
			context.waitFor(mc -> mc.player.blockPosition().equals(start)
				&& mc.player.getMainHandItem().is(VeldarItems.GREAT_SERPENT)
				&& Artifacts.data(mc.player.getMainHandItem()) != null
				&& Artifacts.data(mc.player.getMainHandItem()).upgrades().equals(List.of(Tunnel.POWER))
				&& mc.level.getBlockState(start.east()).is(Blocks.STONE), 100);

			context.getInput().pressKey(VeldarKeys.ABILITY);
			context.waitFor(mc -> ClientSigns.get().stream().anyMatch(entry -> entry.sign().id().equals(SignIds.BINDWEED_WALL)), 100);
			context.getInput().holdKey(options -> options.keyShift);
			try {
				for (int tick = 0; tick < 40 && !sneaking(world); tick++) context.waitTick();
				check(sneaking(world), "the server saw the held sneak key");
				context.getInput().pressKey(VeldarKeys.ABILITY);
				context.waitFor(mc -> mc.level.getBlockState(start.east(6)).isAir()
					&& mc.level.getBlockState(start.east(6).above()).isAir(), 140);
			} finally {
				context.getInput().releaseKey(options -> options.keyShift);
			}
			for (int tick = 0; tick < 40 && working(world); tick++) context.waitTick();
			check(!working(world), "the order finished before moving the player to the camera");
			cutaway(world, start);
			context.waitFor(mc -> mc.player.isSpectator() && mc.level.getBlockState(start.above(2)).isAir(), 80);
			world.getConnection().waitForChunksRender();
			context.runOnClient(mc -> {
				mc.gui.toastManager().clear();
				mc.player.lookAt(Anchor.EYES, Vec3.atCenterOf(start.offset(3, 0, 0)));
			});
			context.waitTicks(20);
			context.getInput().pressKey(InputConstants.KEY_F1);
			try {
				var screenshot = context.takeScreenshot("tunnel_detour");
				check(Files.isRegularFile(screenshot), "the excavation cutaway frame was saved");
				Veldar.LOGGER.info("Tunnel cutaway saved to {}", screenshot.toAbsolutePath());
			} finally {
				context.getInput().pressKey(InputConstants.KEY_F1);
			}
			save = world.getWorldSave();
		}
		try (var world = save.open()) {
			world.getConnection().waitForChunksDownload();
			context.waitFor(mc -> hasWideDig(mc.player.getInventory().getItem(UPGRADE_SLOT)), 100);
		}
	}

	private static void verifyInventorySync(ClientGameTestContext context, TestSingleplayerContext world) {
		world.getServer().runOnServer(server -> {
			var player = world.getConnection().getServerPlayer();
			var shovel = MasterService.reissue(server, Masters.byId(TestUtil.id("earth_rumble")).orElseThrow(), player.nameAndId(), 2).stack();
			shovel.set(VeldarComponents.ARTIFACT, Artifacts.data(shovel).withSchema(1));
			player.getInventory().setItem(UPGRADE_SLOT, shovel);
		});
		context.waitFor(mc -> {
			var data = Artifacts.data(mc.player.getInventory().getItem(UPGRADE_SLOT));
			return data != null && data.schema() == 1 && data.upgrades().isEmpty();
		}, 100);
		world.getServer().runOnServer(server -> {
			var reply = TestUtil.command(server, server.createCommandSourceStack(), "veldar tune earth_rumble veldar:wide_dig");
			check(reply.succeeded(), "the player inventory test installed Wide Dig using the admin command: " + reply.lines());
		});
		context.waitFor(mc -> hasWideDig(mc.player.getInventory().getItem(UPGRADE_SLOT)), 100);
	}

	private static boolean hasWideDig(ItemStack stack) {
		var data = Artifacts.data(stack);
		return data != null && data.schema() == ArtifactSchema.CURRENT && data.upgrades().equals(List.of(WideDig.POWER));
	}

	private static void tuneAtPedestals(ClientGameTestContext context, TestSingleplayerContext world) {
		BlockPos centre = world.getServer().computeOnServer(server -> {
			var player = world.getConnection().getServerPlayer();
			player.setGameMode(GameType.SURVIVAL);
			BlockPos at = player.blockPosition().above(12);
			for (BlockPos floor : BlockPos.betweenClosed(at.offset(-4, -1, -4), at.offset(4, -1, 4))) {
				player.level().setBlockAndUpdate(floor, Blocks.DEEPSLATE_TILES.defaultBlockState());
			}
			player.level().setBlockAndUpdate(at, VeldarBlocks.CRUCIBLE.defaultBlockState());
			for (BlockPos offset : CrucibleLayout.LARGE.pedestals()) {
				player.level().setBlockAndUpdate(at.offset(offset), VeldarBlocks.PEDESTAL.defaultBlockState());
			}
			player.setItemInHand(InteractionHand.MAIN_HAND, MasterService.reissue(server,
				Masters.byId(TestUtil.id("great_serpent")).orElseThrow(), player.nameAndId(), 2).stack());
			player.teleportTo(at.getX() + 2.5, at.getY(), at.getZ() - 1.5);
			return at;
		});
		world.getConnection().waitForChunksRender();
		context.waitFor(mc -> mc.player.getMainHandItem().is(VeldarItems.GREAT_SERPENT), 80);
		aimAt(context, centre);
		context.getInput().pressKey(options -> options.keyUse);
		context.waitFor(mc -> mc.level.getBlockEntity(centre) instanceof CrucibleBlockEntity crucible
			&& crucible.getItem().is(VeldarItems.GREAT_SERPENT), 60);
		var rowPositions = CrucibleLayout.LARGE.pedestals();
		placeOffering(context, world, centre, rowPositions.get(7), new ItemStack(VeldarItems.VELADIUM_INGOT));
		for (BlockPos offset : rowPositions.subList(0, 6)) {
			placeOffering(context, world, centre, offset, new ItemStack(CrystalKind.SERPENTINE.shard()));
		}
		context.takeScreenshot("pedestal_tuning_offerings");
		aimAt(context, centre);
		context.waitFor(mc -> mc.player.getMainHandItem().isEmpty(), 60);
		context.getInput().holdKey(options -> options.keyShift);
		try {
			for (int tick = 0; tick < 40 && !sneaking(world); tick++) context.waitTick();
			check(sneaking(world), "the server received sneak before the tuning click");
			context.getInput().pressKey(options -> options.keyUse);
			context.waitFor(mc -> mc.gui.screen() == null && mc.level.getBlockEntity(centre) instanceof CrucibleBlockEntity crucible
				&& Artifacts.data(crucible.getItem()) != null
				&& Artifacts.data(crucible.getItem()).upgrades().equals(List.of(Tunnel.POWER)), 80);
		} finally {
			context.getInput().releaseKey(options -> options.keyShift);
		}
		var instance = world.getServer().computeOnServer(server -> {
			var player = world.getConnection().getServerPlayer();
			var crucible = (CrucibleBlockEntity) player.level().getBlockEntity(centre);
			for (BlockPos offset : rowPositions) {
				check(((PedestalBlockEntity) player.level().getBlockEntity(centre.offset(offset))).getItem().isEmpty(),
					"each offering was consumed on the expanded contour");
			}
			return Artifacts.data(crucible.getItem()).instance();
		});
		// Stand inside the expanded row and face the flat item model from the front.
		BlockPos strikeStand = centre.south(2);
		world.getServer().runOnServer(server ->
			world.getConnection().getServerPlayer().teleportTo(strikeStand.getX() + .5, strikeStand.getY(), strikeStand.getZ() + .5));
		context.waitFor(mc -> mc.player.blockPosition().equals(strikeStand) && !mc.player.isShiftKeyDown(), 60);
		Vec3 itemAnchor = Vec3.atLowerCornerOf(centre).add(CrucibleItemPose.center(-1, 0));
		context.runOnClient(mc -> mc.player.lookAt(Anchor.EYES, itemAnchor));
		context.waitTicks(3);
		context.waitFor(mc -> mc.hitResult != null && mc.hitResult.getType() == HitResult.Type.MISS
			&& mc.level.getBlockEntity(centre) instanceof CrucibleBlockEntity crucible && crucible.hasStrikeRevision(), 60);
		context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_LEFT);
		context.waitFor(mc -> mc.level.getBlockEntity(centre) instanceof CrucibleBlockEntity crucible && crucible.getItem().isEmpty(), 60);
		world.getServer().runOnServer(server -> {
			var player = world.getConnection().getServerPlayer();
			var drops = player.level().getEntitiesOfClass(ItemEntity.class, new AABB(centre).inflate(3),
				drop -> Artifacts.data(drop.getItem()) != null && Artifacts.data(drop.getItem()).instance().equals(instance));
			check(drops.size() == 1, "the attack drops exactly the tuned original");
			var drop = drops.getFirst();
			player.teleportTo(drop.getX(), Math.max(centre.getY() + 1, drop.getY()), drop.getZ());
		});
		context.waitFor(mc -> Artifacts.data(mc.player.getMainHandItem()) != null
			&& Artifacts.data(mc.player.getMainHandItem()).instance().equals(instance), 60);
	}

	private static void placeOffering(ClientGameTestContext context, TestSingleplayerContext world, BlockPos centre,
			BlockPos offset, ItemStack offering) {
		BlockPos at = centre.offset(offset);
		Vec3 stand = Vec3.atBottomCenterOf(centre).add(offset.getX() * .45, 0, offset.getZ() * .45);
		world.getServer().runOnServer(server -> {
			var player = world.getConnection().getServerPlayer();
			player.teleportTo(stand.x, stand.y, stand.z);
			player.setItemInHand(InteractionHand.MAIN_HAND, offering);
		});
		context.waitFor(mc -> mc.player.position().distanceToSqr(stand) < .02
			&& mc.player.getMainHandItem().is(offering.getItem()), 60);
		aimAt(context, at);
		context.getInput().pressKey(options -> options.keyUse);
		context.waitFor(mc -> mc.level.getBlockEntity(at) instanceof PedestalBlockEntity pedestal && !pedestal.getItem().isEmpty(), 60);
	}

	private static void aimAt(ClientGameTestContext context, BlockPos pos) {
		context.runOnClient(mc -> mc.player.lookAt(Anchor.EYES, Vec3.atCenterOf(pos).add(0, .2, 0)));
		context.waitFor(mc -> mc.hitResult instanceof BlockHitResult hit && hit.getBlockPos().equals(pos), 60);
	}

	private static BlockPos prepare(TestSingleplayerContext world) {
		return world.getServer().computeOnServer(server -> {
			server.setDifficulty(Difficulty.PEACEFUL, true);
			var player = world.getConnection().getServerPlayer();
			player.setGameMode(GameType.SURVIVAL);
			BlockPos start = player.blockPosition().above(30);
			TunnelScene scene = new TunnelScene(player.level(), start);
			scene.build(true);
			scene.column(3, 0, Blocks.BEDROCK);
			for (int x = -1; x <= 7; x++) scene.set(scene.at(x, -1, 0), Blocks.CALCITE);
			for (int x = 2; x <= 4; x++) scene.set(scene.at(x, -1, 1), Blocks.CALCITE);
			player.teleportTo(start.getX() + 0.5, start.getY(), start.getZ() + 0.5);
			TunnelScene.fillExperiencedReserve(player);
			return start;
		});
	}

	private static boolean sneaking(TestSingleplayerContext world) {
		return world.getServer().computeOnServer(server -> world.getConnection().getServerPlayer().isShiftKeyDown());
	}

	private static boolean working(TestSingleplayerContext world) {
		return world.getServer().computeOnServer(server -> !BlockBreaker.jobsOf(world.getConnection().getServerPlayer()).isEmpty());
	}

	private static void cutaway(TestSingleplayerContext world, BlockPos start) {
		world.getServer().runOnServer(server -> {
			var player = world.getConnection().getServerPlayer();
			TunnelScene scene = new TunnelScene(player.level(), start);
			check(scene.cleared().equals(scene.expected(true)), "the client excavated the complete detour and only the detour");
			check(scene.is(scene.at(3, 0, 0), Blocks.BEDROCK) && scene.is(scene.at(3, 1, 0), Blocks.BEDROCK)
				&& scene.is(scene.ore(), Blocks.IRON_ORE), "the barrier and the ore remain intact");
			// Remove the test roof after checking the full 1×2 path, to photograph a section from above.
			for (BlockPos roof : BlockPos.betweenClosed(scene.at(-2, 2, -2), scene.at(9, 2, 2))) scene.set(roof, Blocks.AIR);
			scene.set(scene.ore().above(), Blocks.AIR);
			scene.level().getEntitiesOfClass(ItemEntity.class, new AABB(Vec3.atLowerCornerOf(scene.at(-2, -1, -2)), Vec3.atLowerCornerOf(scene.at(10, 3, 3))))
				.forEach(ItemEntity::discard);
			player.setGameMode(GameType.SPECTATOR);
			player.teleportTo(start.getX() + 3.5, start.getY() + 6.4, start.getZ() + 1.7);
		});
	}

	private static void check(boolean condition, String detail) {
		if (!condition) throw new AssertionError(detail);
	}
}
