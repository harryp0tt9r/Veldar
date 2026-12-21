package dev.veldar.test;

import java.nio.file.Files;
import java.util.HashSet;
import java.util.List;
import java.util.function.Predicate;

import com.mojang.blaze3d.platform.InputConstants;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.client.gametest.v1.world.TestWorldSave;

import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.ImageButton;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.gui.screens.recipebook.CraftingRecipeBookComponent;
import net.minecraft.client.gui.screens.recipebook.RecipeBookComponent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.Difficulty;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import dev.veldar.crafting.FoundryScreen;
import dev.veldar.crafting.WorkbenchBlockEntity;
import dev.veldar.crafting.WorkbenchMenu;
import dev.veldar.crafting.WorkbenchScreen;
import dev.veldar.crystal.CrystalKind;
import dev.veldar.data.ManaGrowth;
import dev.veldar.data.VeldarAttachments;
import dev.veldar.item.VeldarBlocks;
import dev.veldar.item.VeldarItems;
import dev.veldar.mana.ManaHooks;
import dev.veldar.mana.ManaService;
import dev.veldar.mana.reserve.CampId;

@SuppressWarnings("UnstableApiUsage")
public final class CraftingStationsClientGameTest implements FabricClientGameTest {
	private static final int NORMAL_SCALE = 3;
	private static final int SMALL_SCALE = 2;
	private static final int JOINED_PRICE = 600;
	private static final int POWDER_PRICE = 175;
	private static final int PLANK_UPPER = WorkbenchMenu.CRAFTING_START;
	private static final int PLANK_LOWER = PLANK_UPPER + 3;
	private static final int AMETHYST = WorkbenchMenu.CRYSTAL_START;
	private static final int PRISMARINE = AMETHYST + 4;
	private static final int AMETHYST_COLOR = 0xb586dc;
	private static final int PRISMARINE_COLOR = 0x79c4b0;

	@Override
	public void runTest(ClientGameTestContext context) {
		var original = context.computeOnClient(mc -> new ClientView(mc.getWindow().getScreenWidth(),
			mc.getWindow().getScreenHeight(), mc.options.guiScale().get(), mc.options.getCameraType(), mc.gui.hud.isHidden()));
		var regen = ManaHooks.setRegenPause(player -> true);
		try {
			context.getInput().resizeWindow(1280, 720);
			setGuiScale(context, NORMAL_SCALE);
			exerciseStations(context);
		} finally {
			ManaHooks.setRegenPause(regen);
			context.getInput().resizeWindow(original.width(), original.height());
			context.runOnClient(mc -> {
				mc.options.guiScale().set(original.scale());
				mc.options.setCameraType(original.camera());
				if (mc.gui.hud.isHidden() != original.hudHidden()) mc.gui.hud.toggle();
			});
		}
	}

