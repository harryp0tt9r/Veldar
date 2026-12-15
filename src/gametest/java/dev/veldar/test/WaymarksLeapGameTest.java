package dev.veldar.test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

import com.mojang.authlib.GameProfile;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.serialization.Codec;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.TagParser;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.entity.FakePlayer;
import net.fabricmc.fabric.api.gametest.v1.GameTest;

import dev.veldar.artifact.ArtifactData;
import dev.veldar.artifact.Artifacts;
import dev.veldar.artifact.Grant;
import dev.veldar.cooldown.CooldownService;
import dev.veldar.data.MasterEntry;
import dev.veldar.mana.ManaService;
import dev.veldar.petrel.BeatenPath;
import dev.veldar.petrel.BeatenPathRules;
import dev.veldar.petrel.RouteData;
import dev.veldar.petrel.Waymarks;
import dev.veldar.power.DispatchReport;
import dev.veldar.power.KeyPressHandler;
import dev.veldar.power.PowerKey;
import dev.veldar.sign.SignService;
import dev.veldar.starfall.CatchFall;
import dev.veldar.trail.TrailMemory;

public class WaymarksLeapGameTest {
	private static final Identifier WAYMARKS = TestUtil.id("waymarks");
	private static final Identifier LEAP = TestUtil.id("leap");
	private static final Identifier WICKET = TestUtil.id("wicket");

	@GameTest
	public void onePressFiresBothPowers(GameTestHelper helper) {
		withWalker(helper, player -> {
			ManaService.set(player, 2400);
			DispatchReport report = KeyPressHandler.handle(player, PowerKey.Z);
			helper.assertValueEqual(report.fired(), List.of(WAYMARKS, LEAP), Component.literal("leggings then boots"));
			helper.assertValueEqual(ManaService.centi(player), 0, Component.literal("exactly 18 + 6 Ether was spent"));
			helper.assertValueEqual(CooldownService.remainingTicks(player, WAYMARKS), 3600, Component.literal("road cooldown"));
			helper.assertValueEqual(CooldownService.remainingTicks(player, LEAP), 120, Component.literal("leap lock"));
			helper.assertTrue(player.getDeltaMovement().y > 0, "Z launched the player");
			helper.assertTrue(Math.abs(player.getAttributeValue(Attributes.STEP_HEIGHT)
				- player.getAttributeBaseValue(Attributes.STEP_HEIGHT)) < 1E-7, "pending Leap suppresses the raised step");
			assertNoRecordedRoad(helper, player);
		});
	}

	@GameTest
	public void earlierThirdPowerLeavesLeapForNextPress(GameTestHelper helper) {
		withWalker(helper, player -> {
			player.setItemSlot(EquipmentSlot.HEAD, TestUtil.master(helper, "night_hag", player.nameAndId(), 2));
			ManaService.set(player, 3600);
			DispatchReport report = KeyPressHandler.handle(player, PowerKey.Z);
			helper.assertValueEqual(report.fired(), List.of(WICKET, WAYMARKS), Component.literal("helmet wins the first slot"));
			helper.assertTrue(report.outcome(LEAP).isEmpty(), "after two successes the dispatcher never visits the boots");
			helper.assertValueEqual(ManaService.centi(player), 600, Component.literal("only 12 + 18 Ether was spent"));
			helper.assertValueEqual(CooldownService.remainingTicks(player, WICKET), 2400, Component.literal("helmet cooldown"));
			helper.assertValueEqual(CooldownService.remainingTicks(player, WAYMARKS), 3600, Component.literal("road cooldown"));
			helper.assertTrue(CooldownService.ready(player, LEAP), "no lock for the unvisited boots");
			helper.assertValueEqual(player.getDeltaMovement(), Vec3.ZERO, Component.literal("no launch on the first press"));
			helper.assertValueEqual(KeyPressHandler.handle(player, PowerKey.Z).fired(), List.of(LEAP),
				Component.literal("the earlier cooldowns leave the remaining slot and Ether to the boots"));
			helper.assertValueEqual(ManaService.centi(player), 0, Component.literal("the boots paid their own price"));
			helper.assertValueEqual(CooldownService.remainingTicks(player, LEAP), 120, Component.literal("only now the lock starts"));
			assertNoRecordedRoad(helper, player);
		});
	}

	@GameTest
	public void onlyFirstPowerCanPay(GameTestHelper helper) {
		withWalker(helper, player -> {
			ManaService.set(player, 1800);
			DispatchReport report = KeyPressHandler.handle(player, PowerKey.Z);
			helper.assertValueEqual(report.fired(), List.of(WAYMARKS), Component.literal("the leggings spend the remaining Ether"));
			helper.assertTrue(report.outcome(LEAP).orElseThrow() == DispatchReport.Outcome.NO_MANA, "the boots see the new balance");
			helper.assertValueEqual(ManaService.centi(player), 0, Component.literal("only one debit"));
			helper.assertValueEqual(CooldownService.remainingTicks(player, WAYMARKS), 3600, Component.literal("road cooldown"));
			helper.assertTrue(CooldownService.ready(player, LEAP), "the refusal starts no lock");
			helper.assertValueEqual(player.getDeltaMovement(), Vec3.ZERO, Component.literal("no impulse was applied"));
			assertNoRecordedRoad(helper, player);
			helper.assertTrue(Math.abs(1.0 - player.getAttributeValue(Attributes.STEP_HEIGHT)) < 1E-7,
				"the separately paid run raises step height immediately");
		});
	}

