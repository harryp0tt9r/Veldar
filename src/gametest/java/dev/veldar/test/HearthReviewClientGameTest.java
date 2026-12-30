package dev.veldar.test;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import dev.veldar.access.Reconciler;
import dev.veldar.artifact.Artifacts;
import dev.veldar.artifact.OpalData;
import dev.veldar.channel.PersonalAnchor;
import dev.veldar.client.LodestarScreen;
import dev.veldar.client.VeldarKeys;
import dev.veldar.crucible.CrucibleLayout;
import dev.veldar.data.HearthData;
import dev.veldar.data.MasterRegistry;
import dev.veldar.data.VeldarAttachments;
import dev.veldar.hearth.HearthNames;
import dev.veldar.hearth.HearthRoutes;
import dev.veldar.hearth.HearthService;
import dev.veldar.item.VeldarBlocks;
import dev.veldar.item.VeldarCreativeTab;
import dev.veldar.item.VeldarItems;
import dev.veldar.mana.ManaService;
import dev.veldar.master.MasterService;
import dev.veldar.net.HearthNamePayload;
import dev.veldar.net.LodestarRoutesRequestPayload;
import dev.veldar.shrine.MasterImprint;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.client.gametest.v1.world.TestWorldSave;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.presets.WorldPresets;

@SuppressWarnings("UnstableApiUsage")
public final class HearthReviewClientGameTest implements FabricClientGameTest {
	private static final List<String> NAMES = List.of("Берег", "Сосновый двор", "Каменный круг", "Кузница", "Янтарная тропа");

	private record Scene(BlockPos start, List<GlobalPos> homes, UUID owner) {}

	@Override
	public void runTest(ClientGameTestContext context) {
		TestWorldSave save;
		Scene scene;
		try (var world = context.worldBuilder().adjustSettings(settings -> {
			settings.setName("Veldar 0.9.1 — гейм-ревью");
			settings.setGameMode(WorldCreationUiState.SelectedGameMode.CREATIVE);
			settings.setAllowCommands(true);
			settings.setDifficulty(Difficulty.PEACEFUL);
			settings.setWorldType(settings.getNormalPresetList().stream()
				.filter(entry -> entry.preset() != null && entry.preset().is(WorldPresets.FLAT)).findFirst().orElseThrow());
		}).create()) {
			world.getConnection().waitForChunksDownload();
			scene = world.getServer().computeOnServer(server -> prepare(world.getConnection().getServerPlayer()));
			context.waitFor(mc -> scene.homes().stream()
				.allMatch(point -> mc.level.getBlockState(point.pos()).is(VeldarBlocks.LAST_HEARTH)), 120);
			context.getInput().lookAt(scene.homes().get(1).pos());
			world.getConnection().waitForChunksRender();
			context.waitTicks(3);
			context.takeScreenshot("veldar_091_hearths_review_world");
			save = world.getWorldSave();
		}
		exportPreview(save, scene.owner());
		verifyMenu(context, save, scene);
	}

	private static Scene prepare(ServerPlayer player) {
		var level = player.level();
		BlockPos start = player.blockPosition().immutable();
		var clock = level.dimensionType().defaultClock().orElseThrow();
		level.clockManager().setTotalTicks(clock, 5500);
		level.clockManager().setPaused(clock, true);
		player.teleportTo(start.getX() + .5, start.getY(), start.getZ() + .5);
		player.setYRot(0);
		player.setXRot(11);
		placeHearth(player, start.south(12), Blocks.STONE_BRICKS);
		List<GlobalPos> points = List.of(
			placeHearth(player, start.offset(-7, 0, 7), Blocks.PRISMARINE_BRICKS),
			placeHearth(player, start.offset(0, 0, 7), Blocks.MOSSY_STONE_BRICKS),
			placeHearth(player, start.offset(7, 0, 7), Blocks.SMOOTH_STONE),
			placeHearth(player, start.offset(-7, 0, 14), Blocks.NETHER_BRICKS),
			placeHearth(player, start.offset(7, 0, 14), Blocks.RED_SANDSTONE));
		placeWorkshop(player, start.offset(6, 0, -5));

		var server = level.getServer();
		var star = MasterService.issue(server, TestUtil.def("lodestar"), player.nameAndId(), 2).orElseThrow();
		var registry = MasterRegistry.get(server);
		check(registry.addTuning(PersonalAnchor.LODESTAR, star.entry().instance(), PersonalAnchor.TUNING) == MasterRegistry.Change.CHANGED,
			"the review Lodestar has the personal route upgrade");
		Reconciler.reconcile(star.stack(), player, registry);
		player.getInventory().setItem(0, star.stack());
		player.setAttached(VeldarAttachments.MANA_GROWTH, CrucibleIntegrationGameTest.reserve30Growth());
		ManaService.fill(player);
		for (int index = 0; index < points.size(); index++) {
			HearthNames.rename(player, new HearthNamePayload(star.entry().instance(), true, points.get(index), NAMES.get(index)));
		}
		check(HearthData.get(server).personal(player.getUUID()).size() == points.size(), "all five points are registered");
		return new Scene(start, points, player.getUUID());
	}

