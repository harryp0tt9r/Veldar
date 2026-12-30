package dev.veldar.test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtOps;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RespawnAnchorBlock;
import net.minecraft.world.level.storage.SavedDataStorage;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.gametest.v1.GameTest;

import dev.veldar.artifact.Artifacts;
import dev.veldar.artifact.Grant;
import dev.veldar.channel.ChannelService;
import dev.veldar.channel.HearthPath;
import dev.veldar.channel.PersonalAnchor;
import dev.veldar.combat.CombatClock;
import dev.veldar.cooldown.CooldownService;
import dev.veldar.data.HearthData;
import dev.veldar.data.ManaGrowth;
import dev.veldar.data.VeldarAttachments;
import dev.veldar.item.VeldarBlocks;
import dev.veldar.item.VeldarItems;
import dev.veldar.hearth.HearthService;
import dev.veldar.item.VeldarComponents;
import dev.veldar.mana.ManaService;
import dev.veldar.master.MasterService;
import dev.veldar.net.LodestarTravelPayload;
import dev.veldar.net.HearthNamePayload;
import dev.veldar.hearth.HearthNames;
import dev.veldar.hearth.HearthRoutes;
import dev.veldar.net.LodestarRoutesPayload;
import dev.veldar.net.LodestarRoutesRequestPayload;
import dev.veldar.sign.SignService;
import dev.veldar.power.AbilityPreferencesService;
import dev.veldar.power.KeyPressHandler;
import dev.veldar.power.PowerKey;
import dev.veldar.power.PowerGrant;
import dev.veldar.power.PowerPreferences.Choice;

