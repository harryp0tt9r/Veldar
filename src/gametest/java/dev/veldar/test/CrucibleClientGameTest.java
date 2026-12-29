package dev.veldar.test;

import java.util.List;
import java.util.UUID;

import com.mojang.blaze3d.platform.InputConstants;

import net.minecraft.client.CameraType;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.NameAndId;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.Marker;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LightLayer;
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
import dev.veldar.access.AccessResult;
import dev.veldar.access.AccessService;
import dev.veldar.artifact.Artifacts;
import dev.veldar.crucible.CrucibleBlockEntity;
import dev.veldar.crucible.CrucibleItemPose;
import dev.veldar.crucible.CrucibleLayout;
import dev.veldar.crucible.CrucibleRenderer;
import dev.veldar.crucible.PedestalBlockEntity;
import dev.veldar.crucible.PedestalRenderer;
import dev.veldar.crucible.PedestalRenderProbe;
import dev.veldar.data.ManaGrowth;
import dev.veldar.data.MasterRegistry;
import dev.veldar.data.VeldarAttachments;
import dev.veldar.item.Svetets;
import dev.veldar.item.VeldarBlocks;
import dev.veldar.item.VeldarItems;
import dev.veldar.mana.ManaHooks;
import dev.veldar.mana.ManaRules;
import dev.veldar.mana.ManaService;
import dev.veldar.mana.reserve.ReserveCredit;
import dev.veldar.master.MasterService;
import dev.veldar.master.Masters;
import dev.veldar.net.VersionCheck;
import dev.veldar.rite.crucible.CrucibleRiteReserve;
import dev.veldar.rite.crucible.CrucibleRiteService;
import dev.veldar.rite.crucible.SmallCrucibleRites;

@SuppressWarnings("UnstableApiUsage")
public final class CrucibleClientGameTest implements FabricClientGameTest {
	@Override
	public void runTest(ClientGameTestContext context) {
		TestWorldSave save;
		BlockPos centre;
		RestartSnapshot restartSnapshot;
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
			restartSnapshot = startActiveRite(singleplayer, centre);
			context.waitFor(mc -> mc.level.getBlockEntity(centre) instanceof CrucibleBlockEntity crucible
				&& crucible.getSmallAnimation() != null && crucible.getSmallAnimation().promotion(), 40);
			check(context.computeOnClient(mc -> {
				var animation = ((CrucibleBlockEntity) mc.level.getBlockEntity(centre)).getSmallAnimation();
				return animation != null && animation.offerings().size() == 7;
			}), "the promotion animates the seven actual offerings");
			save = singleplayer.getWorldSave();
		}