	private static GlobalPos placeHearth(ServerPlayer player, BlockPos center, Block pavement) {
		var level = player.level();
		for (BlockPos pos : BlockPos.betweenClosed(center.offset(-1, -1, -1), center.offset(1, -1, 1))) {
			level.setBlockAndUpdate(pos, pavement.defaultBlockState());
		}
		level.setBlockAndUpdate(center, VeldarBlocks.LAST_HEARTH.defaultBlockState());
		HearthService.light(level, center, player);
		return GlobalPos.of(level.dimension(), center);
	}

	private static void placeWorkshop(ServerPlayer player, BlockPos center) {
		var level = player.level();
		for (BlockPos pos : BlockPos.betweenClosed(center.offset(-4, -1, -4), center.offset(4, -1, 4))) {
			level.setBlockAndUpdate(pos, Blocks.POLISHED_DEEPSLATE.defaultBlockState());
		}
		level.setBlockAndUpdate(center, VeldarBlocks.CRUCIBLE.defaultBlockState());
		for (BlockPos offset : CrucibleLayout.SMALL.pedestals()) {
			level.setBlockAndUpdate(center.offset(offset), VeldarBlocks.PEDESTAL.defaultBlockState());
		}
		level.setBlockAndUpdate(center.offset(-3, 0, -2), VeldarBlocks.SMALL_FOUNDRY.defaultBlockState());
		level.setBlockAndUpdate(center.offset(-3, 0, 0), Blocks.CRAFTING_TABLE.defaultBlockState());
		level.setBlockAndUpdate(center.offset(-3, 0, 2), VeldarBlocks.CRYSTAL_CHARGER.defaultBlockState());
		var tab = BuiltInRegistries.CREATIVE_MODE_TAB.getValueOrThrow(VeldarCreativeTab.KEY);
		tab.buildContents(new CreativeModeTab.ItemDisplayParameters(level.enabledFeatures(), false, level.registryAccess()));
		var sample = tab.getDisplayItems();
		player.getInventory().setItem(1, new ItemStack(VeldarItems.LAST_HEARTH));
		player.getInventory().setItem(2, sample.stream().filter(stack -> MasterImprint.master(stack)
			.filter(def -> def.item() == VeldarItems.DRY_WIND).isPresent()).findFirst().orElseThrow().copy());
		player.getInventory().setItem(3, new ItemStack(Items.NETHERITE_INGOT, 2));
		player.getInventory().setItem(4, new ItemStack(VeldarItems.VELADIUM_INGOT));
		player.getInventory().setItem(5, new ItemStack(Items.COAL));
		player.getInventory().setItem(6, new ItemStack(VeldarItems.SWORD_HILT));
		player.getInventory().setItem(7, sample.stream().filter(stack -> stack.is(VeldarItems.OPAL)
			&& OpalData.fromItem(stack).charge() == OpalData.FULL).findFirst().orElseThrow().copy());
	}

