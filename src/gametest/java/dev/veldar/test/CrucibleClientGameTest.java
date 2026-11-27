package dev.veldar.test;

import java.util.List;

import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.LightLayer;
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
				server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "time set 1000");
				server.overworld().setBlock(pos, VeldarBlocks.CRUCIBLE.defaultBlockState(), 3);
				for (Direction direction : List.of(Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST)) {
					server.overworld().setBlock(pos.relative(direction, 2), VeldarBlocks.PEDESTAL.defaultBlockState(), 3);
				}
				ItemStack artifact = MasterService.reissue(server, Masters.byId(Veldar.id("dry_wind")).orElseThrow(), player.nameAndId(), 1).stack();
				player.getInventory().setItem(0, artifact);
				player.getInventory().setSelectedSlot(0);
				player.teleportTo(pos.getX() + 2.5, pos.getY(), pos.getZ() + 2.5);
				return pos.immutable();
			});
			singleplayer.getConnection().waitForChunksRender();
			aim(context, centre, new Vec3(centre.getX() + 0.5, centre.getY() + 1.0, centre.getZ() + 0.5));
			check(renderState(context, centre).item.isEmpty(), "an empty crucible has an empty item render state");
			check(renderStates(context, centre).stream().allMatch(state -> state.item.isEmpty()), "an empty layout has empty pedestal states");
			context.takeScreenshot("crucible_034_empty_day");

			singleplayer.getServer().computeOnServer(server -> {
				for (Direction direction : List.of(Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST)) {
					PedestalBlockEntity pedestal = (PedestalBlockEntity) server.overworld().getBlockEntity(centre.relative(direction, 2));
					check(pedestal.placeItem(new ItemStack(Items.IRON_INGOT)), "pedestal accepts its offering");
				}
				return null;
			});
			context.waitFor(mc -> Direction.Plane.HORIZONTAL.stream().allMatch(direction ->
				mc.level.getBlockEntity(centre.relative(direction, 2)) instanceof PedestalBlockEntity pedestal && !pedestal.getItemForRender().isEmpty()), 40);
			context.waitTicks(3);
			context.takeScreenshot("crucible_034_items_without_beams_day");

			aim(context, centre, new Vec3(centre.getX() + 0.5, centre.getY() + 1.0, centre.getZ() + 0.5));
			context.waitFor(mc -> mc.hitResult instanceof BlockHitResult hit && hit.getBlockPos().equals(centre), 40);
			context.getInput().pressKey(options -> options.keyUse);
			context.waitFor(mc -> mc.level.getBlockEntity(centre) instanceof CrucibleBlockEntity crucible && !crucible.getItemForRender().isEmpty(), 40);
			CrucibleRenderer.State dayState = renderState(context, centre);
			check(!dayState.item.isEmpty(), "the real client use placed and resolved the centre item");
			int expectedDayLight = context.computeOnClient(mc -> mc.level.getBrightness(LightLayer.BLOCK, centre.above()) << 4
				| mc.level.getBrightness(LightLayer.SKY, centre.above()) << 20);
			check(dayState.itemLightCoords == expectedDayLight, "centre item uses the actual light at its display position, not the block origin");
			check(dayState.itemLightCoords >>> 20 == 15, "the day scenario exposes full sky light to the displayed centre item");
			context.takeScreenshot("crucible_034_items_day");

			singleplayer.getServer().computeOnServer(server -> {
				ServerPlayer player = singleplayer.getConnection().getServerPlayer();
				player.teleportTo(centre.getX() + 1.5, centre.getY(), centre.getZ() + 1.5);
				return null;
			});
			aim(context, centre, new Vec3(centre.getX() + 0.5, centre.getY() + 1.2, centre.getZ() + 0.5));
			context.takeScreenshot("crucible_034_centre_item_close_day");
			singleplayer.getServer().computeOnServer(server -> {
				ServerPlayer player = singleplayer.getConnection().getServerPlayer();
				player.teleportTo(centre.getX() + 2.5, centre.getY(), centre.getZ() + 2.5);
				return null;
			});
			aim(context, centre, new Vec3(centre.getX() + 0.5, centre.getY() + 1.0, centre.getZ() + 0.5));

			int beams = singleplayer.getServer().computeOnServer(server ->
				((CrucibleBlockEntity) server.overworld().getBlockEntity(centre)).sendOfferingBeams(server.overworld()));
			check(beams == 4, "four server-driven offering beams: " + beams);
			context.waitFor(mc -> particleCount(mc.particleEngine.countParticles()) >= 16, 40);
			check(context.computeOnClient(mc -> particleCount(mc.particleEngine.countParticles()) <= 32), "offering beams remain sparse");
			context.takeScreenshot("crucible_034_items_with_coloured_beams_day");

			singleplayer.getServer().computeOnServer(server -> {
				CrucibleBlockEntity crucible = (CrucibleBlockEntity) server.overworld().getBlockEntity(centre);
				ItemStack persistent = crucible.getItem().copy();
				dev.veldar.crucible.CrucibleVisuals.sendRiteRise(crucible, server.overworld(), 20);
				check(ItemStack.matches(persistent, crucible.getItem()), "rise projection does not mutate the persistent centre stack");
				check(!crucible.saveWithFullMetadata(server.registryAccess()).contains("rite_rise"),
					"rise projection is absent from persistent block entity data");
				return null;
			});
			context.waitFor(mc -> mc.level.getBlockEntity(centre) instanceof CrucibleBlockEntity crucible && crucible.getRiteRise() == 20, 40);
			check(renderState(context, centre).itemRise == 0.5F, "renderer extracts the server rise projection");
			aim(context, centre, new Vec3(centre.getX() + 0.5, centre.getY() + 1.65, centre.getZ() + 0.5));
			context.takeScreenshot("crucible_034_rite_rise_day");
			singleplayer.getServer().computeOnServer(server -> {
				((CrucibleBlockEntity) server.overworld().getBlockEntity(centre)).setRiteRise(0);
				return null;
			});
			context.waitFor(mc -> mc.level.getBlockEntity(centre) instanceof CrucibleBlockEntity crucible && crucible.getRiteRise() == 0, 40);

			singleplayer.getServer().computeOnServer(server -> {
				server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "time set 13000");
				return null;
			});
			context.waitTicks(10);
			int expectedNightLight = context.computeOnClient(mc -> mc.level.getBrightness(LightLayer.BLOCK, centre.above()) << 4
				| mc.level.getBrightness(LightLayer.SKY, centre.above()) << 20);
			check(renderState(context, centre).itemLightCoords == expectedNightLight, "night render state uses actual sampled light without an override");
			context.takeScreenshot("crucible_034_items_night");
			singleplayer.getServer().computeOnServer(server -> {
				server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "time set 1000");
				return null;
			});
			context.waitTicks(10);
			check(renderState(context, centre).itemLightCoords >>> 20 == 15, "day readability returns without a brightness override");
			context.takeScreenshot("crucible_034_day_after_night");
			save = singleplayer.getWorldSave();
		}

		try (TestSingleplayerContext singleplayer = save.open()) {
			singleplayer.getConnection().waitForChunksRender();
			BlockPos reopenedCentre = centre;
			context.waitFor(mc -> mc.level.getBlockEntity(reopenedCentre) instanceof CrucibleBlockEntity crucible && !crucible.getItemForRender().isEmpty(), 40);
			check(!renderState(context, reopenedCentre).item.isEmpty(), "the centre item survives reopening in the client render state");
			check(renderStates(context, reopenedCentre).stream().noneMatch(state -> state.item.isEmpty()), "all pedestal items survive reopening");
			aim(context, reopenedCentre, new Vec3(reopenedCentre.getX() + 0.5, reopenedCentre.getY() + 1.0, reopenedCentre.getZ() + 0.5));
			context.takeScreenshot("crucible_034_reopened");
			check(context.computeOnClient(mc -> mc.getConnection() != null && mc.player != null), "the second client connection is live");
		}
		check(VersionCheck.accepted() >= 2, "both client joins completed the existing version handshake");
	}

	private static CrucibleRenderer.State renderState(ClientGameTestContext context, BlockPos pos) {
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

	private static void aim(ClientGameTestContext context, BlockPos centre, Vec3 target) {
		context.runOnClient(mc -> {
			mc.player.lookAt(EntityAnchorArgument.Anchor.EYES, target);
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