	private static void exerciseStations(ClientGameTestContext context) {
		BlockPos workbench;
		TestWorldSave save;
		try (TestSingleplayerContext world = context.worldBuilder().adjustSettings(settings -> {
			settings.setDifficulty(Difficulty.PEACEFUL);
			settings.setWorldType(settings.getNormalPresetList().stream()
				.filter(entry -> entry.preset() != null && entry.preset().is(WorldPresets.FLAT)).findFirst().orElseThrow());
		}).create()) {
			world.getConnection().waitForChunksRender();
			workbench = prepareScene(world);
			context.waitFor(mc -> mc.level.getBlockState(workbench).is(VeldarBlocks.MAGICAL_WORKBENCH)
				&& mc.level.getBlockState(foundry(workbench)).is(VeldarBlocks.SMALL_FOUNDRY) && mc.player.onGround(), 80);
			sceneShots(context, world, workbench);
			vanillaAndMagicCraft(context, world, workbench);
			setHudHidden(context, true);
			frameBlocks(context, world, workbench, -0.60, 1.95, -17F, 33F);
			screenshot(context, "workbench_loaded_sockets");
			setHudHidden(context, false);
			save = world.getWorldSave();
		}

		try (TestSingleplayerContext world = save.open()) {
			world.getConnection().waitForChunksRender();
			waitForSocketColors(context, workbench, AMETHYST_COLOR, PRISMARINE_COLOR);
			openWorkbench(context, workbench);
			closeRecipeBook(context);
			waitForJoinedInputs(context, 1, 3, 1);
			waitForSlot(context, WorkbenchMenu.RESULT, Items.STICK, 4);
			waitForWorkbench(context, menu -> menu.etherCenti() == 1200 && menu.maxEtherCenti() == 3000
				&& menu.hasMagicPreview());

			screenshot(context, "crafting_044_workbench_small_after_restart");

			waitForSlot(context, WorkbenchMenu.MAGIC_RESULT, Items.SPECTRAL_ARROW, 2);
			shiftClick(context, WorkbenchMenu.MAGIC_RESULT);
			context.waitFor(mc -> mc.player.getInventory().countItem(Items.SPECTRAL_ARROW) == 4, 60);
			waitForWorkbench(context, menu -> menu.etherCenti() == 600 && menu.getResultSlot().getItem().isEmpty());
			waitForSlot(context, AMETHYST, Items.AMETHYST_SHARD, 2);
			waitForSlot(context, WorkbenchMenu.MAGIC_RESULT, VeldarItems.CRYSTAL_POWDER, 1);
			waitForWorkbench(context, menu -> menu.hasMagicPreview() && menu.priceCenti() == POWDER_PRICE && menu.status() == WorkbenchMenu.READY);

			hoverSlot(context, WorkbenchMenu.MAGIC_RESULT);
			screenshot(context, "crafting_044_workbench_powder");
			shiftClick(context, WorkbenchMenu.MAGIC_RESULT);
			context.waitFor(mc -> mc.player.getInventory().countItem(VeldarItems.CRYSTAL_POWDER) == 1, 60);
			waitForWorkbench(context, menu -> menu.etherCenti() == 600 - POWDER_PRICE && menu.status() == WorkbenchMenu.NO_RECIPE);
			waitForSocketColors(context, workbench, 0, 0);
			closeMenu(context);
			foundryCraft(context, world, workbench);
			closeMenu(context);
			showWorldShards(context, world, workbench);
		}
	}

