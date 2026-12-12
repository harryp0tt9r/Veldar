package dev.veldar.test;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Predicate;

import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.ServerboundCustomPayloadPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.event.player.ItemEvents;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.fabricmc.fabric.impl.networking.RegistrationPayload;

import dev.veldar.artifact.Artifacts;
import dev.veldar.block.BlockGuards;
import dev.veldar.block.PlacedBlocks;
import dev.veldar.data.VeldarAttachments;
import dev.veldar.item.VeldarComponents;
import dev.veldar.mana.ManaService;
import dev.veldar.mana.ManaStats;
import dev.veldar.net.EarthworksAreaRequestPayload;
import dev.veldar.net.EarthworksAreaViewPayload;
import dev.veldar.net.EarthworksPreviewPayload;
import dev.veldar.net.EarthworksPreviewSeenPayload;
import dev.veldar.power.KeyPressHandler;
import dev.veldar.power.PowerKey;
import dev.veldar.rumble.Earthworks;
import dev.veldar.rumble.EarthworksArea;
import dev.veldar.sign.SignService;

@SuppressWarnings("UnstableApiUsage")
public class EarthworksGameTest {
	private static Predicate<UseOnContext> veto = context -> false;

	static {
		ItemEvents.USE_ON.register(context -> veto.test(context) ? InteractionResult.FAIL : null);
	}