	private static void verifyMenu(ClientGameTestContext context, TestWorldSave save, Scene scene) {
		try (TestSingleplayerContext world = save.open()) {
			world.getConnection().waitForChunksRender();
			world.getServer().runOnServer(server -> {
				var player = world.getConnection().getServerPlayer();
				var data = Artifacts.data(player.getMainHandItem());
				var page = HearthRoutes.view(player, new LodestarRoutesRequestPayload(data.instance(), 1));
				check(page != null && page.page() == 1 && page.personal().stream().map(route -> route.name()).toList()
					.equals(NAMES.subList(3, 5)), "the server restores both named routes on the second page");
			});
			context.getInput().pressKey(VeldarKeys.TRAVEL);
			context.waitFor(mc -> mc.gui.screen() instanceof LodestarScreen screen && widget(screen, NAMES.getFirst()) != null, 120);
			context.takeScreenshot("veldar_091_hearths_page_one");
			var next = context.computeOnClient(mc -> {
				var button = widget(mc.gui.screen(), "›");
				var scale = mc.getWindow().getGuiScale();
				return new double[]{(button.getX() + button.getWidth() / 2.0) * scale,
					(button.getY() + button.getHeight() / 2.0) * scale};
			});
			context.getInput().setCursorPos(next[0], next[1]);
			context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_LEFT);
			context.waitFor(mc -> mc.gui.screen() instanceof LodestarScreen screen && widget(screen, NAMES.getLast()) != null, 120);
			context.runOnClient(mc -> click(mc.gui.screen(), NAMES.getLast()));
			context.waitTicks(60);
			world.getServer().runOnServer(server -> check(world.getConnection().getServerPlayer().blockPosition().equals(scene.start()),
				"selecting a personal destination does not begin teleportation"));
			context.takeScreenshot("veldar_091_hearths_page_two_selected");
			context.runOnClient(mc -> {
				var screen = mc.gui.screen();
				click(screen, "Назвать");
				var edit = screen.children().stream().filter(child -> child instanceof EditBox box && box.visible)
					.map(EditBox.class::cast).findFirst().orElseThrow();
				edit.setValue("Янтарный Очаг");
				click(screen, "Сохранить");
			});
			context.waitFor(mc -> mc.gui.screen() instanceof LodestarScreen screen && widget(screen, "Янтарный Очаг") != null, 120);
			context.runOnClient(mc -> {
				click(mc.gui.screen(), "Янтарный Очаг");
				click(mc.gui.screen(), "Перейти");
			});
			context.waitFor(mc -> mc.player != null && mc.player.blockPosition().equals(scene.homes().getLast().pos().above()), 160);
		}
	}

	private static AbstractWidget widget(Screen screen, String text) {
		return screen.children().stream().filter(element -> element instanceof AbstractWidget button
			&& button.visible && button.getMessage().getString().contains(text)).map(AbstractWidget.class::cast).findFirst().orElse(null);
	}

	private static void click(Screen screen, String text) {
		var button = widget(screen, text);
		check(button != null && button.active, "the route screen has an active " + text + " button");
		var event = new MouseButtonEvent(button.getX() + button.getWidth() / 2.0,
			button.getY() + button.getHeight() / 2.0, new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, 0));
		check(screen.mouseClicked(event, false), "the route screen accepts the " + text + " click");
		screen.mouseReleased(event);
	}

	private static void exportPreview(TestWorldSave save, UUID owner) {
		String directory = System.getProperty("veldar.review.output");
		if (directory == null) return;
		Path output = Path.of(directory);
		Path source = save.getSaveDirectory();
		try {
			Path copy = Files.createDirectory(Files.createDirectories(output).resolve("veldar-091-review"));
			try (var paths = Files.walk(source)) {
				for (Path file : paths.toList()) {
					Path relative = source.relativize(file);
					if (relative.toString().isEmpty() || file.getFileName().toString().equals("session.lock")) continue;
					if (Files.isDirectory(file)) Files.createDirectories(copy.resolve(relative));
					else Files.copy(file, copy.resolve(relative));
				}
			}
			Files.writeString(output.resolve("player.uuid"), owner.toString() + "\n");
		} catch (IOException error) {
			throw new UncheckedIOException("Cannot export the isolated review save", error);
		}
	}

	private static void check(boolean condition, String reason) {
		if (!condition) throw new AssertionError(reason);
	}
}