	private static BlockPos prepareScene(TestSingleplayerContext world) {
		return world.getServer().computeOnServer(server -> {
			var player = world.getConnection().getServerPlayer();
			player.setGameMode(GameType.SURVIVAL);
			BlockPos bench = player.blockPosition().south(3);
			var level = player.level();
			var clock = level.dimensionType().defaultClock().orElseThrow();
			level.clockManager().setTotalTicks(clock, 5500);
			level.clockManager().setPaused(clock, true);
			for (BlockPos pos : BlockPos.betweenClosed(bench.offset(-3, -1, -6), bench.offset(5, -1, 3))) {
				boolean edge = pos.getX() == bench.getX() - 3 || pos.getX() == bench.getX() + 5 || pos.getZ() == bench.getZ() + 3;
				level.setBlockAndUpdate(pos, (edge ? Blocks.STONE_BRICKS : Blocks.SPRUCE_PLANKS).defaultBlockState());
			}
			for (BlockPos pos : BlockPos.betweenClosed(bench.offset(-2, 0, 2), bench.offset(4, 0, 2))) {
				level.setBlockAndUpdate(pos, Blocks.STONE_BRICKS.defaultBlockState());
			}
			for (BlockPos post : List.of(bench.offset(-2, 1, 2), bench.offset(4, 1, 2))) {
				level.setBlockAndUpdate(post, Blocks.STRIPPED_SPRUCE_LOG.defaultBlockState());
				level.setBlockAndUpdate(post.above(), Blocks.LANTERN.defaultBlockState());
			}
			level.setBlockAndUpdate(bench, VeldarBlocks.MAGICAL_WORKBENCH.defaultBlockState()
				.trySetValue(BlockStateProperties.HORIZONTAL_FACING, Direction.NORTH));
			level.setBlockAndUpdate(foundry(bench), VeldarBlocks.SMALL_FOUNDRY.defaultBlockState()
				.setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.NORTH));
			player.getInventory().setItem(9, new ItemStack(Items.AMETHYST_SHARD, 4));
			player.getInventory().setItem(10, new ItemStack(Items.IRON_INGOT));
			player.getInventory().setItem(11, new ItemStack(Items.GOLD_INGOT));
			player.getInventory().setItem(12, new ItemStack(Items.COAL));
			player.getInventory().setItem(13, new ItemStack(Items.OAK_LOG));
			player.getInventory().setItem(14, new ItemStack(Items.PRISMARINE_CRYSTALS, 2));
			player.getInventory().setItem(18, new ItemStack(VeldarBlocks.MAGICAL_WORKBENCH));
			player.getInventory().setItem(32, new ItemStack(VeldarBlocks.SMALL_FOUNDRY));
			player.awardRecipesByKey(List.of(ResourceKey.create(Registries.RECIPE, Identifier.withDefaultNamespace("oak_planks"))));
			// Awakening and four camps give this scene a reserve of 30 using the normal progression data.
			List<CampId> camps = List.of(new CampId(Level.OVERWORLD, new ChunkPos(0, 0)),
				new CampId(Level.OVERWORLD, new ChunkPos(1, 0)), new CampId(Level.OVERWORLD, new ChunkPos(2, 0)),
				new CampId(Level.OVERWORLD, new ChunkPos(3, 0)));
			player.setAttached(VeldarAttachments.MANA_GROWTH, new ManaGrowth(true, false, false, false, camps, false, List.of()));
			ManaService.fill(player);
			return bench;
		});
	}

	private static void sceneShots(ClientGameTestContext context, TestSingleplayerContext world, BlockPos bench) {
		context.runOnClient(mc -> {
			mc.options.setCameraType(CameraType.FIRST_PERSON);
			mc.gui.hud.getChat().clearMessages(false);
		});
		setHudHidden(context, true);
		frameBlocks(context, world, bench, 1.05, 2.85, 0F, 26F);
		screenshot(context, "crafting_044_both_blocks_world");
		frameBlocks(context, world, bench, -0.60, 1.95, -17F, 33F);
		screenshot(context, "crafting_044_workbench_world");
		frameBlocks(context, world, foundry(bench), -0.60, 1.95, -17F, 33F);
		screenshot(context, "crafting_044_foundry_cold_world");
		setHudHidden(context, false);
		context.getInput().pressKey(options -> options.keyInventory);
		context.waitForScreen(InventoryScreen.class);
		moveToSlot(context, findSlot(context, slot -> slot.getItem().is(VeldarBlocks.MAGICAL_WORKBENCH.asItem())));
		context.waitTicks(2);
		screenshot(context, "crafting_044_blocks_inventory");
		closeMenu(context);
		frameBlocks(context, world, bench, 1.05, 2.85, 0F, 24F);
	}

	private static void vanillaAndMagicCraft(ClientGameTestContext context, TestSingleplayerContext world, BlockPos bench) {
		setEther(world, 0);
		openWorkbench(context, bench);
		craftVanillaFromBook(context);
		check(world.getServer().computeOnServer(server -> ManaService.centi(world.getConnection().getServerPlayer()) == 0),
			"ordinary recipe worked with empty sockets and no ether");

		placePlankPair(context);
		placeInSlot(context, Items.AMETHYST_SHARD, AMETHYST);
		waitForSocketColors(context, bench, AMETHYST_COLOR, 0);
		waitForSlot(context, WorkbenchMenu.RESULT, Items.STICK, 4);
		setEther(world, 1800);
		int diagonalPlank = PLANK_UPPER + 4;
		moveStack(context, PLANK_LOWER, diagonalPlank, Items.OAK_PLANKS);
		waitForWorkbench(context, menu -> menu.hasMagicPreview() && menu.status() == WorkbenchMenu.MISSING_CRYSTALS
			&& menu.etherCenti() == 1800 && menu.priceCenti() == JOINED_PRICE);
		waitForSlot(context, WorkbenchMenu.MAGIC_RESULT, Items.SPECTRAL_ARROW, 2);
		moveCursor(context, 15, 15);
		screenshot(context, "crafting_044_workbench_missing_crystals");
		placeInSlot(context, Items.PRISMARINE_CRYSTALS, PRISMARINE);
		waitForSocketColors(context, bench, AMETHYST_COLOR, PRISMARINE_COLOR);
		moveStack(context, diagonalPlank, PLANK_LOWER, Items.OAK_PLANKS);
		waitForJoinedInputs(context, 2, 4, 2);
		waitForSlot(context, WorkbenchMenu.RESULT, Items.STICK, 4);
		waitForWorkbench(context, menu -> menu.hasMagicPreview());
		moveCursor(context, 15, 15);
		screenshot(context, "crafting_044_workbench_collision_default");

		setEther(world, 300);
		waitForWorkbench(context, menu -> menu.etherCenti() == 300 && menu.maxEtherCenti() == 3000
			&& menu.hasMagicPreview() && menu.status() == WorkbenchMenu.NO_ETHER);
		waitForSlot(context, WorkbenchMenu.MAGIC_RESULT, Items.SPECTRAL_ARROW, 2);
		moveCursor(context, 15, 15);
		screenshot(context, "crafting_044_workbench_insufficient");
		clickSlot(context, WorkbenchMenu.MAGIC_RESULT, InputConstants.MOUSE_BUTTON_LEFT);
		world.getConnection().waitForServerboundPackets();
		check(world.getServer().computeOnServer(server -> ManaService.centi(world.getConnection().getServerPlayer()) == 300),
			"taking with insufficient ether doesn't spend it");
		waitForJoinedInputs(context, 2, 4, 2);
		check(context.computeOnClient(mc -> workbenchMenu(mc).getCarried().isEmpty()), "the blocked preview cannot be taken");

		recoverEtherWithMenuOpen(context, world);
		setEther(world, 1800);
		waitForWorkbench(context, menu -> menu.etherCenti() == 1800 && menu.hasMagicPreview()
			&& menu.status() == WorkbenchMenu.READY && menu.priceCenti() == JOINED_PRICE);
		waitForSlot(context, WorkbenchMenu.MAGIC_RESULT, Items.SPECTRAL_ARROW, 2);
		moveCursor(context, 15, 15);
		screenshot(context, "crafting_044_workbench_magic_ready");
		clickSlot(context, WorkbenchMenu.MAGIC_RESULT, InputConstants.MOUSE_BUTTON_LEFT);
		context.waitFor(mc -> workbenchMenu(mc).getCarried().is(Items.SPECTRAL_ARROW)
			&& workbenchMenu(mc).getCarried().getCount() == 2, 60);
		clickSlot(context, findSlot(context, slot -> slot.index >= WorkbenchMenu.PLAYER_START && !slot.hasItem()), InputConstants.MOUSE_BUTTON_LEFT);
		context.waitFor(mc -> mc.player.getInventory().countItem(Items.SPECTRAL_ARROW) == 2, 60);
		waitForWorkbench(context, menu -> menu.etherCenti() == 1200);
		waitForJoinedInputs(context, 1, 3, 1);
		check(world.getServer().computeOnServer(server -> ManaService.centi(world.getConnection().getServerPlayer()) == 1200),
			"taking the shared result consumes six ether once");
		moveCursor(context, 15, 15);
		screenshot(context, "crafting_044_workbench_magic_after_take");
		closeMenu(context);

		setGuiScale(context, SMALL_SCALE);
		openWorkbench(context, bench);
		waitForJoinedInputs(context, 1, 3, 1);
		waitForSlot(context, WorkbenchMenu.RESULT, Items.STICK, 4);
		waitForWorkbench(context, menu -> menu.etherCenti() == 1200 && menu.hasMagicPreview());

		screenshot(context, "crafting_044_workbench_small_reopened");
		clickBookButton(context);
		context.waitFor(mc -> recipeBook(mc).isVisible() && bookButton((WorkbenchScreen) mc.gui.screen()).visible, 60);
		screenshot(context, "crafting_044_workbench_small_recipe_book");
		closeRecipeBook(context);
		world.getConnection().waitForServerboundPackets();
		closeMenu(context);
	}

	private static void waitForSocketColors(ClientGameTestContext context, BlockPos pos, int first, int last) {
		context.waitFor(mc -> mc.level != null && mc.level.getBlockEntity(pos) instanceof WorkbenchBlockEntity table
			&& table.socketColor(0) == first && table.socketColor(4) == last, 60);
	}

	private static void placePlankPair(ClientGameTestContext context) {
		int source = findSlot(context, slot -> slot.getItem().is(Items.OAK_PLANKS));
		clickSlot(context, source, InputConstants.MOUSE_BUTTON_LEFT);
		waitForWorkbench(context, menu -> menu.getCarried().is(Items.OAK_PLANKS));
		for (int index : new int[] {PLANK_UPPER, PLANK_LOWER}) {
			clickSlot(context, index, InputConstants.MOUSE_BUTTON_RIGHT);
			clickSlot(context, index, InputConstants.MOUSE_BUTTON_RIGHT);
			waitForSlot(context, index, Items.OAK_PLANKS, 2);
		}
	}

	private static void waitForJoinedInputs(ClientGameTestContext context, int planks, int amethyst, int prismarine) {
		waitForSlot(context, PLANK_UPPER, Items.OAK_PLANKS, planks);
		waitForSlot(context, PLANK_LOWER, Items.OAK_PLANKS, planks);
		waitForSlot(context, AMETHYST, Items.AMETHYST_SHARD, amethyst);
		waitForSlot(context, PRISMARINE, Items.PRISMARINE_CRYSTALS, prismarine);
	}

	private static void recoverEtherWithMenuOpen(ClientGameTestContext context, TestSingleplayerContext world) {
		setEther(world, JOINED_PRICE - 1);
		waitForWorkbench(context, menu -> menu.etherCenti() == JOINED_PRICE - 1 && menu.status() == WorkbenchMenu.NO_ETHER);
		var paused = ManaHooks.setRegenPause(player -> false);
		try {
			waitForWorkbench(context, menu -> menu.etherCenti() >= JOINED_PRICE && menu.status() == WorkbenchMenu.READY);
			waitForSlot(context, WorkbenchMenu.MAGIC_RESULT, Items.SPECTRAL_ARROW, 2);
		} finally {
			ManaHooks.setRegenPause(paused);
		}
	}

	private static void setEther(TestSingleplayerContext world, int centi) {
		world.getServer().runOnServer(server -> ManaService.set(world.getConnection().getServerPlayer(), centi));
	}

	private static void craftVanillaFromBook(ClientGameTestContext context) {
		if (context.computeOnClient(mc -> !recipeBook(mc).isVisible())) clickBookButton(context);
		context.waitFor(mc -> recipeBook(mc).isVisible(), 60);
		int[] origin = context.computeOnClient(mc -> {
			var screen = (WorkbenchScreen) mc.gui.screen();
			int width = mc.getWindow().getGuiScaledWidth();
			int height = mc.getWindow().getGuiScaledHeight();
			ImageButton button = bookButton(screen);
			// The book is centered on narrow screens and otherwise one pixel left of the worktop.
			int x = width < 433 ? (width - RecipeBookComponent.IMAGE_WIDTH) / 2
				: button.getX() - 40 - RecipeBookComponent.IMAGE_WIDTH - 1;
			return new int[] {x, (height - RecipeBookComponent.IMAGE_HEIGHT) / 2};
		});
		clickAt(context, origin[0] + 35, origin[1] + 19);
		context.getInput().typeChars(new ItemStack(Items.OAK_PLANKS).getHoverName().getString());
		context.waitTicks(2);
		screenshot(context, "crafting_044_workbench_recipe_book");
		clickAt(context, origin[0] + 20, origin[1] + 41);
		waitForSlot(context, WorkbenchMenu.RESULT, Items.OAK_PLANKS, 4);
		closeRecipeBook(context);
		check(context.computeOnClient(mc -> !workbenchMenu(mc).hasMagicPreview()), "ordinary recipe leaves the parchment empty");
		moveCursor(context, 15, 15);
		screenshot(context, "crafting_044_workbench_ordinary");
		shiftClick(context, WorkbenchMenu.RESULT);
		context.waitFor(mc -> mc.player.getInventory().countItem(Items.OAK_PLANKS) == 4, 60);
	}

	private static void foundryCraft(ClientGameTestContext context, TestSingleplayerContext world, BlockPos bench) {
		BlockPos foundry = foundry(bench);
		setGuiScale(context, NORMAL_SCALE);
		useStation(context, foundry);
		context.waitForScreen(FoundryScreen.class);
		for (Item item : List.of(Items.COAL, Items.IRON_INGOT, Items.GOLD_INGOT, VeldarItems.CRYSTAL_POWDER)) {
			shiftClick(context, findSlot(context, slot -> slot.getItem().is(item)));
		}
		context.waitFor(mc -> ((FoundryScreen) mc.gui.screen()).getMenu().progressFraction() > 0.1F, 60);
		screenshot(context, "crafting_044_foundry_progress");
		closeMenu(context);
		context.waitFor(mc -> mc.level.getBlockState(foundry).getValue(BlockStateProperties.LIT), 60);
		setHudHidden(context, true);
		frameBlocks(context, world, foundry, -0.60, 1.95, -17F, 33F);
		screenshot(context, "crafting_044_foundry_active_world");
		setHudHidden(context, false);
		setGuiScale(context, SMALL_SCALE);
		useStation(context, foundry);
		context.waitForScreen(FoundryScreen.class);
		waitForSlot(context, 4, VeldarItems.VELADIUM_INGOT, 1, 240);
		hoverSlot(context, 4);
		screenshot(context, "crafting_044_foundry_small");
		shiftClick(context, 4);
		context.waitFor(mc -> mc.player.getInventory().countItem(VeldarItems.VELADIUM_INGOT) == 1, 60);
	}

	private static void showWorldShards(ClientGameTestContext context, TestSingleplayerContext world, BlockPos bench) {
		var kinds = CrystalKind.values();
		world.getServer().runOnServer(server -> {
			var inventory = world.getConnection().getServerPlayer().getInventory();
			for (var kind : kinds) inventory.add(new ItemStack(kind.shard()));
		});
		openWorkbench(context, bench);
		closeRecipeBook(context);
		for (int i = 0; i < kinds.length; i++) {
			placeInSlot(context, kinds[i].shard(), WorkbenchMenu.CRYSTAL_START + i);
		}
		moveCursor(context, 15, 15);
		screenshot(context, "workbench_five_sockets_menu");
		setGuiScale(context, NORMAL_SCALE);
		screenshot(context, "workbench_five_sockets_menu_normal");
		setGuiScale(context, SMALL_SCALE);
		closeMenu(context);
		context.waitFor(mc -> {
			if (!(mc.level.getBlockEntity(bench) instanceof WorkbenchBlockEntity table)) return false;
			var colors = new HashSet<Integer>();
			for (int i = 0; i < kinds.length; i++) colors.add(table.socketColor(i));
			return !colors.contains(0) && colors.size() == kinds.length;
		}, 60);
		setHudHidden(context, true);
		frameBlocks(context, world, bench, 0.98, 2.15, 0F, 26F);
		screenshot(context, "crafting_amethyst_loaded_and_foundry");
		setHudHidden(context, false);
	}

	private static BlockPos foundry(BlockPos workbench) {
		return workbench.east(2);
	}

	private static void frameBlocks(ClientGameTestContext context, TestSingleplayerContext world, BlockPos pos,
			double x, double north, float yaw, float pitch) {
		Vec3 at = Vec3.atBottomCenterOf(pos).add(x, 0, -north);
		world.getServer().runOnServer(server -> world.getConnection().getServerPlayer().teleportTo(at.x, at.y, at.z));
		context.waitFor(mc -> mc.player.position().distanceToSqr(at) < 0.03 && mc.player.onGround(), 60);
		context.getInput().lookAt(yaw, pitch);
		context.waitTicks(3);
	}

	private static void setHudHidden(ClientGameTestContext context, boolean hidden) {
		context.runOnClient(mc -> {
			if (mc.gui.hud.isHidden() != hidden) mc.gui.hud.toggle();
		});
	}

	private static void setGuiScale(ClientGameTestContext context, int scale) {
		context.runOnClient(mc -> mc.options.guiScale().set(scale));
		context.waitFor(mc -> mc.getWindow().getGuiScale() == scale, 60);
	}

	private static void openWorkbench(ClientGameTestContext context, BlockPos pos) {
		useStation(context, pos);
		context.waitForScreen(WorkbenchScreen.class);
	}

	private static void useStation(ClientGameTestContext context, BlockPos pos) {
		context.runOnClient(mc -> mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND,
			new BlockHitResult(Vec3.atBottomCenterOf(pos).add(0.0, 0.74, -0.48), Direction.NORTH, pos, false)));
	}

	private static void closeMenu(ClientGameTestContext context) {
		context.runOnClient(mc -> mc.player.closeContainer());
		context.waitFor(mc -> mc.gui.screen() == null, 60);
	}

	private static void placeInSlot(ClientGameTestContext context, Item item, int destination) {
		moveStack(context, findSlot(context, slot -> slot.getItem().is(item)), destination, item);
	}

	private static void moveStack(ClientGameTestContext context, int source, int destination, Item item) {
		clickSlot(context, source, InputConstants.MOUSE_BUTTON_LEFT);
		context.waitFor(mc -> screen(mc).getMenu().getCarried().is(item), 60);
		clickSlot(context, destination, InputConstants.MOUSE_BUTTON_LEFT);
		context.waitFor(mc -> screen(mc).getMenu().getSlot(destination).getItem().is(item), 60);
	}

	private static int findSlot(ClientGameTestContext context, Predicate<Slot> filter) {
		context.waitFor(mc -> screen(mc).getMenu().slots.stream().anyMatch(filter), 60);
		return context.computeOnClient(mc -> screen(mc).getMenu().slots.stream().filter(filter).findFirst().orElseThrow().index);
	}

	private static void waitForSlot(ClientGameTestContext context, int index, Item item, int count) {
		waitForSlot(context, index, item, count, 60);
	}

	private static void waitForSlot(ClientGameTestContext context, int index, Item item, int count, int timeout) {
		context.waitFor(mc -> {
			ItemStack stack = screen(mc).getMenu().getSlot(index).getItem();
			return stack.is(item) && stack.getCount() == count;
		}, timeout);
	}

	private static void clickSlot(ClientGameTestContext context, int slot, int button) {
		moveToSlot(context, slot);
		context.getInput().pressMouse(button);
	}

	private static void waitForWorkbench(ClientGameTestContext context, Predicate<WorkbenchMenu> condition) {
		context.waitFor(mc -> condition.test(workbenchMenu(mc)), 80);
	}

	private static void shiftClick(ClientGameTestContext context, int slot) {
		int[] position = slotPosition(context, slot);
		// Fabric's synthetic mouse input always supplies zero modifiers. Feed Shift through the screen event.
		context.runOnClient(mc -> {
			var screen = screen(mc);
			var event = new MouseButtonEvent(position[0], position[1],
				new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, InputConstants.MOD_SHIFT));
			check(screen.mouseClicked(event, false), "shift-click reaches slot " + slot);
			screen.mouseReleased(event);
		});
		context.waitTick();
	}

	private static void hoverSlot(ClientGameTestContext context, int slot) {
		moveToSlot(context, slot);
		context.waitTicks(2);
	}

	private static void moveToSlot(ClientGameTestContext context, int slot) {
		int[] position = slotPosition(context, slot);
		moveCursor(context, position[0], position[1]);
	}

	private static int[] slotPosition(ClientGameTestContext context, int slot) {
		return context.computeOnClient(mc -> {
			var screen = screen(mc);
			int panelWidth = screen instanceof WorkbenchScreen ? 226 : 176;
			int panelHeight = switch (screen) {
				case WorkbenchScreen ignored -> 188;
				case FoundryScreen ignored -> 174;
				default -> 166;
			};
			Slot target = screen.getMenu().getSlot(slot);
			int left = (screen.width - panelWidth) / 2;
			int top = (screen.height - panelHeight) / 2;
			return new int[] {left + target.x + 8, top + target.y + 8};
		});
	}

	private static void closeRecipeBook(ClientGameTestContext context) {
		if (context.computeOnClient(mc -> recipeBook(mc).isVisible())) {
			if (context.computeOnClient(mc -> bookButton((WorkbenchScreen) mc.gui.screen()).visible)) clickBookButton(context);
			else context.getInput().pressKey(InputConstants.KEY_ESCAPE);
			context.waitFor(mc -> !recipeBook(mc).isVisible(), 60);
		}
	}

	private static void clickBookButton(ClientGameTestContext context) {
		moveToButton(context, ImageButton.class::isInstance);
		context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_LEFT);
	}

	private static void moveToButton(ClientGameTestContext context, Predicate<Button> filter) {
		int[] position = context.computeOnClient(mc -> {
			var button = mc.gui.screen().children().stream().filter(Button.class::isInstance).map(Button.class::cast)
				.filter(filter).findFirst().orElseThrow();
			return new int[] {button.getX() + button.getWidth() / 2, button.getY() + button.getHeight() / 2};
		});
		moveCursor(context, position[0], position[1]);
	}

	private static void clickAt(ClientGameTestContext context, int x, int y) {
		moveCursor(context, x, y);
		context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_LEFT);
	}

	private static void moveCursor(ClientGameTestContext context, int x, int y) {
		double[] position = context.computeOnClient(mc -> {
			var window = mc.getWindow();
			double scaleX = (double) window.getScreenWidth() / window.getGuiScaledWidth();
			double scaleY = (double) window.getScreenHeight() / window.getGuiScaledHeight();
			return new double[] {x * scaleX, y * scaleY};
		});
		context.getInput().setCursorPos(position[0], position[1]);
	}

	private static CraftingRecipeBookComponent recipeBook(Minecraft mc) {
		return mc.gui.screen().children().stream().filter(CraftingRecipeBookComponent.class::isInstance)
			.map(CraftingRecipeBookComponent.class::cast).findFirst().orElseThrow();
	}

	private static WorkbenchMenu workbenchMenu(Minecraft mc) {
		return ((WorkbenchScreen) mc.gui.screen()).getMenu();
	}

	private static AbstractContainerScreen<?> screen(Minecraft mc) {
		return (AbstractContainerScreen<?>) mc.gui.screen();
	}

	private static ImageButton bookButton(WorkbenchScreen screen) {
		return screen.children().stream().filter(ImageButton.class::isInstance).map(ImageButton.class::cast)
			.findFirst().orElseThrow();
	}

	private static void screenshot(ClientGameTestContext context, String name) {
		context.runOnClient(mc -> mc.gui.toastManager().clear());
		check(Files.isRegularFile(context.takeScreenshot(name)), "saved " + name);
	}

	private record ClientView(int width, int height, int scale, CameraType camera, boolean hudHidden) { }

	private static void check(boolean passed, String what) {
		if (!passed) throw new AssertionError(what);
	}
}