		reopenPromotionWorld(context, save, centre, restartSnapshot);
		legacy033World(context);
		smallRiteLateTrackingAndRestart(context);
		largeFloorAndOfferingMotion(context);
		leftClickAboveRim(context);
		check(VersionCheck.accepted() >= 2, "both client joins completed the existing version handshake");
	}

	private static void reopenPromotionWorld(ClientGameTestContext context, TestWorldSave save, BlockPos centre, RestartSnapshot interrupted) {
		var previousRegen = ManaHooks.setRegenPause(player -> true);
		try {
			RestartSnapshot completed;
			try (TestSingleplayerContext singleplayer = save.open()) {
				singleplayer.getConnection().waitForChunksRender();
				context.waitFor(mc -> mc.level.getBlockEntity(centre) instanceof CrucibleBlockEntity crucible
					&& !crucible.getItemForRender().isEmpty(), 40);
				check(!renderState(context, centre).item.isEmpty(), "the centre item survives reopening in the client render state");
				check(renderStates(context, centre).stream().noneMatch(state -> state.item.isEmpty()), "all pedestal items survive reopening");
				assertRestartedRite(singleplayer, centre, interrupted);
				aim(context, centre, new Vec3(centre.getX() + 0.5, centre.getY() + 1.0, centre.getZ() + 0.5));
				context.takeScreenshot("crucible_034_reopened");
				check(context.computeOnClient(mc -> mc.getConnection() != null && mc.player != null), "the second client connection is live");
				completed = completeRestartedRite(singleplayer, centre, interrupted);
			}
			try (TestSingleplayerContext singleplayer = save.open()) {
				singleplayer.getConnection().waitForChunksRender();
				context.waitFor(mc -> mc.level.getBlockEntity(centre) instanceof CrucibleBlockEntity crucible
					&& Artifacts.data(crucible.getItem()) != null && Artifacts.data(crucible.getItem()).stage() == 2, 40);
				assertRestartedRite(singleplayer, centre, completed);
			}
		} finally {
			ManaHooks.setRegenPause(previousRegen);
		}
	}

	private static void largeFloorAndOfferingMotion(ClientGameTestContext context) {
		var cameraType = context.computeOnClient(mc -> mc.options.getCameraType());
		try (TestSingleplayerContext singleplayer = context.worldBuilder().create()) {
			singleplayer.getConnection().waitForChunksRender();
			BlockPos center = singleplayer.getServer().computeOnServer(server -> {
				var level = server.overworld();
				var player = singleplayer.getConnection().getServerPlayer();
				BlockPos pos = player.blockPosition().above(8);
				for (BlockPos floor : BlockPos.betweenClosed(pos.offset(-4, -1, -4), pos.offset(4, -1, 4))) {
					level.setBlockAndUpdate(floor, Blocks.POLISHED_DEEPSLATE.defaultBlockState());
				}
				level.setBlockAndUpdate(pos, VeldarBlocks.CRUCIBLE.defaultBlockState());
				for (BlockPos offset : CrucibleLayout.LARGE.pedestals()) {
					level.setBlockAndUpdate(pos.offset(offset), VeldarBlocks.PEDESTAL.defaultBlockState());
				}
				for (BlockPos corner : CrucibleLayout.LARGE.corners()) {
					level.setBlockAndUpdate(pos.offset(corner), VeldarBlocks.CRUCIBLE_STABILIZER.defaultBlockState());
				}
				player.setAttached(VeldarAttachments.MANA_GROWTH, new ManaGrowth(true, true, true, true));
				ManaService.fill(player);
				server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "time set 11500");
				return pos;
			});
			singleplayer.getConnection().waitForChunksRender();
			Vec3 target = Vec3.atBottomCenterOf(center).add(0, .35, 0);
			Vec3 eye = target.add(-5.8, 6.8, 2.8);
			context.runOnClient(mc -> {
				mc.options.setCameraType(CameraType.FIRST_PERSON);
				var galleryCamera = new Marker(EntityTypes.MARKER, mc.level);
				galleryCamera.snapTo(eye.subtract(0, galleryCamera.getEyeHeight(), 0));
				galleryCamera.lookAt(EntityAnchorArgument.Anchor.EYES, target);
				galleryCamera.setOldPosAndRot();
				mc.setCameraEntity(galleryCamera);
				mc.gui.hud.getChat().clearMessages(false);
			});
			context.waitTicks(4);
			assertCameraFraming(context, eye, target);
			context.waitFor(mc -> CrucibleLayout.LARGE.pedestals().stream().allMatch(offset ->
				mc.level.getBlockEntity(center.offset(offset)) instanceof PedestalBlockEntity), 40);
			context.takeScreenshot("crucible_07_large_idle");
			BlockPos firstOffering = new BlockPos(-1, 0, -3);
			singleplayer.getServer().runOnServer(server -> {
				var level = server.overworld();
				var player = singleplayer.getConnection().getServerPlayer();
				var crucible = (CrucibleBlockEntity) level.getBlockEntity(center);
				var alloy = (PedestalBlockEntity) level.getBlockEntity(center.offset(firstOffering));
				var dust = (PedestalBlockEntity) level.getBlockEntity(center.offset(1, 0, 3));
				check(crucible.placeOrdinaryItem(new ItemStack(Svetets.JACINTH.item()))
					&& alloy.placeSingleItem(new ItemStack(VeldarItems.VELADIUM_INGOT))
					&& dust.placeSingleItem(new ItemStack(Items.REDSTONE)), "large offerings placed");
				check(SmallCrucibleRites.start(player, crucible), "large rite started");
			});
			BlockPos offeringPos = center.offset(firstOffering);
			context.waitFor(mc -> mc.level.getBlockEntity(offeringPos) instanceof PedestalBlockEntity offering
				&& offering.getSmallAnimation() != null
				&& offering.getSmallAnimation().progress(mc.level.getGameTime(), 0) >= .31, 180);
			var pulled = context.computeOnClient(mc -> {
				var pedestal = (PedestalBlockEntity) mc.level.getBlockEntity(offeringPos);
				var state = (PedestalRenderer.State) mc.getBlockEntityRenderDispatcher()
					.tryExtractRenderState(pedestal, 0.0F, null, false);
				return !state.item.isEmpty() && PedestalRenderProbe.itemAnchor(state).y > dev.veldar.crucible.CrucibleItemPose.PEDESTAL_Y;
			});
			check(pulled, "the offered item visibly rises from the pedestal");
			assertCameraFraming(context, eye, target);
			context.takeScreenshot("crucible_07_large_active");
			context.waitFor(mc -> {
				if (!(mc.level.getBlockEntity(offeringPos) instanceof PedestalBlockEntity pedestal)
					|| pedestal.getSmallAnimation() == null) return false;
				var state = (PedestalRenderer.State) mc.getBlockEntityRenderDispatcher()
					.tryExtractRenderState(pedestal, 0.0F, null, false);
				return state != null && PedestalRenderProbe.itemScale(state) == 0;
			}, 180);
			context.runOnClient(mc -> mc.setCameraEntity(mc.player));
		} finally {
			context.runOnClient(mc -> mc.options.setCameraType(cameraType));
		}
	}

	private static void assertCameraFraming(ClientGameTestContext context, Vec3 eye, Vec3 target) {
		check(context.computeOnClient(mc -> {
			var active = mc.getCameraEntity();
			return active instanceof Marker && active.getEyePosition().distanceToSqr(eye) < .01
				&& active.getViewVector(1).dot(target.subtract(eye).normalize()) > .999;
		}), "the camera frames the crucible from above");
	}

	private static void leftClickAboveRim(ClientGameTestContext context) {
		try (TestSingleplayerContext singleplayer = context.worldBuilder().adjustSettings(settings -> settings.setAllowCommands(false)).create()) {
			singleplayer.getConnection().waitForChunksRender();
			BlockPos centre = singleplayer.getServer().computeOnServer(server -> {
				var level = server.overworld();
				ServerPlayer player = singleplayer.getConnection().getServerPlayer();
				BlockPos pos = player.blockPosition().above(4);
				for (BlockPos cell : BlockPos.betweenClosed(pos.offset(-4, 0, -4), pos.offset(4, 4, 4))) {
					level.setBlockAndUpdate(cell, Blocks.AIR.defaultBlockState());
				}
				level.setBlockAndUpdate(pos, VeldarBlocks.CRUCIBLE.defaultBlockState());
				for (Direction side : Direction.Plane.HORIZONTAL) {
					level.setBlockAndUpdate(pos.relative(side, 2), VeldarBlocks.PEDESTAL.defaultBlockState());
				}
				player.setGameMode(GameType.CREATIVE);
				check(!dev.veldar.VeldarPermissions.isAdmin(player), "the owner test world has no admin bypass");
				player.getAbilities().flying = true;
				player.onUpdateAbilities();
				player.teleportTo(pos.getX() + 0.5, pos.getY() + CrucibleItemPose.CENTER_Y - player.getEyeHeight(), pos.getZ() + 3.5);
				var crucible = (CrucibleBlockEntity) level.getBlockEntity(pos);
				check(crucible.placeOrdinaryItem(new ItemStack(Items.COBBLED_DEEPSLATE)), "block primary is stored");
				var offering = (PedestalBlockEntity) level.getBlockEntity(pos.north(2));
				check(offering.placeItem(new ItemStack(Items.AMETHYST_SHARD)), "offering is stored");
				check(SmallCrucibleRites.start(player, crucible), "rite starts");
				return pos;
			});
			context.waitFor(mc -> mc.level.getBlockEntity(centre) instanceof CrucibleBlockEntity crucible
				&& crucible.getSmallAnimation() != null
				&& crucible.getSmallAnimation().progress(mc.level.getGameTime(), 0) >= .16
				&& crucible.getBlockState().getLightEmission() == 11
				&& mc.level.getBlockState(centre.north(2)).getLightEmission() == 5
				&& mc.level.getBrightness(LightLayer.BLOCK, centre.above()) >= 8, 100);
			Vec3 corner = Vec3.atLowerCornerOf(centre);
			Vec3 idle = corner.add(CrucibleItemPose.center(-1, 0));
			Vec3 raised = renderState(context, centre).itemAnchor;
			check(raised.y > CrucibleItemPose.CENTER_Y + .30, "the rendered active target is above the idle display");
			pressAttackInAir(context, centre, corner.add(raised));
			check(singleplayer.getServer().computeOnServer(server -> {
				var level = server.overworld();
				var crucible = (CrucibleBlockEntity) level.getBlockEntity(centre);
				return CrucibleRiteService.isClaimed(crucible) && crucible.getItem().is(Items.COBBLED_DEEPSLATE)
					&& level.getEntitiesOfClass(ItemEntity.class, new AABB(centre).inflate(3)).isEmpty();
			}), "a real left click on the raised model cannot extract an active primary");

			context.waitFor(mc -> mc.level.getBlockEntity(centre) instanceof CrucibleBlockEntity crucible
				&& crucible.getItem().is(Items.POLISHED_DEEPSLATE), 220);
			pressAttackInAir(context, centre, idle);
			context.waitFor(mc -> mc.level.getBlockEntity(centre) instanceof CrucibleBlockEntity crucible
				&& crucible.getItem().isEmpty(), 40);
			pressAttackInAir(context, centre, idle);
			check(singleplayer.getServer().computeOnServer(server -> {
				var level = server.overworld();
				return level.getBlockState(centre).is(VeldarBlocks.CRUCIBLE)
					&& level.getEntitiesOfClass(ItemEntity.class, new AABB(centre).inflate(3),
						item -> item.getItem().is(Items.POLISHED_DEEPSLATE)).size() == 1;
			}), "repeated real left click drops one result and leaves the casing untouched");

			NameAndId stranger = new NameAndId(new UUID(0, 616), "StrikeStranger");
			singleplayer.getServer().computeOnServer(server -> {
				ServerPlayer player = singleplayer.getConnection().getServerPlayer();
				var level = server.overworld();
				var crucible = (CrucibleBlockEntity) level.getBlockEntity(centre);
				var master = Masters.byId(Veldar.id("dry_wind")).orElseThrow();
				var artifact = MasterService.reissue(server, master, player.nameAndId(), 1).stack();
				check(crucible.placeItem(level, player.getUUID(), artifact), "the owner stores their artifact");
				MasterService.setOwner(server, Veldar.id("dry_wind"), stranger);
				return null;
			});
			context.waitFor(mc -> mc.level.getBlockEntity(centre) instanceof CrucibleBlockEntity crucible
				&& dev.veldar.artifact.Artifacts.isMaster(crucible.getItem()), 40);
			context.waitTicks(12);
			pressAttackInAir(context, centre, idle);
			check(singleplayer.getServer().computeOnServer(server ->
				!((CrucibleBlockEntity) server.overworld().getBlockEntity(centre)).getItem().isEmpty()),
				"real left click by a non-owner leaves the artifact in the slot");
			singleplayer.getServer().computeOnServer(server -> {
				MasterService.setOwner(server, Veldar.id("dry_wind"), singleplayer.getConnection().getServerPlayer().nameAndId());
				return null;
			});
			pressAttackInAir(context, centre, idle);
			context.waitFor(mc -> mc.level.getBlockEntity(centre) instanceof CrucibleBlockEntity crucible
				&& crucible.getItem().isEmpty(), 40);
			check(singleplayer.getServer().computeOnServer(server ->
				server.overworld().getEntitiesOfClass(ItemEntity.class, new AABB(centre).inflate(3),
					item -> dev.veldar.artifact.Artifacts.isMaster(item.getItem())).size() == 1),
				"the real owner click drops exactly one artifact");

			double eyeY = centre.getY() + 1.65;
			singleplayer.getServer().computeOnServer(server -> {
				var level = server.overworld();
				var crucible = (CrucibleBlockEntity) level.getBlockEntity(centre);
				ServerPlayer player = singleplayer.getConnection().getServerPlayer();
				ItemEntity drop = level.getEntitiesOfClass(ItemEntity.class, new AABB(centre).inflate(3),
					item -> dev.veldar.artifact.Artifacts.isMaster(item.getItem())).getFirst();
				ItemStack stored = drop.getItem().copy();
				drop.discard();
				check(crucible.placeItem(level, player.getUUID(), stored), "restage the same artifact");
				player.teleportTo(centre.getX() + .5, eyeY - player.getEyeHeight(), centre.getZ() + 3.5);
				return null;
			});
			context.waitFor(mc -> Math.abs(mc.player.getEyeY() - eyeY) < .02
				&& mc.level.getBlockEntity(centre) instanceof CrucibleBlockEntity crucible && !crucible.getItem().isEmpty(), 40);
			// The shallower sight line crosses the lower transparent corner of the FIXED sprite before hitting the new rim.
			aim(context, centre, idle.add(.30, -.20, 0));
			context.waitFor(mc -> mc.hitResult instanceof BlockHitResult hit && hit.getType() == HitResult.Type.BLOCK
				&& hit.getBlockPos().equals(centre) && hit.getLocation().z < centre.getZ() + .47, 40);
			context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_LEFT);
			context.waitFor(mc -> mc.level.getBlockState(centre).isAir(), 40);
		}
	}

	private static void pressAttackInAir(ClientGameTestContext context, BlockPos centre, Vec3 point) {
		aim(context, centre, point);
		context.waitFor(mc -> mc.hitResult != null && mc.hitResult.getType() == HitResult.Type.MISS, 40);
		context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_LEFT);
		context.waitTicks(3);
	}

	private static void smallRiteLateTrackingAndRestart(ClientGameTestContext context) {
		TestWorldSave save;
		BlockPos centre;
		try (TestSingleplayerContext singleplayer = context.worldBuilder().create()) {
			singleplayer.getConnection().waitForChunksRender();
			centre = singleplayer.getServer().computeOnServer(server -> {
				ServerPlayer player = singleplayer.getConnection().getServerPlayer();
				BlockPos spawn = player.blockPosition();
				BlockPos pos = new BlockPos((spawn.getX() & ~15) + 8, spawn.getY() + 2, (spawn.getZ() & ~15) + 8);
				var level = server.overworld();
				level.setChunkForced(pos.getX() >> 4, pos.getZ() >> 4, true);
				level.setBlock(pos, VeldarBlocks.CRUCIBLE.defaultBlockState(), 3);
				for (Direction side : Direction.Plane.HORIZONTAL) {
					level.setBlock(pos.relative(side, 2), VeldarBlocks.PEDESTAL.defaultBlockState(), 3);
				}
				var crucible = (CrucibleBlockEntity) level.getBlockEntity(pos);
				var offering = (PedestalBlockEntity) level.getBlockEntity(pos.north(2));
				check(crucible.placeOrdinaryItem(new ItemStack(Items.COBBLED_DEEPSLATE)), "ordinary restart fixture has its primary");
				CrucibleTestUtil.loadLegacyStack(offering, server.registryAccess(), new ItemStack(Items.AMETHYST_SHARD, 2));
				player.setGameMode(GameType.SPECTATOR);
				player.teleportTo(pos.getX() + 512.5, pos.getY() + 4, pos.getZ() + 0.5);
				return pos;
			});
			context.waitFor(mc -> mc.player.getX() > centre.getX() + 400 && mc.level.getBlockEntity(centre) == null, 100);
			singleplayer.getServer().computeOnServer(server -> {
				ServerPlayer player = singleplayer.getConnection().getServerPlayer();
				var crucible = (CrucibleBlockEntity) server.overworld().getBlockEntity(centre);
				check(SmallCrucibleRites.start(player, crucible), "small rite starts while the client is out of tracking range");
				player.teleportTo(centre.getX() + 2.5, centre.getY() + 1, centre.getZ() + 2.5);
				return null;
			});
			context.waitFor(mc -> mc.level.getBlockEntity(centre) instanceof CrucibleBlockEntity crucible
				&& crucible.getSmallAnimation() != null
				&& mc.level.getBlockEntity(centre.north(2)) instanceof PedestalBlockEntity pedestal
				&& pedestal.getSmallAnimation() != null && pedestal.getSmallAnimation().offeringIndex() == 0, 100);
			check(singleplayer.getServer().computeOnServer(server ->
				CrucibleRiteService.isClaimed(server.overworld().getBlockEntity(centre))),
				"the rite is still active before stopping the world");
			save = singleplayer.getWorldSave();
		}
		try (TestSingleplayerContext singleplayer = save.open()) {
			singleplayer.getConnection().waitForChunksRender();
			context.waitFor(mc -> mc.level.getBlockEntity(centre) instanceof CrucibleBlockEntity crucible
				&& crucible.getItemForRender().is(Items.COBBLED_DEEPSLATE) && crucible.getSmallAnimation() == null
				&& mc.level.getBlockEntity(centre.north(2)) instanceof PedestalBlockEntity offering
				&& ItemStack.matches(offering.getItemForRender(), new ItemStack(Items.AMETHYST_SHARD, 2))
				&& offering.getSmallAnimation() == null
				&& crucible.getBlockState().getLightEmission() == 0 && offering.getBlockState().getLightEmission() == 0, 100);
			check(singleplayer.getServer().computeOnServer(server -> {
				var level = server.overworld();
				return !CrucibleRiteService.isClaimed(level.getBlockEntity(centre)) && Direction.Plane.HORIZONTAL.stream()
					.noneMatch(side -> CrucibleRiteService.isClaimed(level.getBlockEntity(centre.relative(side, 2))));
			}), "the reopened world leaves all five slots unlocked");
		}
	}

	private static void legacy033World(ClientGameTestContext context) {
		TestWorldSave save;
		try (TestSingleplayerContext singleplayer = context.worldBuilder().create()) {
			save = singleplayer.getWorldSave();
		}
		try {
			java.nio.file.Path target = save.getSaveDirectory();
			try (var paths = java.nio.file.Files.walk(target)) {
				for (java.nio.file.Path path : paths.sorted(java.util.Comparator.reverseOrder()).toList()) {
					java.nio.file.Files.delete(path);
				}
			}
			var resource = CrucibleClientGameTest.class.getResource(
				"/assets/veldar-test/crucible/legacy-033-world/level.dat");
			check(resource != null, "the genuine 0.3.3 world fixture is on the test classpath");
			java.nio.file.Path source = java.nio.file.Path.of(resource.toURI()).getParent();
			try (var paths = java.nio.file.Files.walk(source)) {
				for (java.nio.file.Path path : paths.toList()) {
					java.nio.file.Path destination = target.resolve(source.relativize(path).toString());
					if (java.nio.file.Files.isDirectory(path)) java.nio.file.Files.createDirectories(destination);
					else java.nio.file.Files.copy(path, destination);
				}
			}
		} catch (java.io.IOException | java.net.URISyntaxException error) {
			throw new IllegalStateException("cannot install the genuine 0.3.3 world fixture", error);
		}
		try (TestSingleplayerContext singleplayer = save.open()) {
			singleplayer.getConnection().waitForChunksRender();
			BlockPos centre = new BlockPos(0, -60, -4);
			context.waitFor(mc -> mc.level.getBlockEntity(centre) instanceof CrucibleBlockEntity crucible
				&& !crucible.getItemForRender().isEmpty(), 40);
			check(!renderState(context, centre).item.isEmpty(), "0.3.3 centre artifact is visible in 0.3.4");
			check(renderStates(context, centre).stream().noneMatch(state -> state.item.isEmpty()),
				"all 0.3.3 pedestal items are visible in 0.3.4");
			singleplayer.getServer().computeOnServer(server -> {
				ServerPlayer player = singleplayer.getConnection().getServerPlayer();
				CrucibleBlockEntity crucible = (CrucibleBlockEntity) server.overworld().getBlockEntity(centre);
				var artifact = dev.veldar.artifact.Artifacts.data(crucible.getItem());
				check(artifact != null && artifact.master().equals(java.util.Optional.of(Veldar.id("dry_wind")))
					&& artifact.stage() == 1 && artifact.owner().map(dev.veldar.artifact.Grant::id).equals(
						java.util.Optional.of(player.getUUID())), "0.3.3 master artifact identity and owner survive");
				var entry = dev.veldar.data.MasterRegistry.get(server).entry(Veldar.id("dry_wind"));
				check(entry.stage() == 1 && entry.instance().equals(artifact.instance())
					&& entry.owner().map(dev.veldar.artifact.Grant::id).equals(java.util.Optional.of(player.getUUID())),
					"0.3.3 persistent master registry matches its artifact");
				for (Direction direction : List.of(Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST)) {
					PedestalBlockEntity pedestal = (PedestalBlockEntity) server.overworld().getBlockEntity(centre.relative(direction, 2));
					check(pedestal.getItem().is(Items.IRON_INGOT) && pedestal.getItem().getCount() == 1,
						"0.3.3 pedestal stack survives in every direction");
				}
				ItemStack stock = crucible.getStock(player.getUUID()).getFirst();
				check(stock.is(Items.DIAMOND) && stock.getCount() == 3 && stock.get(
					net.minecraft.core.component.DataComponents.CUSTOM_NAME).equals(net.minecraft.network.chat.Component.literal(
						"0.3.3 persistent stock")), "0.3.3 owner stock and components survive");
				check(ItemStack.matches(new ItemStack(Items.EMERALD, 2), crucible.getStock(
					java.util.UUID.fromString("12345678-1234-5678-1234-567812345678")).getFirst()),
					"0.3.3 second owner stock survives separately");
				ItemStack inventory = player.getInventory().getItem(2);
				check(inventory.is(Items.GOLDEN_APPLE) && inventory.getCount() == 7 && inventory.get(
					net.minecraft.core.component.DataComponents.CUSTOM_NAME).equals(net.minecraft.network.chat.Component.literal(
						"0.3.3 inventory")), "0.3.3 player inventory and components survive");
				check(dev.veldar.mana.ManaService.centi(player) == 1800, "0.3.3 player mana survives at its stored reserve");
				var growth = player.getAttached(dev.veldar.data.VeldarAttachments.MANA_GROWTH);
				check(growth != null && growth.awakening() && growth.camps().isEmpty(),
					"0.3.3 mana attachment reads through the expanded 0.3.4 schema");
				ItemStack storedArtifact = crucible.getItem();
				var master = artifact.master().orElseThrow();
				var registry = dev.veldar.data.MasterRegistry.get(server);
				check(AccessService.check(player.getUUID(), storedArtifact, registry) == AccessResult.GRANTED,
					"the saved owner has access to the saved stack");

				NameAndId newOwner = new NameAndId(new UUID(0, 1001), "LegacyOwner");
				NameAndId ally = new NameAndId(new UUID(0, 1002), "LegacyAlly");
				MasterService.setOwner(server, master, newOwner);
				MasterService.reissue(server, Masters.byId(master).orElseThrow(), newOwner);
				MasterService.allow(server, master, ally);
				check(!registry.entry(master).instance().equals(artifact.instance()), "the saved stack retains its earlier UUID");
				check(AccessService.check(newOwner.id(), storedArtifact, registry) == AccessResult.GRANTED,
					"the current owner can use the earlier stack");
				check(AccessService.check(ally.id(), storedArtifact, registry) == AccessResult.GRANTED,
					"the current ally can use the earlier stack");
				check(AccessService.check(player.getUUID(), storedArtifact, registry) == AccessResult.DENIED,
					"the old owner loses access to the stored stack");
				return null;
			});
			aim(context, centre, new Vec3(centre.getX() + 0.5, centre.getY() + 1.0, centre.getZ() + 0.5));
			context.takeScreenshot("crucible_034_legacy_033_world");
			singleplayer.getServer().runOnServer(server -> {
				ServerPlayer player = singleplayer.getConnection().getServerPlayer();
				var crucible = (CrucibleBlockEntity) player.level().getBlockEntity(centre);
				ItemStack saved = crucible.getStock(player.getUUID()).getFirst();
				int before = player.getInventory().countItem(saved.getItem());
				check(player.getInventory().add(crucible.takeItem(player.getUUID(), true).orElseThrow()),
					"the old centre item is returned before reclaiming the shards");
				int emptySlot = java.util.stream.IntStream.range(0, 9)
					.filter(slot -> player.getInventory().getItem(slot).isEmpty()).findFirst().orElseThrow();
				player.getInventory().setSelectedSlot(emptySlot);
				player.setShiftKeyDown(true);
				try {
					var hit = new net.minecraft.world.phys.BlockHitResult(Vec3.atCenterOf(centre), Direction.UP, centre, false);
					check(player.gameMode.useItemOn(player, player.level(), ItemStack.EMPTY, InteractionHand.MAIN_HAND, hit).consumesAction(),
						"the legacy owner can recover the original saved stack with the normal block interaction");
					check(crucible.getStock(player.getUUID()).isEmpty(), "the recovered legacy stack is removed");
					check(player.getInventory().getNonEquipmentItems().stream().anyMatch(stack -> ItemStack.matches(saved, stack)),
						"the original legacy stack and its components reach the owner");
					player.getInventory().setSelectedSlot(java.util.stream.IntStream.range(0, 9)
						.filter(slot -> player.getInventory().getItem(slot).isEmpty()).findFirst().orElseThrow());
					player.gameMode.useItemOn(player, player.level(), ItemStack.EMPTY, InteractionHand.MAIN_HAND, hit);
					check(player.getInventory().countItem(saved.getItem()) == before + saved.getCount(),
						"retry cannot duplicate the old stack");
				} finally {
					player.setShiftKeyDown(false);
				}
			});
		}
		try (TestSingleplayerContext singleplayer = save.open()) {
			singleplayer.getConnection().waitForChunksRender();
			singleplayer.getServer().runOnServer(server -> {
				ServerPlayer player = singleplayer.getConnection().getServerPlayer();
				var crucible = (CrucibleBlockEntity) player.level().getBlockEntity(new BlockPos(0, -60, -4));
				check(crucible.getStock(player.getUUID()).isEmpty(), "legacy retrieval survives a complete world restart");
				check(ItemStack.matches(new ItemStack(Items.EMERALD, 2), crucible.getStock(
					java.util.UUID.fromString("12345678-1234-5678-1234-567812345678")).getFirst()), "other owner's stock survives recovery and restart");
			});
		}
	}

	private static RestartSnapshot startActiveRite(TestSingleplayerContext singleplayer, BlockPos centre) {
		return singleplayer.getServer().computeOnServer(server -> {
			ServerPlayer owner = singleplayer.getConnection().getServerPlayer();
			CrucibleBlockEntity crucible = (CrucibleBlockEntity) server.overworld().getBlockEntity(centre);
			var step = dev.veldar.ritual.Rituals.stage2(Veldar.id("dry_wind")).orElseThrow();
			List<ItemStack> stock = CrucibleTestUtil.legacyDryWindStock();
			crucible.setStock(owner.getUUID(), stock);
			for (BlockPos offset : CrucibleLayout.LARGE.pedestals()) {
				BlockPos pos = centre.offset(offset);
				if (!(server.overworld().getBlockEntity(pos) instanceof PedestalBlockEntity)) {
					server.overworld().setBlockAndUpdate(pos, VeldarBlocks.PEDESTAL.defaultBlockState());
				}
			}
			var positions = CrucibleLayout.LARGE.pedestals();
			int slot = 0;
			for (var requirement : step.requirements()) {
				ItemStack stack = new ItemStack(net.minecraft.core.registries.BuiltInRegistries.ITEM
					.get(requirement.item()).orElseThrow().value(), requirement.count());
				if (requirement.signedByOwner()) {
					stack.set(net.minecraft.core.component.DataComponents.WRITTEN_BOOK_CONTENT,
						new net.minecraft.world.item.component.WrittenBookContent(net.minecraft.server.network.Filterable.passThrough("Рука"),
							owner.getGameProfile().name(), 0, List.of(), true));
				}
				while (!stack.isEmpty()) {
					var pedestal = (PedestalBlockEntity) server.overworld().getBlockEntity(centre.offset(positions.get(slot++)));
					check(pedestal.placeItem(stack) && pedestal.getItem().getCount() == 1, "restart fixture stores one item");
				}
			}
			List<dev.veldar.mana.reserve.CampId> camps = new java.util.ArrayList<>(4);
			for (int i = 0; i < 4; i++) {
				camps.add(new dev.veldar.mana.reserve.CampId(net.minecraft.world.level.Level.OVERWORLD,
					new net.minecraft.world.level.ChunkPos(i, 0)));
			}
			owner.setAttached(dev.veldar.data.VeldarAttachments.MANA_GROWTH,
				new dev.veldar.data.ManaGrowth(true, false, false, false, camps, false, List.of()));
			dev.veldar.mana.ManaService.set(owner, 3000);
			check(dev.veldar.rite.crucible.CrucibleRiteService.start(owner, crucible), "active rite starts before the real server stop");
			for (int i = 0; i < 25; i++) dev.veldar.rite.crucible.CrucibleRiteService.tick(crucible);
			check(dev.veldar.rite.crucible.CrucibleRiteService.state(server.overworld(), centre).isPresent(),
				"rite is still active immediately before the real server stop");
			return snapshot(owner, crucible);
		});
	}

	private static RestartSnapshot completeRestartedRite(TestSingleplayerContext singleplayer, BlockPos centre, RestartSnapshot interrupted) {
		return singleplayer.getServer().computeOnServer(server -> {
			ServerPlayer owner = singleplayer.getConnection().getServerPlayer();
			var crucible = (CrucibleBlockEntity) server.overworld().getBlockEntity(centre);
			check(CrucibleRiteService.start(owner, crucible), "the player restarts the promotion explicitly");
			int duration = crucible.getSmallAnimation().duration();
			CrucibleRiteService.setFlawRollForTest(server.overworld(), centre, () -> 9999);
			try {
				for (int i = 0; i < duration; i++) CrucibleRiteService.tick(crucible);
			} finally {
				CrucibleRiteService.setFlawRollForTest(server.overworld(), centre, null);
			}
			var completed = snapshot(owner, crucible);
			check(completed.instance().equals(interrupted.instance()) && completed.stage() == 2,
				"the original instance reaches stage II");
			check(Artifacts.data(crucible.getItem()).stage() == 2, "stage II applies to the centre item immediately");
			check(completed.revision() == interrupted.revision() + 1, "the promotion writes one revision");
			check(completed.manaCenti() == interrupted.manaCenti() - 1200, "the promotion spends exactly 12 Ether");
			check(completed.reserve() == interrupted.reserve() + 8, "promotion awards eight reserve once");
			check(completed.credits().equals(List.of(new ReserveCredit(CrucibleRiteReserve.STAGE_2.id(), completed.instance()))),
				"the only reserve credit belongs to the promoted instance");
			check(completed.stock().equals(interrupted.stock()), "promotion preserves every stack of legacy stock");
			check(CrucibleLayout.LARGE.pedestals().stream().allMatch(offset ->
				((PedestalBlockEntity) server.overworld().getBlockEntity(centre.offset(offset))).getItem().isEmpty()),
				"promotion consumes every individual offering");
			return completed;
		});
	}

	private static RestartSnapshot snapshot(ServerPlayer owner, CrucibleBlockEntity crucible) {
		var level = owner.level();
		var server = level.getServer();
		var ops = server.registryAccess().createSerializationContext(net.minecraft.nbt.NbtOps.INSTANCE);
		var data = Artifacts.data(crucible.getItem());
		var entry = MasterRegistry.get(server).entry(data.master().orElseThrow(), data.instance());
		var offerings = CrucibleLayout.LARGE.pedestals().stream().map(offset -> {
			var at = (PedestalBlockEntity) level.getBlockEntity(crucible.getBlockPos().offset(offset));
			return ItemStack.OPTIONAL_CODEC.encodeStart(ops, at.getItem()).getOrThrow();
		}).toList();
		var stock = crucible.getStock(owner.getUUID()).stream().map(stack -> ItemStack.CODEC.encodeStart(ops, stack).getOrThrow()).toList();
		return new RestartSnapshot(ItemStack.CODEC.encodeStart(ops, crucible.getItem()).getOrThrow(), offerings, stock,
			data.instance(), entry.stage(), entry.revision(), ManaService.centi(owner), ManaRules.reserve(owner),
			VeldarAttachments.growth(owner).credits());
	}

	private static void assertRestartedRite(TestSingleplayerContext singleplayer, BlockPos centre, RestartSnapshot snapshot) {
		singleplayer.getServer().computeOnServer(server -> {
			ServerPlayer owner = singleplayer.getConnection().getServerPlayer();
			CrucibleBlockEntity crucible = (CrucibleBlockEntity) server.overworld().getBlockEntity(centre);
			check(dev.veldar.rite.crucible.CrucibleRiteService.state(server.overworld(), centre).isEmpty(),
				"the new server has no resumed rite state");
			check(!dev.veldar.rite.crucible.CrucibleRiteService.isClaimed(crucible), "the new server has no centre claim");
			check(sameExactStack(snapshot.centre(), crucible.getItemForRender(), server.registryAccess()),
				"restart centre stack is visible and exact");
			check(crucible.getSmallAnimation() == null, "restart clears the centre projection");
			for (BlockPos offset : CrucibleLayout.LARGE.pedestals()) {
				var pedestal = (PedestalBlockEntity) server.overworld().getBlockEntity(centre.offset(offset));
				check(!dev.veldar.rite.crucible.CrucibleRiteService.isClaimed(pedestal), "restart releases every pedestal");
				check(pedestal.getSmallAnimation() == null, "restart clears the offering projection");
			}
			for (int i = 0; i < snapshot.offerings().size(); i++) {
				var pedestal = (PedestalBlockEntity) server.overworld().getBlockEntity(centre.offset(CrucibleLayout.LARGE.pedestals().get(i)));
				check(!dev.veldar.rite.crucible.CrucibleRiteService.isClaimed(pedestal), "the new server has no pedestal claim");
				check(sameExactStack(snapshot.offerings().get(i), pedestal.getItem(), server.registryAccess()),
					"restart offering remains exact");
				check(ItemStack.matches(pedestal.getItem(), pedestal.getItemForRender()), "restart offering is not hidden");
			}
			check(server.overworld().getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class,
				new net.minecraft.world.phys.AABB(centre).inflate(8)).isEmpty(), "restart creates no lost or duplicate item entities");
			for (int i = 0; i < 320; i++) dev.veldar.rite.crucible.CrucibleRiteService.tick(crucible);
			check(dev.veldar.mana.ManaService.centi(owner) == snapshot.manaCenti(), "restart does not charge mana");
			List<ItemStack> loadedStock = crucible.getStock(owner.getUUID());
			check(loadedStock.size() == snapshot.stock().size(), "restart preserves every stock stack");
			for (int i = 0; i < loadedStock.size(); i++) {
				check(sameExactStack(snapshot.stock().get(i), loadedStock.get(i), server.registryAccess()),
					"restart does not charge shards");
			}
			var entry = MasterRegistry.get(server).entry(Veldar.id("dry_wind"), snapshot.instance());
			var data = Artifacts.data(crucible.getItem());
			check(data.instance().equals(snapshot.instance()) && data.stage() == snapshot.stage(),
				"restart keeps the instance and its stage on the centre stack");
			check(entry.stage() == snapshot.stage() && entry.revision() == snapshot.revision(),
				"restart keeps the instance stage and revision in the registry");
			check(ManaRules.reserve(owner) == snapshot.reserve() && VeldarAttachments.growth(owner).credits().equals(snapshot.credits()),
				"restart keeps the earned reserve without a second award");
			check(dev.veldar.rite.crucible.CrucibleRiteService.state(server.overworld(), centre).isEmpty(),
				"rite remains inactive after post-restart ticks");
			return null;
		});
	}

	private static boolean sameExactStack(net.minecraft.nbt.Tag expected, ItemStack actual,
			net.minecraft.core.RegistryAccess registries) {
		var ops = registries.createSerializationContext(net.minecraft.nbt.NbtOps.INSTANCE);
		return expected.equals(ItemStack.OPTIONAL_CODEC.encodeStart(ops, actual).getOrThrow());
	}

	private record RestartSnapshot(net.minecraft.nbt.Tag centre, List<net.minecraft.nbt.Tag> offerings,
		List<net.minecraft.nbt.Tag> stock, UUID instance, int stage, int revision, int manaCenti,
		int reserve, List<ReserveCredit> credits) {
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
