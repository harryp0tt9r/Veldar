package dev.veldar.test;

import java.nio.file.Files;
import java.util.UUID;
import java.util.stream.StreamSupport;

import com.mojang.blaze3d.platform.InputConstants;

import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.DeathScreen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;
import net.minecraft.network.chat.Component;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.minecraft.network.protocol.game.ServerboundPlayerInputPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.client.gametest.v1.world.TestWorldSave;

import dev.veldar.Veldar;
import dev.veldar.artifact.Artifacts;
import dev.veldar.artifact.Grant;
import dev.veldar.channel.ChannelService;
import dev.veldar.client.ClientSigns;
import dev.veldar.client.LodestarScreen;
import dev.veldar.client.SignRow;
import dev.veldar.client.VeldarKeys;
import dev.veldar.cooldown.CooldownService;
import dev.veldar.data.HearthData;
import dev.veldar.hearth.HearthService;
import dev.veldar.data.VeldarAttachments;
import dev.veldar.data.ManaGrowth;
import dev.veldar.item.VeldarBlocks;
import dev.veldar.item.VeldarComponents;
import dev.veldar.item.VeldarItems;
import dev.veldar.mana.ManaService;
import dev.veldar.mana.reserve.ReserveSources;
import dev.veldar.master.MasterService;
import dev.veldar.master.Masters;
import eu.pb4.graves.GravesApi;
import eu.pb4.graves.grave.Grave;
import eu.pb4.graves.grave.GraveState;
import eu.pb4.graves.registry.GraveAppearance;
import eu.pb4.graves.registry.GraveBlock;
import eu.pb4.graves.registry.GraveBlockEntity;
import eu.pb4.graves.registry.GravesRegistry;

/** Player inputs and world rendering for «Обелиск и возвращение». */
@SuppressWarnings("UnstableApiUsage")
public final class ObeliskReturnClientGameTest implements FabricClientGameTest {
	@Override
	public void runTest(ClientGameTestContext context) {
		TestWorldSave save;
		BlockPos centre;
		BlockPos darkened;
		GraveAppearance savedAppearance;
		try (TestSingleplayerContext world = context.worldBuilder().create()) {
			world.getConnection().waitForChunksRender();
			centre = prepareMeadow(world);
			recallFromObelisk(context, world, centre);
			savedAppearance = context.computeOnClient(mc -> mc.level.getBlockState(centre).getValue(GraveBlock.APPEARANCE));
			save = world.getWorldSave();
		}
		try (TestSingleplayerContext world = save.open()) {
			world.getConnection().waitForChunksRender();
			context.waitFor(mc -> bothHalvesHaveAppearance(mc.level, centre, savedAppearance), 100);
			world.getServer().runOnServer(server -> {
				ServerPlayer player = world.getConnection().getServerPlayer();
				check(graveOf(player).getAppearance() == savedAppearance, "the server record preserves the previously rendered silhouette");
				check(player.getInventory().getItem(4).is(VeldarItems.EARTH_RUMBLE),
					"the recalled item survived relogging");
			});
			darkened = watchBlackening(context, world, centre);
		}
		BlockPos departure = centre.east(15).north(6);
		BlockPos hearth = departure.south(14);
		BlockPos anchor = departure.east(14).north(3);
		try (TestSingleplayerContext world = save.open()) {
			world.getConnection().waitForChunksRender();
			context.waitFor(mc -> mc.level.getBlockState(darkened).is(VeldarBlocks.BLACKENED_EARTH), 80);
			plantCleansingFlower(context, world, centre, darkened);
			bindLodestar(context, world, hearth, anchor);
		}
		try (TestSingleplayerContext world = save.open()) {
			world.getConnection().waitForChunksRender();
			returnWithLodestar(context, world, departure, hearth, anchor);
		}
	}

