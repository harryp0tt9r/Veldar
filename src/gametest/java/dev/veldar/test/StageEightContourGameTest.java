package dev.veldar.test;

import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

import net.minecraft.commands.arguments.EntityAnchorArgument.Anchor;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.ServerboundCustomPayloadPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.fabricmc.fabric.impl.networking.RegistrationPayload;

import dev.veldar.artifact.Artifacts;
import dev.veldar.block.BlockBreaker;
import dev.veldar.cooldown.CooldownService;
import dev.veldar.mana.ManaService;
import dev.veldar.net.ContourPreviewPayload;
import dev.veldar.net.EarthworksPreviewSeenPayload;
import dev.veldar.power.AbilityPreferencesService;
import dev.veldar.power.KeyPressHandler;
import dev.veldar.power.PowerKey;
import dev.veldar.power.PowerPreferences.Choice;
import dev.veldar.rumble.Contour;
import dev.veldar.sensitive.SensitiveKind;

@SuppressWarnings("UnstableApiUsage")
public class StageEightContourGameTest {
	private static ServerPlayer replaceOffhandFor;
	private static BlockPos replaceOffhandAt;

	static {
		UseBlockCallback.EVENT.register((player, level, hand, hit) -> {
			if (player == replaceOffhandFor && hand == InteractionHand.OFF_HAND && hit.getBlockPos().equals(replaceOffhandAt)) {
				player.setItemInHand(hand, player.getItemInHand(hand).copy());
			}
			return InteractionResult.PASS;
		});
	}

	@GameTest
	public void acknowledgedContourCutsAndFillsWithOneDirt(GameTestHelper helper) {
		checkContour(helper, false);
	}

	@GameTest
	public void tunedShovelKeepsTheSameContourOnH(GameTestHelper helper) {
		checkContour(helper, true);
	}

	private static void checkContour(GameTestHelper helper, boolean tuned) {
		withContour(helper, tuned, scene -> {
			ServerPlayer player = scene.player();
			ContourPreviewPayload old = scene.preview(helper);
			var level = player.level();
			KeyPressHandler.handle(player, PowerKey.H);
			helper.assertTrue(BlockBreaker.jobsOf(player).isEmpty(), "an unacknowledged contour changes nothing");

			var witness = SensitiveKind.LOST.type().create(level, EntitySpawnReason.COMMAND);
			witness.snapTo(player.position().add(0, 2, 0));
			level.addFreshEntity(witness);
			try {
				player.setShiftKeyDown(true);
				KeyPressHandler.handle(player, PowerKey.H);
				helper.assertTrue(witness.reactionTicks() == 0, "canceling a live Contour preview emits no pulse");
			} finally {
				player.setShiftKeyDown(false);
				witness.discard();
			}
			ContourPreviewPayload preview = scene.preview(helper);
			helper.assertFalse(old.preview().equals(preview.preview()), "canceling and reopening issues a fresh preview ID");

			scene.confirm(old);
			helper.assertTrue(BlockBreaker.jobsOf(player).isEmpty(), "a delayed ACK for the canceled contour cannot authorize the replacement");

			var bystander = ObeliskTestUtil.survivor(helper, 5.5, 1.5, 5.5);
			try {
				acknowledge(bystander.player(), preview);
				KeyPressHandler.handle(player, PowerKey.H);
				helper.assertTrue(BlockBreaker.jobsOf(player).isEmpty(), "an ACK from another player cannot authorize the edit");
				helper.assertValueEqual(ManaService.centi(player), scene.mana(), "neither invalid ACK charges Ether");
				helper.assertValueEqual(player.getOffhandItem().getCount(), 1, "neither invalid ACK consumes the material");
				helper.assertTrue(CooldownService.ready(player, Contour.POWER), "neither invalid ACK starts a cooldown");
			} finally {
				bystander.leave();
			}

			scene.confirm(preview);
			BlockBreaker.runPasses(List.of(player), 1);
			helper.assertTrue(level.getBlockState(scene.low()).is(Blocks.DIRT) && level.getBlockState(scene.high()).isAir(),
				"the exact fill emptied the offhand and the cut still happened");
			helper.assertTrue(player.getOffhandItem().isEmpty(), "one dirt used");
			helper.assertTrue(level.getBlockState(scene.building()).is(Blocks.STONE_BRICKS), "building stayed intact");
			helper.assertValueEqual(ManaService.centi(player), scene.mana() - 800, "one payment for the plot");
		});
		helper.succeed();
	}

	@GameTest
	public void contourConsumesTheReplacementHandStack(GameTestHelper helper) {
		withContour(helper, scene -> {
			ServerPlayer player = scene.player();
			ItemStack detached = player.getOffhandItem();
			scene.confirm(scene.preview(helper));
			replaceOffhandFor = player;
			replaceOffhandAt = scene.low();
			try {
				BlockBreaker.runPasses(List.of(player), 1);
			} finally {
				replaceOffhandFor = null;
				replaceOffhandAt = null;
			}
			helper.assertTrue(player.level().getBlockState(scene.low()).is(Blocks.DIRT), "the accepted replacement stack placed dirt");
			helper.assertTrue(player.getOffhandItem().isEmpty(), "the actual hand was charged");
			helper.assertValueEqual(detached.getCount(), 1, "the detached stack was untouched");
			helper.assertValueEqual(ManaService.centi(player), scene.mana() - 800, "one payment for the plot");
		});
		helper.succeed();
	}