	@GameTest
	public void previewConfirmationAndMaterialBudget(GameTestHelper helper) {
		withBuilder(helper, (scene, conn) -> {
			ServerPlayer player = conn.player();
			BlockPos anchor = scene.set(3, 2, 2, Blocks.STONE);
			aimFromSouth(player, anchor);
			BlockPos first = scene.set(3, 2, 3, Blocks.AIR);
			BlockPos occupied = scene.set(4, 2, 3, Blocks.STONE_BRICKS);
			BlockPos second = scene.set(2, 2, 3, Blocks.AIR);
			BlockPos beyond = scene.set(3, 2, 4, Blocks.AIR);
			player.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.DIRT, 2));

			press(player);
			EarthworksPreviewPayload preview = lastPreview(conn);
			helper.assertValueEqual(preview.cells(), List.of(first, second), "near row, center first, occupied cell skipped");
			helper.assertTrue(scene.air(first) && scene.air(second), "preview does not change the world");
			helper.assertTrue(SignService.has(player, Earthworks.POWER), "preview has a timed sign");
			helper.assertValueEqual(ManaService.centi(player), 1000, "preview is free");

			press(player);
			helper.assertTrue(scene.air(first) && scene.air(second), "a second H before the contour is seen places nothing");
			helper.assertValueEqual(player.getOffhandItem().getCount(), 2, "unseen contours consume no ground");
			helper.assertValueEqual(ManaService.centi(player), 1000, "unseen contours cost no Ether");
			seen(player, preview);
			helper.assertTrue(scene.air(first) && scene.air(second), "acknowledging the contour is not a placement");
			press(player);
			helper.assertTrue(scene.is(first, Blocks.DIRT) && scene.is(second, Blocks.DIRT), "the two outlined cells were placed");
			helper.assertTrue(scene.is(occupied, Blocks.STONE_BRICKS) && scene.air(beyond), "the build and unpreviewed cell stay intact");
			helper.assertTrue(player.getOffhandItem().isEmpty(), "two blocks consumed");
			helper.assertTrue(PlacedBlocks.contains(scene.level, first), "placement was recorded through vanilla");
			helper.assertValueEqual(ManaService.centi(player), 800, "one Ether per successful cell");
			helper.assertValueEqual(ManaStats.spentCenti(player.getUUID(), Earthworks.POWER), 200L, "ledger counts actual placements");
			helper.assertFalse(SignService.has(player, Earthworks.POWER), "the completed outline is cleared");

			press(player);
			helper.assertValueEqual(ManaService.centi(player), 800, "repeated H cannot spend on an empty stack");
		});
		helper.succeed();
	}

	@GameTest
	public void cancelRedirectAndRevalidateProtection(GameTestHelper helper) {
		withBuilder(helper, (scene, conn) -> {
			ServerPlayer player = conn.player();
			BlockPos a = scene.set(2, 2, 2, Blocks.STONE);
			BlockPos b = scene.set(5, 2, 2, Blocks.STONE);
			BlockPos fillA = scene.set(2, 2, 3, Blocks.AIR);
			BlockPos fillB = scene.set(5, 2, 3, Blocks.AIR);
			BlockPos other = scene.set(6, 2, 3, Blocks.AIR);
			player.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.COARSE_DIRT, 6));
			aimFromSouth(player, a);
			press(player);
			helper.assertTrue(lastPreview(conn).cells().contains(fillA), "first face was previewed");
			player.setShiftKeyDown(true);
			press(player);
			player.setShiftKeyDown(false);
			helper.assertValueEqual(lastPreview(conn).cells(), List.of(), "crouching H cleared the contour");
			helper.assertTrue(scene.air(fillA), "cancellation placed nothing");

			press(player);
			aimFromSouth(player, b);
			press(player);
			EarthworksPreviewPayload preview = lastPreview(conn);
			helper.assertTrue(preview.cells().contains(fillB) && scene.air(fillA) && scene.air(fillB),
				"moving to a different face opened a new preview");
			seen(player, preview);
			for (int x = 4; x <= 6; x++) {
				for (int z = 3; z <= 4; z++) scene.set(x, 2, z, Blocks.AIR);
			}
			BlockGuards.Guard guard = (level, who, pos, state) -> pos.equals(fillB) ? "test_claim" : null;
			scene.setAbs(other, Blocks.STONE_BRICKS.defaultBlockState());
			BlockGuards.register(BlockGuards.Scope.ZONES, guard);
			try {
				press(player);
			} finally {
				BlockGuards.unregister(guard);
			}
			helper.assertTrue(scene.air(fillB), "a new protection veto survived confirmation");
			helper.assertTrue(scene.is(other, Blocks.STONE_BRICKS), "a freshly occupied cell survived confirmation");
			helper.assertValueEqual(player.getOffhandItem().getCount(), 2, "only four successfully placed blocks leave the offhand");
			helper.assertValueEqual(ManaService.centi(player), 600, "blocked cells consume no Ether");
		});
		helper.succeed();
	}

	@GameTest
	public void limitedEtherAndChangedMaterialNeedAReview(GameTestHelper helper) {
		withBuilder(helper, (scene, conn) -> {
			ServerPlayer player = conn.player();
			BlockPos a = scene.set(3, 2, 2, Blocks.STONE);
			BlockPos center = scene.set(3, 2, 3, Blocks.AIR);
			aimFromSouth(player, a);
			player.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.SAND, 6));
			press(player);
			helper.assertFalse(SignService.has(player, Earthworks.POWER), "falling blocks cannot be previewed");
			player.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.DIRT, 6));
			ManaService.set(player, 150);
			press(player);
			EarthworksPreviewPayload old = lastPreview(conn);
			helper.assertValueEqual(old.cells(), List.of(center), "only one affordable block is shown");
			player.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.CLAY, 6));
			press(player);
			EarthworksPreviewPayload current = lastPreview(conn);
			helper.assertTrue(scene.air(center), "a new offhand material never confirms another material's preview");
			seen(player, old);
			press(player);
			helper.assertTrue(scene.air(center), "an acknowledgement for the old material cannot authorize the new contour");
			seen(player, current);
			press(player);
			helper.assertTrue(scene.is(center, Blocks.CLAY), "confirm the new material");
			helper.assertValueEqual(ManaService.centi(player), 50, "one unit was spent");
			helper.assertValueEqual(player.getOffhandItem().getCount(), 5, "one block was spent");
		});
		helper.succeed();
	}

	@GameTest
	public void placementHonorsTheItemUseEvent(GameTestHelper helper) {
		withBuilder(helper, (scene, conn) -> {
			ServerPlayer player = conn.player();
			BlockPos anchor = scene.set(3, 2, 2, Blocks.STONE);
			BlockPos target = scene.set(3, 2, 3, Blocks.AIR);
			aimFromSouth(player, anchor);
			player.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.DIRT));
			press(player);
			EarthworksPreviewPayload preview = lastPreview(conn);
			helper.assertValueEqual(preview.cells(), List.of(target), "one cell was offered");
			seen(player, preview);
			veto = context -> context.getPlayer() == player && context.getClickedPos().equals(target);
			try {
				press(player);
			} finally {
				veto = context -> false;
			}
			helper.assertTrue(scene.air(target), "the item use veto blocked placement");
			helper.assertValueEqual(player.getOffhandItem().getCount(), 1, "the refused ground stays in the offhand");
			helper.assertValueEqual(ManaService.centi(player), 1000, "the refused block costs no Ether");
		});
		helper.succeed();
	}

	@GameTest
	public void requiresASolidFaceAndOrdinaryGround(GameTestHelper helper) {
		withBuilder(helper, (scene, conn) -> {
			ServerPlayer player = conn.player();
			scene.set(3, 1, 2, Blocks.STONE);
			BlockPos anchor = scene.set(3, 2, 2, Blocks.TORCH);
			aimFromSouth(player, anchor);
			ItemStack dirt = new ItemStack(Items.DIRT);
			player.setItemInHand(InteractionHand.OFF_HAND, dirt);
			press(player);
			helper.assertFalse(SignService.has(player, Earthworks.POWER), "a torch cannot support a strip");

			scene.set(3, 2, 2, Blocks.STONE);
			dirt.set(VeldarComponents.ARTIFACT, Artifacts.data(player.getMainHandItem()));
			press(player);
			helper.assertFalse(SignService.has(player, Earthworks.POWER), "ground with a master component cannot be consumed");
			helper.assertValueEqual(dirt.getCount(), 1, "the artifact stays in the offhand");
			helper.assertValueEqual(ManaService.centi(player), 1000, "the two refusals cost nothing");
		});
		helper.succeed();
	}

	@GameTest
	public void selectingASquareInvalidatesThePreviousContour(GameTestHelper helper) {
		withBuilder(helper, (scene, conn) -> {
			ServerPlayer player = conn.player();
			player.connection.handleCustomPayload(new ServerboundCustomPayloadPacket(new RegistrationPayload(
				RegistrationPayload.REGISTER, List.of(EarthworksAreaViewPayload.TYPE.id()))));
			BlockPos anchor = scene.set(3, 2, 2, Blocks.STONE);
			Vec3 hit = Vec3.atCenterOf(anchor);
			player.snapTo(hit.x, anchor.getY(), hit.z + 4);
			player.lookAt(EntityAnchorArgument.Anchor.EYES, hit);
			player.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.DIRT, 9));
			UUID shovel = BlockScene.instance(player.getMainHandItem());

			press(player);
			EarthworksPreviewPayload old = lastPreview(conn);
			helper.assertValueEqual(old.cells().size(), 6, "old players default to the 3×2 strip");
			seen(player, old);

			helper.assertFalse(select(conn, UUID.randomUUID(), "square").accepted(), "a different instance cannot change the saved area");
			helper.assertFalse(select(conn, shovel, "10x10").accepted(), "areas are limited to the supported sizes");
			EarthworksAreaViewPayload selected = select(conn, shovel, "square");
			helper.assertTrue(selected.accepted() && selected.area().equals("square"), "the held shovel can select a square");
			helper.assertFalse(SignService.has(player, Earthworks.POWER), "changing area clears the old preview");
			helper.assertValueEqual(ManaService.centi(player), 1000, "selection is free");

			seen(player, old);
			press(player);
			EarthworksPreviewPayload square = lastPreview(conn);
			helper.assertValueEqual(square.cells().size(), 9, "a 3×3 square is previewed");
			helper.assertTrue(square.cells().contains(anchor.south(3).west()), "the outside corner is included");
			press(player);
			helper.assertTrue(square.cells().stream().allMatch(scene::air), "the previous acknowledgement cannot confirm the square");
			seen(player, square);
			press(player);
			helper.assertValueEqual(scene.count(square.cells(), Blocks.DIRT), 9, "the current contour confirms all nine cells");
			helper.assertTrue(player.getOffhandItem().isEmpty(), "nine blocks were consumed");
			helper.assertValueEqual(ManaService.centi(player), 100, "only successful placements were charged");
		});
		helper.succeed();
	}

	@GameTest
	public void aClientWithoutTheAreaMenuCanStillUseTheStrip(GameTestHelper helper) {
		withBuilder(helper, (scene, conn) -> {
			ServerPlayer player = conn.player();
			BlockPos anchor = scene.set(3, 2, 2, Blocks.STONE);
			aimFromSouth(player, anchor);
			player.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.DIRT, 9));
			player.setAttached(VeldarAttachments.EARTHWORKS_AREA, EarthworksArea.SQUARE);

			press(player);
			EarthworksPreviewPayload strip = lastPreview(conn);
			helper.assertValueEqual(strip.cells().size(), 6, "older clients only receive the original strip");
			seen(player, strip);
			press(player);
			helper.assertValueEqual(scene.count(strip.cells(), Blocks.DIRT), 6, "the older client can still place the strip");
			helper.assertValueEqual(player.getAttached(VeldarAttachments.EARTHWORKS_AREA), EarthworksArea.SQUARE,
				"the saved choice is still available when rejoining with an updated client");
		});
		helper.succeed();
	}

	private static EarthworksAreaViewPayload select(TestUtil.Connected conn, UUID shovel, String area) {
		UUID request = UUID.randomUUID();
		conn.player().connection.handleCustomPayload(new ServerboundCustomPayloadPacket(
			new EarthworksAreaRequestPayload(request, shovel, Optional.of(area))));
		return TestUtil.Connected.only(conn.sent(), ClientboundCustomPayloadPacket.class).stream()
			.map(ClientboundCustomPayloadPacket::payload)
			.filter(EarthworksAreaViewPayload.class::isInstance)
			.map(EarthworksAreaViewPayload.class::cast)
			.filter(view -> view.requestId().equals(request)).findFirst().orElseThrow();
	}

	private static void withBuilder(GameTestHelper helper, BiConsumer<BlockScene, TestUtil.Connected> body) {
		TestUtil.withMasters(helper, () -> {
			TestUtil.Connected conn = TestUtil.connect(helper);
			ServerPlayer player = conn.player();
			try (BlockScene scene = new BlockScene(helper)) {
				player.setGameMode(GameType.SURVIVAL);
				player.setItemInHand(InteractionHand.MAIN_HAND, TestUtil.master(helper, "earth_rumble", player.nameAndId(), 2));
				player.connection.handleCustomPayload(new ServerboundCustomPayloadPacket(new RegistrationPayload(
					RegistrationPayload.REGISTER, List.of(EarthworksPreviewPayload.TYPE.id()))));
				scene.ringOwner(player.getUUID());
				scene.cube(0, 2, 2, 8, 2, 5, Blocks.AIR);
				ManaService.fill(player);
				body.accept(scene, conn);
			} finally {
				ManaTestUtil.done(player);
				conn.leave();
			}
		}, "earth_rumble");
	}

	private static void aimFromSouth(ServerPlayer player, BlockPos anchor) {
		Vec3 hit = Vec3.atCenterOf(anchor);
		player.snapTo(hit.x, anchor.getY(), hit.z + 3.75);
		player.lookAt(EntityAnchorArgument.Anchor.EYES, hit);
	}

	private static void press(ServerPlayer player) {
		KeyPressHandler.handle(player, PowerKey.H);
	}

	private static void seen(ServerPlayer player, EarthworksPreviewPayload preview) {
		player.connection.handleCustomPayload(new ServerboundCustomPayloadPacket(new EarthworksPreviewSeenPayload(preview.preview())));
	}

	private static EarthworksPreviewPayload lastPreview(TestUtil.Connected conn) {
		return TestUtil.Connected.only(conn.sent(), ClientboundCustomPayloadPacket.class).stream()
			.map(ClientboundCustomPayloadPacket::payload)
			.filter(EarthworksPreviewPayload.class::isInstance)
			.map(EarthworksPreviewPayload.class::cast).reduce((older, latest) -> latest).orElseThrow();
	}
}
