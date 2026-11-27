package dev.veldar.test;

import java.util.List;

import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.client.gametest.v1.world.TestWorldSave;

import dev.veldar.Veldar;
import dev.veldar.crucible.CrucibleBlockEntity;
import dev.veldar.crucible.CrucibleRenderer;
import dev.veldar.crucible.PedestalBlockEntity;
import dev.veldar.crucible.PedestalRenderer;
import dev.veldar.item.VeldarBlocks;
import dev.veldar.master.MasterService;
import dev.veldar.master.Masters;
import dev.veldar.net.VersionCheck;

@SuppressWarnings("UnstableApiUsage")
public final class CrucibleClientGameTest implements FabricClientGameTest {
	@Override
	public void runTest(ClientGameTestContext context) {
		TestWorldSave save;
		BlockPos centre;
		try (TestSingleplayerContext singleplayer = context.worldBuilder().create()) {
			singleplayer.getConnection().waitForChunksRender();
			centre = singleplayer.getServer().computeOnServer(server -> {
				ServerPlayer player = singleplayer.getConnection().getServerPlayer();
				BlockPos pos = player.blockPosition().north(4);
				server.overworld().setBlock(pos, VeldarBlocks.CRUCIBLE.defaultBlockState(), 3);
				for (Direction direction : List.of(Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST)) {
					BlockPos pedestalPos = pos.relative(direction, 2);
					server.overworld().setBlock(pedestalPos, VeldarBlocks.PEDESTAL.defaultBlockState(), 3);
					PedestalBlockEntity pedestal = (PedestalBlockEntity) server.overworld().getBlockEntity(pedestalPos);
					check(pedestal.placeItem(new ItemStack(Items.IRON_INGOT)), "pedestal accepts its offering");
				}
				ItemStack artifact = MasterService.reissue(server, Masters.byId(Veldar.id("dry_wind")).orElseThrow(), player.nameAndId(), 1).stack();
				CrucibleBlockEntity crucible = (CrucibleBlockEntity) server.overworld().getBlockEntity(pos);
				check(crucible.isGenuineOwner(artifact, player.getUUID()), "the created artifact belongs to the interacting player");
				player.getInventory().setItem(0, artifact);
				player.getInventory().setSelectedSlot(0);
				player.teleportTo(pos.getX() + 2.5, pos.getY(), pos.getZ() + 2.5);
				return pos.immutable();
			});
			singleplayer.getConnection().waitForChunksRender();
			context.waitFor(mc -> Math.abs(mc.player.getX() - (centre.getX() + 2.5)) < 0.01
				&& Math.abs(mc.player.getZ() - (centre.getZ() + 2.5)) < 0.01
				&& mc.player.getMainHandItem().is(dev.veldar.item.VeldarItems.DRY_WIND), 40);
			aim(context, centre);
			check(renderState(context, centre, true).item.isEmpty(), "an empty crucible has an empty item render state");
			check(renderStates(context, centre).stream().allMatch(state -> !state.item.isEmpty()), "all four pedestal item states resolved");
			context.takeScreenshot("crucible_client_empty");

			context.waitFor(mc -> mc.hitResult instanceof BlockHitResult hit && hit.getBlockPos().equals(centre), 20);
			context.getInput().pressKey(options -> options.keyUse);
			context.waitFor(mc -> mc.level.getBlockEntity(centre) instanceof CrucibleBlockEntity crucible && !crucible.getItemForRender().isEmpty(), 40);
			check(!renderState(context, centre, true).item.isEmpty(), "the real client use placed and resolved the centre item");
			int beams = singleplayer.getServer().computeOnServer(server ->
				((CrucibleBlockEntity) server.overworld().getBlockEntity(centre)).sendOfferingBeams(server.overworld()));
			check(beams == 4, "four server-driven offering beams: " + beams);
			context.waitFor(mc -> particleCount(mc.particleEngine.countParticles()) >= 40, 40);
			context.takeScreenshot("crucible_client_items_and_offering_beams");
			save = singleplayer.getWorldSave();
		}

		try (TestSingleplayerContext singleplayer = save.open()) {
			singleplayer.getConnection().waitForChunksRender();
			BlockPos reopenedCentre = centre;
			context.waitFor(mc -> mc.level.getBlockEntity(reopenedCentre) instanceof CrucibleBlockEntity crucible && !crucible.getItemForRender().isEmpty(), 40);
			check(!renderState(context, reopenedCentre, true).item.isEmpty(), "the centre item survives reopening in the client render state");
			check(renderStates(context, reopenedCentre).stream().noneMatch(state -> state.item.isEmpty()), "all pedestal items survive reopening");
			aim(context, reopenedCentre);
			context.waitTicks(3);
			context.takeScreenshot("crucible_client_reopened");
			check(context.computeOnClient(mc -> mc.getConnection() != null && mc.player != null), "the second client connection is live");
		}
		check(VersionCheck.accepted() >= 2, "both client joins completed the existing version handshake");
	}

	private static CrucibleRenderer.State renderState(ClientGameTestContext context, BlockPos pos, boolean crucible) {
		return context.computeOnClient(mc -> {
			CrucibleBlockEntity entity = (CrucibleBlockEntity) mc.level.getBlockEntity(pos);
			return (CrucibleRenderer.State) mc.getBlockEntityRenderDispatcher().tryExtractRenderState(entity, 0.0F, null, false);
		});
	}

	private static List<PedestalRenderer.State> renderStates(ClientGameTestContext context, BlockPos centre) {
		return context.computeOnClient(mc -> Direction.Plane.HORIZONTAL.stream().map(direction -> {
			PedestalBlockEntity entity = (PedestalBlockEntity) mc.level.getBlockEntity(centre.relative(direction, 2));
			return (PedestalRenderer.State) mc.getBlockEntityRenderDispatcher().tryExtractRenderState(entity, 0.0F, null, false);
		}).toList());
	}

	private static void aim(ClientGameTestContext context, BlockPos centre) {
		context.runOnClient(mc -> {
			mc.player.lookAt(EntityAnchorArgument.Anchor.EYES, new Vec3(centre.getX() + 0.5, centre.getY() + 1.0, centre.getZ() + 0.5));
			mc.gui.hud.getChat().clearMessages(false);
		});
		context.waitTicks(3);
	}

	private static int particleCount(String count) {
		return Integer.parseInt(count.substring(count.indexOf("T ") + 2).trim());
	}

	private static void check(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