	@GameTest
	public void sameWorldTeleportAfterConfirmationCancelsContour(GameTestHelper helper) {
		withContour(helper, scene -> {
			ServerPlayer player = scene.player();
			scene.confirm(scene.preview(helper));
			helper.assertValueEqual(BlockBreaker.jobsOf(player).size(), 1, "H confirmation scheduled the job");
			// Stay inside BlockBreaker's 32-block limit and just outside normal interaction range.
			var remote = player.position().add(9, 0, 0);
			player.connection.teleport(remote.x, remote.y, remote.z, player.getYRot(), player.getXRot());
			BlockBreaker.runPasses(List.of(player), 1);
			helper.assertTrue(player.level().getBlockState(scene.low()).isAir(), "the remote job did not add any ground");
			helper.assertTrue(player.level().getBlockState(scene.high()).is(Blocks.DIRT), "the remote job did not cut any ground");
			helper.assertValueEqual(player.getOffhandItem().getCount(), 1, "material unchanged");
			helper.assertValueEqual(ManaService.centi(player), scene.mana(), "ether unchanged");
			helper.assertTrue(CooldownService.ready(player, Contour.POWER), "no cooldown for canceled work");
		});
		helper.succeed();
	}

	private record Scene(TestUtil.Connected connected, BlockPos high, BlockPos low, BlockPos building, int mana) {
		ServerPlayer player() {
			return connected.player();
		}

		ContourPreviewPayload preview(GameTestHelper helper) {
			helper.assertTrue(KeyPressHandler.handle(player(), PowerKey.H).fired().contains(Contour.POWER), "preview from H");
			ContourPreviewPayload preview = TestUtil.Connected.only(connected.sent(), ClientboundCustomPayloadPacket.class).stream()
				.map(ClientboundCustomPayloadPacket::payload).filter(ContourPreviewPayload.class::isInstance)
				.map(ContourPreviewPayload.class::cast).filter(payload -> payload.ticks() > 0).findFirst().orElseThrow();
			helper.assertTrue(preview.cuts().contains(high) && preview.fills().equals(List.of(low)), "red and green cells");
			helper.assertFalse(preview.cuts().contains(building), "masonry does not enter the contour");
			return preview;
		}

		void confirm(ContourPreviewPayload preview) {
			acknowledge(player(), preview);
			KeyPressHandler.handle(player(), PowerKey.H);
		}
	}

	private static void acknowledge(ServerPlayer player, ContourPreviewPayload preview) {
		player.connection.handleCustomPayload(new ServerboundCustomPayloadPacket(new EarthworksPreviewSeenPayload(preview.preview())));
	}

	private static void withContour(GameTestHelper helper, Consumer<Scene> run) {
		withContour(helper, false, run);
	}

	private static void withContour(GameTestHelper helper, boolean tuned, Consumer<Scene> run) {
		TestUtil.withMasters(helper, () -> {
			var level = helper.getLevel();
			var connected = ObeliskTestUtil.survivor(helper, 3.5, 1.5, 5.5);
			var player = connected.player();
			try {
				ItemStack shovel = TestUtil.master(helper, "earth_rumble", player.nameAndId(), 3);
				player.setItemSlot(EquipmentSlot.MAINHAND, shovel);
				player.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.DIRT));
				ChillTestUtil.credits(player, 40);
				ManaService.fill(player);
				player.connection.handleCustomPayload(new ServerboundCustomPayloadPacket(new RegistrationPayload(
					RegistrationPayload.REGISTER, List.of(ContourPreviewPayload.TYPE.id()))));
				Choice choice = new Choice(Artifacts.data(shovel).instance(), Contour.POWER);
				helper.assertFalse(AbilityPreferencesService.request(player, PowerKey.H, Optional.of(choice)).rejected(),
					"the player selected the stage-III H");
				if (tuned) {
					var server = level.getServer();
					helper.assertTrue(TestUtil.command(server, server.createCommandSourceStack(),
						"veldar tune earth_rumble veldar:radunitsa_guard").succeeded(), "the stage-III combat tuning opens");
				}
				BlockPos base = helper.absolutePos(new BlockPos(3, 1, 3));
				BlockPos high = base.west().above();
				BlockPos low = base.east();
				BlockPos building = base.north().above();
				level.setBlockAndUpdate(base, Blocks.STONE.defaultBlockState());
				level.setBlockAndUpdate(high.below(), Blocks.STONE.defaultBlockState());
				level.setBlockAndUpdate(high, Blocks.DIRT.defaultBlockState());
				level.setBlockAndUpdate(low, Blocks.AIR.defaultBlockState());
				level.setBlockAndUpdate(low.below(), Blocks.STONE.defaultBlockState());
				level.setBlockAndUpdate(building, Blocks.STONE_BRICKS.defaultBlockState());
				player.lookAt(Anchor.EYES, Vec3.atBottomCenterOf(base.above()).add(0, -.01, 0));
				run.accept(new Scene(connected, high, low, building, ManaService.centi(player)));
			} finally {
				connected.leave();
			}
		}, "earth_rumble");
	}
}