	@GameTest
	public void saved0310EquipmentAndRoute(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			ItemStack leggings = read0310(helper, ItemStack.CODEC, "storm_petrel");
			ItemStack boots = read0310(helper, ItemStack.CODEC, "starfall");
			ArtifactData petrel = Artifacts.data(leggings);
			ArtifactData starfall = Artifacts.data(boots);
			Grant owner = petrel.owner().orElseThrow();
			helper.assertValueEqual(starfall.owner(), Optional.of(owner), Component.literal("saved owner of both items"));
			helper.assertValueEqual(petrel.stage(), 2, Component.literal("saved leggings stage"));
			helper.assertValueEqual(starfall.stage(), 2, Component.literal("saved boots stage"));

			RouteData saved = read0310(helper, RouteData.CODEC, "routes");
			RouteData.Route route = saved.find(petrel.instance());
			helper.assertTrue(route != null, "saved RouteData is keyed by the original leggings UUID");
			helper.assertValueEqual(route.owner(), Optional.of(owner.id()), Component.literal("saved RouteData owner"));
			helper.assertValueEqual(route.view().size(), 224, Component.literal("all saved cells"));
			RouteData.CellView cell = route.view().getFirst();
			helper.assertValueEqual(cell.level(), Level.OVERWORLD, Component.literal("saved dimension"));
			helper.assertValueEqual(route.count(cell.level(), cell.pos(), cell.last() + 1, BeatenPathRules.current().decayTicks()), 1,
				Component.literal("the old packed count and time can still be read"));

			restoreOwner(helper, petrel);
			restoreOwner(helper, starfall);
			ServerPlayer walker = FakePlayer.get(helper.getLevel(), new GameProfile(owner.id(), owner.name()));
			walker.setGameMode(GameType.SURVIVAL);
			Vec3 from = helper.absoluteVec(new Vec3(2.5, 1, 2.5));
			walker.snapTo(from.x, from.y, from.z);
			runWalker(helper, walker, leggings, boots, player -> {
				ManaService.set(player, 2400);
				helper.assertValueEqual(KeyPressHandler.handle(player, PowerKey.Z).fired(), List.of(WAYMARKS, LEAP),
					Component.literal("the decoded artifacts activate without reissue"));
				helper.assertTrue(player.getDeltaMovement().y > 0, "the old boots launch the player");
				assertNoRecordedRoad(helper, player);
			});
		}, "storm_petrel", "starfall");
		helper.succeed();
	}

	private static <T> T read0310(GameTestHelper helper, Codec<T> codec, String fixture) {
		String path = "/fixtures/0.3.10/" + fixture + ".snbt";
		try (var input = WaymarksLeapGameTest.class.getResourceAsStream(path)) {
			if (input == null) throw new IllegalStateException("Missing " + path);
			var tag = TagParser.parseCompoundFully(new String(input.readAllBytes(), StandardCharsets.UTF_8));
			return codec.parse(TestUtil.regs(helper).createSerializationContext(NbtOps.INSTANCE), tag).getOrThrow();
		} catch (IOException | CommandSyntaxException e) {
			throw new IllegalStateException(path, e);
		}
	}

	private static void restoreOwner(GameTestHelper helper, ArtifactData data) {
		TestUtil.registry(helper).restore(data.master().orElseThrow(), new MasterEntry(data.instance(), data.owner(),
			data.allowed(), data.stage(), data.accessRevision(), 0, Optional.empty()));
	}

	private static void withWalker(GameTestHelper helper, Consumer<ServerPlayer> test) {
		TestUtil.withMasters(helper, () -> {
			ServerPlayer walker = ManaTestUtil.survivor(helper);
			ItemStack leggings = TestUtil.master(helper, "storm_petrel", walker.nameAndId(), 2);
			ItemStack boots = TestUtil.master(helper, "starfall", walker.nameAndId(), 2);
			runWalker(helper, walker, leggings, boots, test);
		}, "storm_petrel", "starfall", "night_hag");
		helper.succeed();
	}

	private static void runWalker(GameTestHelper helper, ServerPlayer walker, ItemStack leggings, ItemStack boots,
			Consumer<ServerPlayer> test) {
		walker.setItemSlot(EquipmentSlot.LEGS, leggings);
		walker.setItemSlot(EquipmentSlot.FEET, boots);
		ChillTestUtil.credits(walker, 40);
		Vec3 from = walker.position();
		BlockPos floor = BlockPos.containing(from.x, from.y - 0.01, from.z);
		var level = walker.level();
		var old = level.getBlockState(floor);
		level.setBlockAndUpdate(floor, Blocks.STONE.defaultBlockState());
		walker.setOnGround(true);
		try {
			test.accept(walker);
		} finally {
			level.setBlockAndUpdate(floor, old);
			Waymarks.removeRoad(walker.getUUID());
			RouteData.get(helper.getLevel().getServer()).forget(Artifacts.data(leggings).instance());
			BeatenPath.forget(walker);
			CatchFall.forget(walker);
			SignService.clear(walker);
			ManaTestUtil.done(walker);
		}
	}

	private static void assertNoRecordedRoad(GameTestHelper helper, ServerPlayer walker) {
		helper.assertTrue(TrailMemory.marksOf(helper.getLevel().getServer(), walker.getUUID()).stream()
			.noneMatch(mark -> mark.power().equals(WAYMARKS)), "pressing Z from rest does not publish a shared road");
	}
}