	private static BlockPos prepareMeadow(TestSingleplayerContext world) {
		return world.getServer().computeOnServer(server -> {
			ServerPlayer player = world.getConnection().getServerPlayer();
			BlockPos centre = player.blockPosition().above(22);
			for (BlockPos floor : BlockPos.betweenClosed(centre.offset(-15, -1, -13), centre.offset(34, -1, 21))) {
				player.level().setBlockAndUpdate(floor, Blocks.GRASS_BLOCK.defaultBlockState());
			}
			server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "time set 6000");
			server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "weather clear");
			player.setGameMode(GameType.SURVIVAL);
			ReserveSources.awardAnchor(player);
			placePlayer(player, centre);
			return centre;
		});
	}

	private static UUID dieWithShovel(ClientGameTestContext context, TestSingleplayerContext world, BlockPos lower) {
		UUID instance = world.getServer().computeOnServer(server -> {
			ServerPlayer player = world.getConnection().getServerPlayer();
			var master = MasterService.reissue(server, Masters.byId(Veldar.id("earth_rumble")).orElseThrow(), player.nameAndId(), 2);
			master.stack().setDamageValue(37);
			player.setItemInHand(InteractionHand.MAIN_HAND, master.stack());
			// The obelisk stays for the flower scenario once the shovel has left it.
			player.getInventory().setItem(12, new ItemStack(Items.APPLE));
			return master.entry().instance();
		});
		context.waitFor(mc -> mc.player.onGround() && mc.player.blockPosition().equals(lower)
			&& mc.player.getMainHandItem().is(VeldarItems.EARTH_RUMBLE), 100);
		world.getServer().runOnServer(server -> ObeliskTestUtil.die(world.getConnection().getServerPlayer()));
		context.waitFor(mc -> mc.gui.screen() instanceof DeathScreen, 60);
		context.runOnClient(mc -> mc.player.respawn());
		context.waitFor(mc -> mc.gui.screen() == null && mc.player.isAlive(), 100);
		BlockPos view = lower.south(3);
		world.getServer().runOnServer(server -> {
			ServerPlayer player = world.getConnection().getServerPlayer();
			placePlayer(player, view);
			player.setAttached(VeldarAttachments.MANA_GROWTH, new ManaGrowth(true, false, false, false));
			ManaService.fill(player);
			check(graveOf(player).getLocation().blockPos().equals(lower), "the death placed the obelisk in the meadow");
		});
		world.getConnection().waitForChunksRender();
		context.getInput().pressKey(options -> options.keyHotbarSlots[4]);
		context.waitFor(mc -> mc.player.blockPosition().equals(view) && mc.player.getInventory().getSelectedSlot() == 4
			&& mc.player.getMainHandItem().isEmpty() && mc.level.getBlockState(lower).is(GravesRegistry.GRAVE_BLOCK), 80);
		var appearance = world.getServer().computeOnServer(server -> graveOf(world.getConnection().getServerPlayer()).getAppearance());
		check(GraveAppearance.VOID_FORMS.contains(appearance), "an ordinary death chooses a Void appearance");
		check(context.computeOnClient(mc -> bothHalvesHaveAppearance(mc.level, lower, appearance)),
			"both client-model halves match the server record");
		return instance;
	}

	private static void recallFromObelisk(ClientGameTestContext context, TestSingleplayerContext world, BlockPos lower) {
		UUID instance = dieWithShovel(context, world, lower);
		clearScreenMessages(context);
		var column = new AABB(0, 0, 0, 1, 2, 1).move(lower);
		for (var aim : java.util.List.of(lower, lower.above())) {
			context.getInput().lookAt(aim);
			context.waitFor(mc -> {
				var outline = mc.gameRenderer.gameRenderState().levelRenderState.blockOutlineRenderState;
				return mc.hitResult instanceof BlockHitResult hit && hit.getBlockPos().equals(aim)
					&& outline != null && outline.pos().equals(aim)
					&& outline.shape().bounds().move(aim).equals(column);
			}, 40);
			shot(context, aim.equals(lower) ? "obelisk_hitbox_lower" : "obelisk_hitbox_upper");
		}
		world.getServer().runOnServer(server -> ManaService.fill(world.getConnection().getServerPlayer()));
		context.getInput().pressKey(InputConstants.KEY_V);
		context.waitFor(mc -> mc.player.getMainHandItem().is(VeldarItems.EARTH_RUMBLE), 80);
		context.waitFor(mc -> ClientSigns.get().stream().anyMatch(entry -> entry.sign().id().equals(Veldar.id("recall_success"))
			&& SignRow.spriteOf(entry.sign()).equals(Veldar.id("sign/bindweed_arrived"))), 20);
		context.waitTicks(3);
		shot(context, "stage7_recall_from_obelisk");
		world.getServer().runOnServer(server -> {
			ServerPlayer player = world.getConnection().getServerPlayer();
			ItemStack returned = player.getMainHandItem();
			var data = Artifacts.data(returned);
			check(data != null && instance.equals(data.instance()) && returned.getDamageValue() == 37,
				"V returned the damaged shovel with its original instance");
			Grave grave = graveOf(player);
			check(grave.stackCount() == 1 && ObeliskTestUtil.counts(grave).containsKey(Items.APPLE), "only the apple stayed in the obelisk");
		});
	}

	private static BlockPos watchBlackening(ClientGameTestContext context, TestSingleplayerContext world, BlockPos lower) {
		Iterable<BlockPos> soil = BlockPos.betweenClosed(lower.offset(-2, -1, -2), lower.offset(2, -1, 2));
		world.getServer().runOnServer(server -> {
			// Advance just the world's clock. Its regular block tick still roots and spreads from the death obelisk.
			server.getWorldData().overworldData().setGameTime(server.overworld().getGameTime() + 36_001);
		});
		context.waitFor(mc -> StreamSupport.stream(soil.spliterator(), false)
			.anyMatch(pos -> mc.level.getBlockState(pos).is(VeldarBlocks.BLACKENED_EARTH)), 475);
		BlockPos darkened = context.computeOnClient(mc -> StreamSupport.stream(soil.spliterator(), false)
			.filter(pos -> mc.level.getBlockState(pos).is(VeldarBlocks.BLACKENED_EARTH)).findFirst().orElseThrow().immutable());
		viewCorruption(context, world, lower, darkened);
		clearScreenMessages(context);
		shot(context, "stage7_blackened_earth");
		silhouetteFitsBelowCeiling(context, world, lower);
		return darkened;
	}

	private static void silhouetteFitsBelowCeiling(ClientGameTestContext context, TestSingleplayerContext world, BlockPos lower) {
		BlockPos ceiling = lower.above(2);
		context.waitFor(mc -> mc.level.getBlockEntity(lower) instanceof GraveBlockEntity grave
			&& grave.getGraveState() == GraveState.ROOTED, 80);
		world.getServer().runOnServer(server -> {
			ServerPlayer player = world.getConnection().getServerPlayer();
			Vec3 view = Vec3.atBottomCenterOf(lower).add(1.6, 0, 2.95);
			player.teleportTo(view.x, view.y, view.z);
			player.lookAt(EntityAnchorArgument.Anchor.EYES, Vec3.atBottomCenterOf(lower).add(0, 1.18, 0));
		});
		context.waitTicks(6);
		var appearance = context.computeOnClient(mc -> mc.level.getBlockState(lower).getValue(GraveBlock.APPEARANCE));
		check(context.computeOnClient(mc -> bothHalvesHaveAppearance(mc.level, lower, appearance)),
			"rooting the grave preserves the same appearance in both cells");
		context.getInput().pressKey(InputConstants.KEY_F1);
		try {
			shot(context, "obelisk_040_rooted_open_air");
			world.getServer().runOnServer(server -> {
				for (BlockPos block : BlockPos.betweenClosed(ceiling.offset(-1, 0, -1), ceiling.offset(1, 0, 1))) {
					server.overworld().setBlockAndUpdate(block, Blocks.DEEPSLATE_TILES.defaultBlockState());
				}
			});
			context.waitFor(mc -> mc.level.getBlockState(ceiling).is(Blocks.DEEPSLATE_TILES), 60);
			world.getConnection().waitForChunksRender();
			check(context.computeOnClient(mc -> bothHalvesHaveAppearance(mc.level, lower, appearance)),
				"the fixed-height shape stays the same under a low ceiling");
			context.waitTicks(8);
			shot(context, "obelisk_040_recessed_crown");
			world.getServer().runOnServer(server -> {
				for (BlockPos block : BlockPos.betweenClosed(ceiling.offset(-1, 0, -1), ceiling.offset(1, 0, 1))) {
					server.overworld().setBlockAndUpdate(block, Blocks.AIR.defaultBlockState());
				}
			});
		} finally {
			context.getInput().pressKey(InputConstants.KEY_F1);
		}
		context.waitFor(mc -> mc.level.getBlockState(ceiling).isAir(), 60);
		check(context.computeOnClient(mc -> bothHalvesHaveAppearance(mc.level, lower, appearance)),
			"removing the ceiling keeps the same shape");
	}

	private static boolean bothHalvesHaveAppearance(net.minecraft.world.level.BlockGetter level, BlockPos lower, GraveAppearance appearance) {
		for (BlockPos pos : java.util.List.of(lower, lower.above())) {
			var state = level.getBlockState(pos);
			if (!state.is(GravesRegistry.GRAVE_BLOCK) || state.getValue(GraveBlock.APPEARANCE) != appearance) return false;
		}
		return true;
	}

	private static void plantCleansingFlower(ClientGameTestContext context, TestSingleplayerContext world, BlockPos lower, BlockPos darkened) {
		BlockPos view = viewCorruption(context, world, lower, darkened);
		BlockPos planting = lower.offset(Integer.signum(view.getX() - lower.getX()), 0, Integer.signum(view.getZ() - lower.getZ()));
		world.getServer().runOnServer(server -> world.getConnection().getServerPlayer().getInventory()
			.setItem(4, new ItemStack(VeldarItems.CLEANSING_FLOWER)));
		context.getInput().pressKey(options -> options.keyHotbarSlots[4]);
		context.runOnClient(mc -> mc.player.lookAt(EntityAnchorArgument.Anchor.EYES, Vec3.atBottomCenterOf(planting).subtract(0, 0.02, 0)));
		context.waitFor(mc -> mc.player.getMainHandItem().is(VeldarItems.CLEANSING_FLOWER)
			&& mc.hitResult instanceof BlockHitResult hit && hit.getBlockPos().equals(planting.below()) && hit.getDirection() == Direction.UP, 60);
		context.getInput().pressKey(options -> options.keyUse);
		context.waitFor(mc -> mc.level.getBlockState(planting).is(VeldarBlocks.CLEANSING_FLOWER), 60);
		context.waitFor(mc -> mc.level.getBlockState(darkened).is(Blocks.GRASS_BLOCK), 260);
		context.getInput().lookAt(lower);
		world.getConnection().waitForChunksRender();
		context.waitTicks(4);
		shot(context, "stage7_cleansing_flower");
		world.getServer().runOnServer(server -> {
			Grave grave = graveOf(world.getConnection().getServerPlayer());
			check(grave.getState() == GraveState.ROOTED && grave.getPower() == 99,
				"a flower pulse returned the ground and lowered the obelisk's power");
		});
	}

	private static BlockPos viewCorruption(ClientGameTestContext context, TestSingleplayerContext world, BlockPos lower, BlockPos darkened) {
		int dx = darkened.getX() - lower.getX();
		int dz = darkened.getZ() - lower.getZ();
		Direction side = dx != 0 ? (dx > 0 ? Direction.EAST : Direction.WEST) : (dz > 0 ? Direction.SOUTH : Direction.NORTH);
		BlockPos view = lower.relative(side, 3).relative(side.getClockWise());
		world.getServer().runOnServer(server -> placePlayer(world.getConnection().getServerPlayer(), view));
		context.waitFor(mc -> mc.player.blockPosition().equals(view), 60);
		context.getInput().lookAt(lower);
		return view;
	}

	private static void bindLodestar(ClientGameTestContext context, TestSingleplayerContext world, BlockPos hearth, BlockPos anchor) {
		BlockPos bindingView = anchor.south(3);
		world.getServer().runOnServer(server -> {
			ServerPlayer player = world.getConnection().getServerPlayer();
			player.level().setBlockAndUpdate(hearth, VeldarBlocks.LAST_HEARTH.defaultBlockState());
			HearthData.get(server).set(GlobalPos.of(player.level().dimension(), hearth), Grant.of(player));
			HearthService.refreshPointers(server);
			var lodestar = Masters.byId(Veldar.id("lodestar")).orElseThrow();
			ItemStack pendant = MasterService.reissue(server, lodestar, player.nameAndId(), 2).stack();
			check(MasterService.promote(server, lodestar.id(), Veldar.id("lodestar_anchor"), MasterService.PromoteSource.ADMIN, false)
				.changed(), "the stage-II Lodestar can receive its anchor refinement");
			player.setItemInHand(InteractionHand.MAIN_HAND, pendant);
			ManaService.fill(player);
			placePlayer(player, hearth.north(4).west(2));
		});
		context.waitFor(mc -> mc.player.blockPosition().equals(hearth.north(4).west(2))
			&& mc.level.getBlockState(hearth).is(VeldarBlocks.LAST_HEARTH), 80);
		context.getInput().lookAt(hearth);
		context.waitTicks(5);
		clearScreenMessages(context);
		shot(context, "stage7_last_hearth");
		context.getInput().pressKey(VeldarKeys.TRAVEL);
		context.waitFor(mc -> mc.gui.screen() instanceof LodestarScreen screen
			&& routeButton(screen, Component.translatable("veldar.lodestar.hearth").getString()) != null, 50);
		context.runOnClient(mc -> {
			var buttons = mc.gui.screen().children().stream().filter(Button.class::isInstance).map(Button.class::cast).toList();
			check(buttons.stream().anyMatch(b -> b.active && b.getMessage().getString().equals(Component.translatable("veldar.lodestar.hearth").getString())),
				"Hearth is available before binding");
			check(buttons.stream().anyMatch(b -> !b.active && b.getMessage().getString().equals(Component.translatable("veldar.lodestar.solo").getString())),
				"unbound anchor is unavailable");
			mc.gui.screen().onClose();
		});
		world.getServer().runOnServer(server -> {
			ServerPlayer player = world.getConnection().getServerPlayer();
			check(!ChannelService.running(player), "closing the picker cancels without travelling");
			player.level().setBlockAndUpdate(anchor, VeldarBlocks.LAST_HEARTH.defaultBlockState());
			HearthService.light(player.level(), anchor, player);
			check(player.getMainHandItem().has(VeldarComponents.PERSONAL_ANCHOR), "second Hearth auto-bound");
			placePlayer(player, bindingView);
		});
		context.waitFor(mc -> mc.player.blockPosition().equals(bindingView) && mc.player.getMainHandItem().is(VeldarItems.LODESTAR)
			&& mc.level.getBlockState(anchor).is(VeldarBlocks.LAST_HEARTH), 80);
		context.getInput().lookAt(anchor);
		context.getInput().holdKey(options -> options.keyShift);
		try {
			context.waitTicks(3);
			context.getInput().pressKey(options -> options.keyUse);
			context.waitFor(mc -> mc.player.getMainHandItem().has(VeldarComponents.PERSONAL_ANCHOR), 30);
			shot(context, "stage7_second_hearth_bound");
		} finally {
			context.getInput().releaseKey(options -> options.keyShift);
		}
		context.getInput().pressKey(VeldarKeys.TRAVEL);
		context.waitFor(mc -> mc.gui.screen() instanceof LodestarScreen, 30);
		rename(context, false, "Дом");
		rename(context, true, "Лесная застава");
		context.runOnClient(mc -> mc.gui.screen().onClose());
	}

	private static void rename(ClientGameTestContext context, boolean second, String name) {
		var label = Component.translatable(second ? "veldar.lodestar.anchor" : "veldar.lodestar.hearth").getString();
		context.waitFor(mc -> mc.gui.screen() instanceof LodestarScreen screen && routeButton(screen, label) != null, 50);
		context.runOnClient(mc -> {
			var screen = (LodestarScreen) mc.gui.screen();
			clickRoute(screen, label);
			var button = screen.children().stream().filter(Button.class::isInstance).map(Button.class::cast)
				.filter(b -> b.active && b.getMessage().getString().equals(Component.translatable("veldar.lodestar.rename").getString()))
				.findFirst().orElseThrow();
			check(screen.mouseClicked(new MouseButtonEvent(button.getX()+5, button.getY()+5,
				new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, 0)), false), "edit button");
			check(screen.getFocused() instanceof EditBox box && box.visible, "typing goes straight to the name field");
			name.codePoints().forEach(c -> check(screen.charTyped(new CharacterEvent(c)), "typed a name character"));
		});
		if (second) {
			context.waitTicks(3);
			shot(context, "stage7_rename_hearth");
		}
		context.runOnClient(mc -> {
			var screen = mc.gui.screen();
			if (second) {
				check(screen.keyPressed(new KeyEvent(InputConstants.KEY_RETURN, InputConstants.KEYCODE_RETURN, 0)), "Enter saves");
				return;
			}
			var save = screen.children().stream().filter(Button.class::isInstance).map(Button.class::cast)
				.filter(b -> b.active && b.visible && b.getMessage().getString().equals(Component.translatable("veldar.lodestar.save").getString()))
				.findFirst().orElseThrow();
			check(screen.mouseClicked(new MouseButtonEvent(save.getX()+5, save.getY()+5,
				new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, 0)), false), "save button");
		});
		context.waitFor(mc -> mc.gui.screen() instanceof LodestarScreen screen && routeButton(screen, "✓ " + name) != null, 50);
	}

	private static void returnWithLodestar(ClientGameTestContext context, TestSingleplayerContext world, BlockPos start, BlockPos hearth, BlockPos anchor) {
		context.waitFor(mc -> mc.player.getMainHandItem().has(VeldarComponents.PERSONAL_ANCHOR), 60);
		world.getServer().runOnServer(server -> placePlayer(world.getConnection().getServerPlayer(), start));
		context.waitFor(mc -> mc.player.blockPosition().equals(start), 80);
		context.getInput().lookAt(anchor);
		context.getInput().holdKey(options -> options.keyShift);
		try {
			context.waitTicks(3);
			context.getInput().pressKey(InputConstants.KEY_X);
			context.waitFor(mc -> mc.gui.screen() instanceof LodestarScreen screen && routeButton(screen, "Лесная застава") != null, 50);
		} finally {
			context.getInput().releaseKey(options -> options.keyShift);
		}
		world.getServer().runOnServer(server -> check(!ChannelService.running(world.getConnection().getServerPlayer()),
			"the crouch shortcut opens the menu without starting a channel"));
		context.runOnClient(mc -> confirmRoute((LodestarScreen) mc.gui.screen(), "Лесная застава"));
		context.waitFor(mc -> mc.player.blockPosition().equals(anchor.above()), 100);
		context.getInput().lookAt(anchor);
		shot(context, "stage7_second_hearth_arrival");
		menuTravel(context, world, hearth.north(5).west(2), hearth, false);
		menuTravel(context, world, start, anchor, true);
		guideCompanion(context, world, start, hearth);
	}

	private static void menuTravel(ClientGameTestContext context, TestSingleplayerContext world, BlockPos start, BlockPos target, boolean personal) {
		world.getServer().runOnServer(server -> {
			ServerPlayer player = world.getConnection().getServerPlayer();
			CooldownService.resetAll(player);
			ManaService.fill(player);
			placePlayer(player, start);
		});
		context.waitFor(mc -> mc.player.blockPosition().equals(start) && !mc.player.isShiftKeyDown(), 80);
		context.getInput().lookAt(target);
		context.getInput().pressKey(VeldarKeys.TRAVEL);
		String label = personal ? "Лесная застава" : "Дом";
		context.waitFor(mc -> mc.gui.screen() instanceof LodestarScreen screen && routeButton(screen, label) != null, 50);
		world.getServer().runOnServer(server -> check(!ChannelService.running(world.getConnection().getServerPlayer()),
			"opening the travel menu does not start a channel"));
		if (!personal) shot(context, "stage7_lodestar_routes");
		context.runOnClient(mc -> clickRoute((LodestarScreen) mc.gui.screen(), label));
		world.getServer().runOnServer(server -> check(!ChannelService.running(world.getConnection().getServerPlayer()),
			"selecting a route waits for confirmation"));
		context.runOnClient(mc -> clickRoute((LodestarScreen) mc.gui.screen(), Component.translatable("veldar.lodestar.solo").getString()));
		context.waitFor(mc -> mc.gui.screen() == null && mc.player.blockPosition().equals(target.above()), 100);
	}

	private static Button routeButton(LodestarScreen screen, String label) {
		return screen.children().stream().filter(Button.class::isInstance).map(Button.class::cast)
			.filter(button -> button.active && button.visible && button.getMessage().getString().equals(label))
			.findFirst().orElse(null);
	}

	private static void clickRoute(LodestarScreen screen, String label) {
		Button choice = java.util.Objects.requireNonNull(routeButton(screen, label), label);
		double x = choice.getX() + choice.getWidth() / 2.0;
		double y = choice.getY() + choice.getHeight() / 2.0;
		check(screen.mouseClicked(new MouseButtonEvent(x, y, new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, 0)), false),
			"the destination menu accepted the click: " + label);
	}

	private static void confirmRoute(LodestarScreen screen, String label) {
		clickRoute(screen, label);
		clickRoute(screen, Component.translatable("veldar.lodestar.solo").getString());
	}

	private static void guideCompanion(ClientGameTestContext context, TestSingleplayerContext world, BlockPos start, BlockPos hearth) {
		BlockPos guestStart = start.east().south(2);
		TestUtil.Connected companion = world.getServer().computeOnServer(server -> {
			ServerPlayer guide = world.getConnection().getServerPlayer();
			CooldownService.resetAll(guide);
			ManaService.fill(guide);
			guide.giveExperiencePoints(100);
			placePlayer(guide, start);
			var connected = TestUtil.connect(guide.level(), Vec3.atBottomCenterOf(guestStart), "TravelCompanion");
			ServerPlayer guest = connected.player();
			guest.setGameMode(GameType.SURVIVAL);
			guest.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
			return connected;
		});
		try {
			UUID guestId = companion.player().getUUID();
			context.waitFor(mc -> mc.player.blockPosition().equals(start) && mc.level.getPlayerByUUID(guestId) != null, 80);
			clearScreenMessages(context);
			context.getInput().lookAt(guestStart.above());
			context.getInput().pressKey(InputConstants.KEY_X);
			context.waitTicks(4);
			world.getServer().runOnServer(server -> {
				check(ChannelService.running(world.getConnection().getServerPlayer()), "ordinary X started a Hearth channel");
				companion.player().connection.handlePlayerInput(new ServerboundPlayerInputPacket(new Input(false, false, false, false, false, true, false)));
			});
			context.waitFor(mc -> {
				var guest = mc.level.getPlayerByUUID(guestId);
				return guest != null && guest.isShiftKeyDown();
			}, 25);
			context.waitTicks(30);
			shot(context, "stage7_guide_volunteer");
			context.getInput().lookAt(hearth);
			context.waitTicks(4);
			shot(context, "stage7_hearth_beacon");
			context.waitFor(mc -> mc.player.blockPosition().equals(hearth.above()), 90);
			context.waitFor(mc -> {
				var guest = mc.level.getPlayerByUUID(guestId);
				return guest != null && guest.blockPosition().distSqr(hearth) <= 16;
			}, 50);
			world.getServer().runOnServer(server -> check(world.getConnection().getServerPlayer().totalExperience == 70,
				"the voluntary passenger cost the guide exactly 30 XP"));
			BlockPos guestFeet = context.computeOnClient(mc -> mc.level.getPlayerByUUID(guestId).blockPosition());
			context.getInput().lookAt(guestFeet.above());
			shot(context, "stage7_guide_hearth_arrival");
		} finally {
			world.getServer().runOnServer(server -> companion.leave());
		}
	}

	private static Grave graveOf(ServerPlayer owner) {
		var graves = GravesApi.getGravesOf(owner.getUUID());
		check(graves.size() == 1, "the player has one death obelisk");
		return graves.iterator().next();
	}

	private static void placePlayer(ServerPlayer player, BlockPos feet) {
		Vec3 at = Vec3.atBottomCenterOf(feet);
		player.teleportTo(at.x, at.y, at.z);
	}

	private static void check(boolean condition, String detail) {
		if (!condition) throw new AssertionError(detail);
	}

	private static void clearScreenMessages(ClientGameTestContext context) {
		context.runOnClient(mc -> {
			mc.gui.hud.getChat().clearMessages(false);
			mc.gui.toastManager().clear();
		});
	}

	private static void shot(ClientGameTestContext context, String name) {
		check(Files.isRegularFile(context.takeScreenshot(name)), "missing screenshot " + name);
	}
}