public final class GuideGameTest {
	@GameTest
	public void sneakTicksOutsideTheTravelRadiusDoNotCount(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (Travel scene = new Travel(helper)) {
				ServerPlayer guide = scene.guide;
				ServerPlayer guest = scene.a.player();
				guide.giveExperiencePoints(100);
				guest.snapTo(guide.getX() + 5, guide.getY(), guide.getZ());
				scene.press();
				guest.setShiftKeyDown(true);
				ticks(guide, 32);
				guest.snapTo(guide.getX() + 2, guide.getY(), guide.getZ());
				BlockPos waiting = guest.blockPosition();
				ticks(guide, 18);
				helper.assertValueEqual(guide.blockPosition(), scene.hearth.above(), Component.literal("only the guide travels at tick 50"));
				helper.assertValueEqual(guest.blockPosition(), waiting, Component.literal("the invitation radius cannot qualify a passenger"));
				helper.assertValueEqual(guide.totalExperience, 100, Component.literal("no passenger price"));
			}
		}, "lodestar");
		helper.succeed();
	}

	@GameTest
	public void volunteersRideAtOneSharedCostAndAnyoneElseStays(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (Travel scene = new Travel(helper)) {
				ServerPlayer guide = scene.guide;
				ServerPlayer volunteer = scene.a.player();
				ServerPlayer left = scene.b.player();
				ServerPlayer standing = scene.c.player();
				guide.giveExperiencePoints(50);
				int before = ManaService.centi(guide);
				scene.leader.sent();
				scene.a.sent();
				scene.press();
				helper.assertTrue(SignService.has(volunteer, TestUtil.id("hearth_invite")), "invitation icon");
				volunteer.setShiftKeyDown(true);
				left.setShiftKeyDown(true);

				ticks(guide, 30);
				helper.assertValueEqual(ChannelService.of(guide).duration(), 70, Component.literal("two volunteers each extend the same channel"));
				left.snapTo(guide.getX() + 10, guide.getY(), guide.getZ());
				ticks(guide, 30);
				helper.assertTrue(guide.blockPosition().equals(scene.hearth.above()), "guide lands over the Hearth");
				helper.assertTrue(volunteer.blockPosition().distSqr(scene.hearth) <= 16 && !volunteer.blockPosition().equals(guide.blockPosition()),
					"the volunteer lands in a separate safe space");
				helper.assertTrue(left.blockPosition().distSqr(scene.hearth) > 16 && standing.blockPosition().distSqr(scene.hearth) > 16,
					"the one who left and the one who did not crouch stay");
				helper.assertValueEqual(guide.totalExperience, 20, Component.literal("one 30 XP charge"));
				helper.assertValueEqual(ManaService.centi(guide), before - 1800, Component.literal("one base trip and one companion"));
				helper.assertTrue(CooldownService.ready(guide, HearthPath.POWER), "travel starts no recast timer");
				helper.assertTrue(CooldownService.ready(volunteer, HearthPath.POWER), "the passenger receives no cooldown");
				helper.assertTrue(SignService.has(guide, TestUtil.id("hearth_arrived"))
					&& SignService.has(volunteer, TestUtil.id("hearth_arrived")), "arrival icons");
				for (var client : List.of(scene.leader, scene.a)) {
					helper.assertTrue(TestUtil.Connected.only(client.sent(), ClientboundSystemChatPacket.class).isEmpty(),
						"no travel text in chat or above the hotbar");
				}
			}
		}, "lodestar");
		helper.succeed();
	}

	@GameTest
	public void hittingAnEnrolledCompanionCancelsAndRefundsTheGuide(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (Travel scene = new Travel(helper)) {
				ServerPlayer guide = scene.guide;
				ServerPlayer volunteer = scene.a.player();
				int before = ManaService.centi(guide);
				scene.press();
				volunteer.setShiftKeyDown(true);
				ticks(guide, 31);
				volunteer.damageCooldownTime = 0;
				volunteer.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
				helper.assertTrue(volunteer.hurtServer(volunteer.level(), volunteer.damageSources().generic(), 1), "damage lands");
				helper.assertFalse(ChannelService.running(guide), "the whole channel stops");
				helper.assertValueEqual(ManaService.centi(guide), before, Component.literal("amount refunded once"));
				helper.assertTrue(CooldownService.ready(guide, HearthPath.POWER), "no cooldown after harm to a companion");
				helper.assertTrue(scene.hearth.distSqr(guide.blockPosition()) > 1, "the guide has not moved");
			}
		}, "lodestar");
		helper.succeed();
	}

	@GameTest
	public void aSecondVolunteerStaysWhenTheGuideCanOnlyPayForOne(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (Travel scene = new Travel(helper)) {
				ServerPlayer guide = scene.guide;
				ServerPlayer first = scene.a.player();
				ServerPlayer second = scene.b.player();
				guide.giveExperiencePoints(100);
				ManaService.set(guide, 2100);
				int before = ManaService.centi(guide);
				scene.press();
				first.setShiftKeyDown(true);
				second.setShiftKeyDown(true);
				ticks(guide, 70);
				helper.assertTrue(guide.blockPosition().equals(scene.hearth.above()), "the base trip succeeds");
				helper.assertTrue(first.blockPosition().distSqr(scene.hearth) <= 16, "first volunteer is paid for");
				helper.assertTrue(second.blockPosition().distSqr(scene.hearth) > 16, "second volunteer stays");
				helper.assertValueEqual(guide.totalExperience, 70, Component.literal("no XP for the second volunteer"));
				helper.assertValueEqual(ManaService.centi(guide), before - 1800, Component.literal("no Ether for the second volunteer"));
			}
		}, "lodestar");
		helper.succeed();
	}

	@GameTest
	public void personalRouteRequiresExplicitChoiceAndCanRepeatImmediately(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (Travel scene = new Travel(helper)) {
				ServerPlayer guide = scene.guide;
				var level = guide.level();
				BlockPos anchor = scene.hearth.south(6);
				level.setBlockAndUpdate(anchor, Blocks.RESPAWN_ANCHOR.defaultBlockState().setValue(RespawnAnchorBlock.CHARGE, 1));
				guide.setShiftKeyDown(true);
				scene.press();
				helper.assertFalse(ChannelService.running(guide), "an old star has no personal target");
				helper.assertTrue(MasterService.promote(level.getServer(), PersonalAnchor.LODESTAR, PersonalAnchor.TUNING,
					MasterService.PromoteSource.ADMIN, false).changed(), "the stage-II tuning is available");

				var ignored = UseBlockCallback.EVENT.invoker().interact(guide, level, InteractionHand.MAIN_HAND,
					new BlockHitResult(Vec3.atCenterOf(anchor), Direction.UP, anchor, false));
				helper.assertTrue(ignored == InteractionResult.PASS && !guide.getMainHandItem().has(VeldarComponents.PERSONAL_ANCHOR),
					"a vanilla respawn anchor never binds a travel destination");
				helper.assertValueEqual(level.getBlockState(anchor).getValue(RespawnAnchorBlock.CHARGE), 1, Component.literal("charge intact"));
				level.setBlockAndUpdate(anchor, VeldarBlocks.LAST_HEARTH.defaultBlockState());
				scene.data.register(new PersonalAnchor.Binding(guide.getUUID(), GlobalPos.of(level.dimension(), anchor)));
				InteractionResult bound = UseBlockCallback.EVENT.invoker().interact(guide, level, InteractionHand.MAIN_HAND,
					new BlockHitResult(Vec3.atCenterOf(anchor), Direction.UP, anchor, false));
				helper.assertValueEqual(bound, InteractionResult.SUCCESS, Component.literal("sneak-use binds the second Hearth"));
				var dynamic = level.registryAccess().createSerializationContext(NbtOps.INSTANCE);
				ItemStack back = ItemStack.CODEC.parse(dynamic, ItemStack.CODEC.encodeStart(dynamic, guide.getMainHandItem()).getOrThrow()).getOrThrow();
				helper.assertValueEqual(back.get(VeldarComponents.PERSONAL_ANCHOR).point(), GlobalPos.of(level.dimension(), anchor),
					Component.literal("the anchor is saved on the artifact"));
				guide.setItemSlot(EquipmentSlot.MAINHAND, back);
				ItemStack helmet = TestUtil.master(helper, "night_hag", guide.nameAndId(), 1);
				guide.setItemSlot(EquipmentSlot.HEAD, helmet);
				var patrol = new Choice(Artifacts.data(helmet).instance(), TestUtil.id("patrol"));
				helper.assertFalse(AbilityPreferencesService.request(guide, PowerKey.X, Optional.of(patrol)).rejected(), "ordinary X can prefer the worn power");
				ManaService.fill(guide);
				// With Patrol's empty-hand condition lifted, the menu must still target the main-hand Lodestar.
				TestUtil.withTable(table -> TestUtil.withMasterGrants(table, "night_hag", grants -> grants.stream().map(grant ->
					grant.power().equals(patrol.power()) ? new PowerGrant(grant.power(), grant.source(), grant.key(), grant.priority(),
						List.of(), grant.minStage(), grant.cooldownTicks(), grant.params(), grant.mana(), grant.manaClass(), grant.requiresTuning())
						: grant).toList()), () -> {
							scene.press();
							helper.assertFalse(ChannelService.running(guide), "crouch-X cannot start travel from the saved item binding");
							KeyPressHandler.travel(guide, Artifacts.data(back).instance(), GlobalPos.of(level.dimension(), anchor));
						});
				scene.a.player().setShiftKeyDown(true);
				ticks(guide, 50);
				helper.assertTrue(guide.blockPosition().equals(anchor.above()), "personal arrival above the anchor");
				helper.assertTrue(scene.a.player().distanceToSqr(guide) > 16, "personal travel is solo");
				helper.assertValueEqual(VeldarAttachments.preferences(guide).choices().get(PowerKey.X), patrol,
					Component.literal("the modifier leaves the ordinary preference intact"));
				AbilityPreferencesService.request(guide, PowerKey.X, Optional.empty());

				guide.setShiftKeyDown(false);
				scene.press();
				helper.assertTrue(ChannelService.running(guide), "the ordinary route starts immediately after personal travel");
				ticks(guide, 50);
				helper.assertTrue(guide.blockPosition().equals(scene.hearth.above()), "ordinary X still reaches the Hearth");
			}
		}, "lodestar", "night_hag");
		helper.succeed();
	}

	@GameTest
	public void lostUnsafeAndForeignDimensionAnchorsCannotChargeTheChannel(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (Travel scene = new Travel(helper)) {
				ServerPlayer guide = scene.guide;
				var level = guide.level();
				BlockPos anchor = scene.hearth.south(6);
				helper.assertTrue(MasterService.promote(level.getServer(), PersonalAnchor.LODESTAR, PersonalAnchor.TUNING,
					MasterService.PromoteSource.ADMIN, false).changed(), "tuning");
				guide.setShiftKeyDown(true);
				var stack = guide.getMainHandItem();
				var id = Artifacts.data(stack).instance();
				scene.data.register(new PersonalAnchor.Binding(guide.getUUID(), GlobalPos.of(Level.NETHER, anchor)));
				stack.set(VeldarComponents.PERSONAL_ANCHOR,
					new PersonalAnchor.Binding(guide.getUUID(), GlobalPos.of(Level.NETHER, anchor)));
				int before = ManaService.centi(guide);
				KeyPressHandler.travel(guide, id, GlobalPos.of(Level.NETHER, anchor));
				helper.assertFalse(ChannelService.running(guide), "a foreign world never starts the channel");

				level.setBlockAndUpdate(anchor, VeldarBlocks.LAST_HEARTH.defaultBlockState());
				scene.data.register(new PersonalAnchor.Binding(guide.getUUID(), GlobalPos.of(level.dimension(), anchor)));
				UseBlockCallback.EVENT.invoker().interact(guide, level, InteractionHand.MAIN_HAND,
					new BlockHitResult(Vec3.atCenterOf(anchor), Direction.UP, anchor, false));
				level.setBlockAndUpdate(anchor.above(), Blocks.LAVA.defaultBlockState());
				KeyPressHandler.travel(guide, id, GlobalPos.of(level.dimension(), anchor));
				helper.assertFalse(ChannelService.running(guide), "lava prevents unsafe arrival");
				level.setBlockAndUpdate(anchor.above(), Blocks.AIR.defaultBlockState());
				KeyPressHandler.travel(guide, id, GlobalPos.of(level.dimension(), anchor));
				helper.assertTrue(ChannelService.running(guide), "safe anchors can start");
				level.setBlockAndUpdate(anchor, Blocks.AIR.defaultBlockState());
				ticks(guide, 50);
				helper.assertFalse(ChannelService.running(guide), "removing the anchor interrupts arrival");
				helper.assertTrue(CooldownService.ready(guide, HearthPath.POWER), "unavailable arrivals have no cooldown");
				helper.assertValueEqual(ManaService.centi(guide), before, Component.literal("attempts leave the current Ether intact"));
			}
		}, "lodestar");
		helper.succeed();
	}

	@GameTest
	public void travelMenuVerifiesTheStarAndKeepsTheHearthAsDefault(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (Travel scene = new Travel(helper)) {
				ServerPlayer guide = scene.guide;
				var id = Artifacts.data(guide.getMainHandItem()).instance();
				var request = new LodestarTravelPayload(id, Optional.of(GlobalPos.of(guide.level().dimension(), scene.hearth.south(3))));
				helper.assertValueEqual(TestUtil.streamRoundTrip(LodestarTravelPayload.STREAM_CODEC, request), request,
					Component.literal("menu route survives the wire"));
				int before = ManaService.centi(guide);
				helper.assertTrue(KeyPressHandler.travel(guide, java.util.UUID.randomUUID(), null) == null, "stale menu");
				KeyPressHandler.travel(guide, id, request.personal().orElseThrow());
				helper.assertFalse(ChannelService.running(guide), "no personal route without a binding");
				helper.assertValueEqual(ManaService.centi(guide), before, Component.literal("refusals spend nothing"));
				guide.setShiftKeyDown(true);
				KeyPressHandler.travel(guide, id, null);
				helper.assertTrue(ChannelService.running(guide), "explicit Hearth selection ignores crouching");
				ticks(guide, 50);
				helper.assertTrue(guide.blockPosition().equals(scene.hearth.above()), "arrived over the lit Hearth");
				helper.assertValueEqual(ManaService.centi(guide), before - 1400, Component.literal("normal price"));
				guide.setShiftKeyDown(false);
				ManaService.fill(guide);
				scene.press();
				helper.assertTrue(ChannelService.running(guide), "X can repeat the menu trip immediately");
			}
		}, "lodestar");
		helper.succeed();
	}

	@GameTest
	public void personalHearthsCanBePlacedNamedAndRemovedIndependently(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (Travel scene = new Travel(helper)) {
				var player = scene.guide;
				var level = player.level();
				var star = player.getMainHandItem();
				var id = Artifacts.data(star).instance();
				helper.assertTrue(MasterService.promote(level.getServer(), PersonalAnchor.LODESTAR, PersonalAnchor.TUNING,
					MasterService.PromoteSource.ADMIN, false).changed(), "second Hearth tuning");
				var pos = scene.hearth.east(3).above();
				var second = GlobalPos.of(level.dimension(), pos);
				var main = GlobalPos.of(level.dimension(), scene.hearth);
				player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(VeldarItems.LAST_HEARTH));
				player.setItemInHand(InteractionHand.OFF_HAND, ItemStack.EMPTY);
				var hit = new BlockHitResult(Vec3.atBottomCenterOf(pos), Direction.UP, pos.below(), false);
				var result = player.gameMode.useItemOn(player, level, player.getMainHandItem(), InteractionHand.MAIN_HAND, hit);
				helper.assertTrue(result.consumesAction() && player.getMainHandItem().isEmpty()
					&& level.getBlockState(pos).is(VeldarBlocks.LAST_HEARTH), "second Hearth placed with the same item");
				BlockPos another = pos.west();
				GlobalPos third = GlobalPos.of(level.dimension(), another);
				player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(VeldarItems.LAST_HEARTH));
				var again = new BlockHitResult(Vec3.atBottomCenterOf(another), Direction.UP, another.below(), false);
				result = player.gameMode.useItemOn(player, level, player.getMainHandItem(), InteractionHand.MAIN_HAND, again);
				helper.assertTrue(result.consumesAction() && player.getMainHandItem().isEmpty(), "same player places a third Hearth without a Star");
				helper.assertTrue(HearthService.point(level.getServer()).orElseThrow().equals(main), "home stays put");
				helper.assertFalse(HearthService.mayBreak(level, pos, scene.a.player()), "another player cannot break it");
				player.setItemInHand(InteractionHand.OFF_HAND, ItemStack.EMPTY);
				player.setItemInHand(InteractionHand.MAIN_HAND, star);
				var request = new HearthNamePayload(id, true, second, "Застава");
				HearthNames.rename(player, TestUtil.streamRoundTrip(HearthNamePayload.STREAM_CODEC, request));
				HearthNames.rename(player, new HearthNamePayload(id, true, main, "Подмена"));
				HearthNames.rename(player, new HearthNamePayload(id, true, second, "§cИмя"));
				helper.assertTrue(player.getAttachedOrElse(VeldarAttachments.HEARTH_NAMES, HearthNames.EMPTY)
					.name(true, second).equals("Застава"), "only a valid name for this point was accepted");
				helper.assertTrue(scene.a.player().getAttachedOrElse(VeldarAttachments.HEARTH_NAMES, HearthNames.EMPTY)
					.name(true, second).isEmpty(), "names are private");
				HearthNames.rename(player, new HearthNamePayload(id, true, third, "Перевал"));
				helper.assertTrue(player.gameMode.destroyBlock(pos), "owner can take back the second Hearth");
				helper.assertTrue(scene.data.at(second).isEmpty() && scene.data.at(third).isPresent()
					&& scene.data.point().orElseThrow().equals(main), "only the broken destination is removed");
				var names = player.getAttachedOrElse(VeldarAttachments.HEARTH_NAMES, HearthNames.EMPTY);
				helper.assertTrue(names.name(true, second).isEmpty() && names.name(true, third).equals("Перевал"), "only the removed label is forgotten");
			}
		}, "lodestar");
		helper.succeed();
	}

	@GameTest
	public void listsPagesAndValidatesEachSelectionForItsOwner(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (Travel scene = new Travel(helper)) {
				ServerPlayer guide = scene.guide;
				var level = guide.level();
				var star = guide.getMainHandItem();
				var id = Artifacts.data(star).instance();
				var points = java.util.stream.IntStream.rangeClosed(1, 4)
					.mapToObj(i -> GlobalPos.of(level.dimension(), scene.hearth.south(i)))
					.toList();
				for (var point : points) {
					level.setBlockAndUpdate(point.pos(), VeldarBlocks.LAST_HEARTH.defaultBlockState());
					scene.data.register(new PersonalAnchor.Binding(guide.getUUID(), point));
				}
				var foreign = GlobalPos.of(level.dimension(), scene.hearth.north());
				level.setBlockAndUpdate(foreign.pos(), VeldarBlocks.LAST_HEARTH.defaultBlockState());
				scene.data.register(new PersonalAnchor.Binding(scene.a.player().getUUID(), foreign));

				var request = new LodestarRoutesRequestPayload(id, 1);
				var first = HearthRoutes.view(guide, new LodestarRoutesRequestPayload(id, 0));
				helper.assertValueEqual(first.personal().size(), 3, Component.literal("several points per page"));
				helper.assertFalse(first.personalTravel(), "the stage-II refinement still gates travel");
				int before = ManaService.centi(guide);
				KeyPressHandler.travel(guide, id, points.getFirst());
				helper.assertFalse(ChannelService.running(guide), "an unrefined Lodestar cannot take a personal route");
				helper.assertTrue(MasterService.promote(level.getServer(), PersonalAnchor.LODESTAR, PersonalAnchor.TUNING,
					MasterService.PromoteSource.ADMIN, false).changed(), "refine travel");
				var last = HearthRoutes.view(guide, TestUtil.streamRoundTrip(LodestarRoutesRequestPayload.STREAM_CODEC, request));
				helper.assertValueEqual(last, TestUtil.streamRoundTrip(LodestarRoutesPayload.STREAM_CODEC, last), Component.literal("view wire format"));
				helper.assertValueEqual(last.personal().getFirst().point(), points.getLast(), Component.literal("only the owner's fourth point is on page two"));

				KeyPressHandler.travel(guide, id, foreign);
				helper.assertFalse(ChannelService.running(guide), "a forged target belonging to another player cannot start");
				helper.assertValueEqual(ManaService.centi(guide), before, Component.literal("no charge at refusal"));
				CombatClock.start(guide);
				KeyPressHandler.travel(guide, id, points.getFirst());
				helper.assertFalse(ChannelService.running(guide), "the menu cannot bypass combat silence");
				helper.assertValueEqual(ManaService.centi(guide), before, Component.literal("combat refusal costs nothing"));
				CombatClock.clear(guide);
				for (GlobalPos point : List.of(points.getLast(), points.getFirst())) {
					ManaService.fill(guide);
					KeyPressHandler.travel(guide, id, point);
					helper.assertTrue(ChannelService.running(guide), "the chosen target starts a trip");
					ticks(guide, 50);
					helper.assertValueEqual(guide.blockPosition(), point.pos().above(), Component.literal("arrive at the chosen point"));
				}

				guide.giveExperiencePoints(50);
				ManaService.fill(guide);
				KeyPressHandler.travel(guide, id, points.get(1));
				helper.assertTrue(ChannelService.running(guide), "a valid target starts before the held Star changes");
				guide.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
				ticks(guide, 1);
				helper.assertFalse(ChannelService.running(guide), "the trip ends after replacing the Star");
				helper.assertValueEqual(ManaService.centi(guide), before, Component.literal("replacing the Star refunds the trip"));
				guide.setItemInHand(InteractionHand.MAIN_HAND, star);
				helper.assertTrue(guide.gameMode.destroyBlock(points.getLast().pos()), "owner can break the fourth Hearth");
				var updated = HearthRoutes.view(guide, request);
				helper.assertValueEqual(updated.page(), 0, Component.literal("the stale page is clamped after deletion"));
				helper.assertValueEqual(updated.personal().size(), 3, Component.literal("all other points remain"));
				KeyPressHandler.travel(guide, id, points.getLast());
				helper.assertFalse(ChannelService.running(guide), "a stale selection cannot start");
			}
		}, "lodestar");
		helper.succeed();
	}

	@GameTest
	public void reloadPreservesLegacyNamedAnchorAndAdditionalBindings(GameTestHelper helper) throws java.io.IOException {
		var owner = java.util.UUID.randomUUID();
		var original = GlobalPos.of(Level.OVERWORLD, helper.absolutePos(BlockPos.ZERO));
		var additional = GlobalPos.of(Level.NETHER, original.pos());
		var hearth = new PersonalAnchor.Binding(owner, original);
		CompoundTag oldWorld = new CompoundTag();
		ListTag oldList = new ListTag();
		oldList.add(PersonalAnchor.Binding.CODEC.encodeStart(NbtOps.INSTANCE, hearth).getOrThrow());
		oldWorld.put("personal_hearths", oldList);

		CompoundTag oldPlayer = new CompoundTag();
		CompoundTag legacyName = new CompoundTag();
		legacyName.put("point", GlobalPos.CODEC.encodeStart(NbtOps.INSTANCE, original).getOrThrow());
		legacyName.putString("name", "Старая застава");
		oldPlayer.put("second", legacyName);
		var names = HearthNames.CODEC.parse(NbtOps.INSTANCE, oldPlayer).getOrThrow();
		var encodedNames = HearthNames.CODEC.encodeStart(NbtOps.INSTANCE, names).getOrThrow();
		helper.assertValueEqual(HearthNames.CODEC.parse(NbtOps.INSTANCE, encodedNames).getOrThrow()
			.name(true, original), "Старая застава", Component.literal("legacy nickname survives migration"));
		var server = helper.getLevel().getServer();
		Path directory = Files.createTempDirectory("veldar-hearth-migration-");
		Path file = directory.resolve("veldar/hearth.dat");
		try {
			try (var storage = new SavedDataStorage(directory, server.getFixerUpper(), server.registryAccess())) {
				storage.computeIfAbsent(HearthData.TYPE).register(hearth);
				storage.saveAndJoin();
			}
			var envelope = NbtIo.readCompressed(file, NbtAccounter.unlimitedHeap());
			envelope.put("data", oldWorld);
			NbtIo.writeCompressed(envelope, file);
			try (var storage = new SavedDataStorage(directory, server.getFixerUpper(), server.registryAccess())) {
				var loaded = storage.computeIfAbsent(HearthData.TYPE);
				helper.assertValueEqual(loaded.personal(owner), List.of(hearth), Component.literal("legacy personal destination is loaded"));
				loaded.register(new PersonalAnchor.Binding(owner, additional));
				storage.saveAndJoin();
			}
			try (var storage = new SavedDataStorage(directory, server.getFixerUpper(), server.registryAccess())) {
				var restored = storage.computeIfAbsent(HearthData.TYPE);
				helper.assertValueEqual(restored.personal(owner), List.of(hearth, new PersonalAnchor.Binding(owner, additional)),
					Component.literal("both destinations survive saved data reload"));
				restored.forget(additional);
				storage.saveAndJoin();
			}
			try (var storage = new SavedDataStorage(directory, server.getFixerUpper(), server.registryAccess())) {
				helper.assertValueEqual(storage.computeIfAbsent(HearthData.TYPE).personal(owner), List.of(hearth),
					Component.literal("only the removed destination disappears after reopening"));
			}
		} finally {
			Files.deleteIfExists(file);
			Files.deleteIfExists(file.getParent());
			Files.deleteIfExists(directory);
		}
		helper.succeed();
	}

	private static void ticks(ServerPlayer player, int count) {
		for (int tick = 0; tick < count; tick++) ChannelService.tick(player);
	}

	private static final class Travel implements AutoCloseable {
		final TestUtil.Connected leader;
		final TestUtil.Connected a;
		final TestUtil.Connected b;
		final TestUtil.Connected c;
		final ServerPlayer guide;
		final BlockPos hearth;
		final HearthData data;
		final java.util.Optional<GlobalPos> oldPoint;
		final java.util.Optional<Grant> oldKeeper;

		Travel(GameTestHelper helper) {
			var level = helper.getLevel();
			leader = TestUtil.connect(helper);
			guide = leader.player();
			a = TestUtil.connect(helper);
			b = TestUtil.connect(helper);
			c = TestUtil.connect(helper);
			hearth = helper.absolutePos(new BlockPos(12, 4, 12));
			data = HearthData.get(level.getServer());
			oldPoint = data.point();
			oldKeeper = data.keeper();
			for (int x = -4; x <= 4; x++) {
				for (int z = -4; z <= 4; z++) level.setBlockAndUpdate(hearth.offset(x, 0, z), Blocks.STONE.defaultBlockState());
			}
			level.setBlockAndUpdate(hearth, VeldarBlocks.LAST_HEARTH.defaultBlockState());
			data.set(GlobalPos.of(level.dimension(), hearth), Grant.of(guide));
			guide.setGameMode(GameType.SURVIVAL);
			guide.setItemSlot(EquipmentSlot.MAINHAND, TestUtil.master(helper, "lodestar", guide.nameAndId(), 2));
			guide.setAttached(VeldarAttachments.MANA_GROWTH, new ManaGrowth(true, true, true, true));
			ManaService.fill(guide);
			for (var guest : java.util.List.of(a, b, c)) guest.player().setGameMode(GameType.SURVIVAL);
			a.player().snapTo(guide.getX() + 1, guide.getY(), guide.getZ());
			b.player().snapTo(guide.getX() + 2, guide.getY(), guide.getZ());
			c.player().snapTo(guide.getX() + 3, guide.getY(), guide.getZ());
		}

		void press() {
			KeyPressHandler.handle(guide, PowerKey.X);
		}

		@Override
		public void close() {
			ChannelService.end(guide, ChannelService.Reason.CANCEL, false);
			data.personal(guide.getUUID()).forEach(binding -> data.forget(binding.point()));
			data.personal(a.player().getUUID()).forEach(binding -> data.forget(binding.point()));
			data.restore(oldPoint, oldKeeper);
			a.leave();
			b.leave();
			c.leave();
			leader.leave();
		}
	}
}
