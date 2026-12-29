package dev.veldar.test;

import java.nio.file.Files;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.CameraType;
import net.minecraft.client.input.MouseButtonEvent;
import dev.veldar.izbornik.BookMenu;
import dev.veldar.izbornik.ResearchTableBlock;
import net.minecraft.client.input.MouseButtonInfo;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.Difficulty;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import dev.veldar.crystal.CrystalKind;
import dev.veldar.izbornik.BookScreen;
import dev.veldar.crucible.CrucibleLayout;
import dev.veldar.izbornik.Diagram;
import dev.veldar.izbornik.GuardSign;
import dev.veldar.izbornik.Izbornik;
import dev.veldar.izbornik.Knowledge;
import dev.veldar.izbornik.Journal;
import dev.veldar.izbornik.ResearchTableScreen;
import dev.veldar.item.VeldarItems;

@SuppressWarnings("UnstableApiUsage")
public final class IzbornikClientGameTest implements FabricClientGameTest {
	@Override
	public void runTest(ClientGameTestContext context) {
		var camera = context.computeOnClient(mc -> mc.options.getCameraType());
		var old = context.computeOnClient(mc -> new int[]{mc.getWindow().getScreenWidth(),
			mc.getWindow().getScreenHeight(), mc.options.guiScale().get()});
		context.getInput().resizeWindow(1280, 720);
		context.runOnClient(mc -> mc.options.guiScale().set(3));
		try (var world = context.worldBuilder().adjustSettings(settings -> {
			settings.setDifficulty(Difficulty.PEACEFUL);
			settings.setWorldType(settings.getNormalPresetList().stream()
				.filter(entry -> entry.preset() != null && entry.preset().is(WorldPresets.FLAT)).findFirst().orElseThrow());
		}).create()) {
			world.getConnection().waitForChunksRender();
			exercise(context, world);
		} finally {
			context.runOnClient(mc -> mc.options.setCameraType(camera));
			context.getInput().resizeWindow(old[0], old[1]);
			context.runOnClient(mc -> mc.options.guiScale().set(old[2]));
		}
	}

	private static void exercise(ClientGameTestContext c, TestSingleplayerContext world) {
		Item[] batch = {Izbornik.BOOK, CrystalKind.ROCK_CRYSTAL.shard(), CrystalKind.MORION.shard()};
		BlockPos table = world.getServer().computeOnServer(server -> {
			var player = world.getConnection().getServerPlayer();
			player.setGameMode(GameType.SURVIVAL);
			var pos = player.blockPosition().south(2);
			player.level().setBlockAndUpdate(pos, ResearchTableBlock.state(Direction.NORTH, ResearchTableBlock.Part.LEFT));
			player.level().setBlockAndUpdate(pos.east(), ResearchTableBlock.state(Direction.NORTH, ResearchTableBlock.Part.RIGHT));
			player.level().setBlockAndUpdate(pos.west(), GuardSign.BLOCK.defaultBlockState());
			for (int i = 0; i < batch.length; i++) player.getInventory().setItem(i, new ItemStack(batch[i]));
			return pos;
		});
		c.waitFor(mc -> mc.player.getMainHandItem().is(Izbornik.BOOK) && mc.level.getBlockState(table).is(Izbornik.TABLE), 80);
		c.runOnClient(mc -> {
			mc.options.setCameraType(CameraType.FIRST_PERSON);
			mc.player.setXRot(24);
			mc.player.setYRot(-13);
		});
		c.waitTicks(43);
		c.runOnClient(mc -> {
			for (String type : new String[]{"intro", "memory"}) {
				for (int i = 0; i < 5; i++) {
					var line = Component.translatable("menu.veldar.izbornik.voice." + type + "." + i);
					check(mc.font.split(line, 125).size() <= 4, "dialogue fits the page: " + line.getString());
				}
			}
		});
		shot(c, "held");
		use(c, table);
		c.waitForScreen(ResearchTableScreen.class);
		for (Item item : batch) {
			c.runOnClient(mc -> {
				var screen = (ResearchTableScreen) mc.gui.screen();
				var slot = screen.getMenu().slots.stream().filter(s -> s.getItem().is(item)).findFirst().orElseThrow();
				var click = new MouseButtonEvent((screen.width-ResearchTableScreen.WIDTH)/2 + slot.x + 8, (screen.height-ResearchTableScreen.HEIGHT)/2 + slot.y + 8,
					new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, InputConstants.MOD_SHIFT));
				check(screen.mouseClicked(click, false), "shift-click input");
				screen.mouseReleased(click);
			});
			c.waitTick();
		}
		c.waitFor(mc -> ((ResearchTableScreen) mc.gui.screen()).getMenu().preview() == (Knowledge.CRYSTAL | Knowledge.MORION), 60);
		c.waitTicks(7);
		shot(c, "desk_opening");
		c.waitTicks(19);
		shot(c, "table");
		click(c, ResearchTableScreen.WIDTH, ResearchTableScreen.HEIGHT, ResearchTableScreen.STUDY_X + ResearchTableScreen.STUDY_WIDTH/2,
			ResearchTableScreen.STUDY_Y + ResearchTableScreen.STUDY_HEIGHT/2);
		c.waitFor(mc -> ((ResearchTableScreen) mc.gui.screen()).getMenu().studyRevision() == 1, 60);
		c.waitTicks(5);
		shot(c, "study");
		c.waitTicks(24);
		shot(c, "written");
		c.runOnClient(mc -> mc.player.closeContainer());
		c.waitFor(mc -> mc.gui.screen() == null && mc.player.getInventory().countItem(Izbornik.BOOK) == 1, 60);
		use(c, table.west());
		c.waitTicks(3);
		world.getServer().runOnServer(server -> {
			var player = world.getConnection().getServerPlayer();
			check(Knowledge.memory(player), "inspecting the guard sign creates a memory");
			for (Item item : batch) check(player.getInventory().countItem(item) == 1, "returned " + item);
			player.getInventory().setItem(player.getInventory().getSelectedSlot(), new ItemStack(Izbornik.BOOK));
		});
		c.waitFor(mc -> mc.player.getMainHandItem().is(Izbornik.BOOK), 60);
		c.runOnClient(mc -> {
			mc.player.setXRot(0);
			mc.player.setYRot(130);
			mc.gameMode.useItem(mc.player, InteractionHand.MAIN_HAND);
		});
		c.waitForScreen(BookScreen.class);
		check(c.computeOnClient(mc -> ((BookScreen) mc.gui.screen()).friendPortrait().width() == 0),
			"Friend is hidden during the opening animation");
		bookClick(c, 282, 62);
		c.waitTicks(4);
		shot(c, "cover");
		c.waitTicks(6);
		shot(c, "opening");
		c.waitTicks(4);
		shot(c, "two_hands");
		c.waitTicks(5);
		shot(c, "opening_sky");
		c.waitFor(mc -> mc.gui.screen() instanceof BookScreen b && b.readyForInput() && b.getMenu().samples() == (Knowledge.CRYSTAL | Knowledge.MORION)
			&& b.getMenu().memory() && b.getMenu().personality() >= 0 && BookMenu.reading(mc.player), 80);
		check(c.computeOnClient(mc -> {
			var screen = (BookScreen) mc.gui.screen();
			return !screen.showingArticle() && screen.getMenu().bookmark() == -1 && screen.selectedNode() == 17;
		}), "opening ignores clicks on the hidden map");
		int voice = c.computeOnClient(mc -> ((BookScreen)mc.gui.screen()).getMenu().personality());
		checkBookLayout(c, false);
		checkFriendLayout(c, true);
		expectFriendLine(c, "greeting");
		clickFriend(c);
		expectFriendLine(c, "greeting");
		c.waitTicks(10);
		shot(c, "friend_compact_map");
		c.runOnClient(mc -> mc.options.guiScale().set(2));
		c.waitFor(mc -> mc.getWindow().getGuiScale() == 2, 60);
		checkFriendLayout(c, false);
		expectFriendLine(c, "greeting");
		shot(c, "friend_wide_map");
		c.runOnClient(mc -> mc.options.guiScale().set(3));
		c.waitFor(mc -> mc.getWindow().getGuiScale() == 3, 60);
		checkFriendLayout(c, true);
		shot(c, "map");
		c.runOnClient(mc -> {
			var screen = (BookScreen) mc.gui.screen();
			float x = screen.screenX(93), y = screen.screenY(159);
			float dragX = screen.screenX(106) - x, dragY = screen.screenY(166) - y;
			check(screen.mouseScrolled(x, y, 0, 2) && screen.mapZoom() > 1, "zoom the map");
			double oldX = screen.mapPanX(), oldY = screen.mapPanY();
			var event = new MouseButtonEvent(x, y, new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, 0));
			check(screen.mouseClicked(event, false) && screen.mouseDragged(event, dragX, dragY) && screen.mouseReleased(event)
				&& screen.mapPanX() > oldX && screen.mapPanY() > oldY, "pan the map");
		});
		shot(c, "zoom");
		double[] lens = c.computeOnClient(mc -> {
			var b = (BookScreen) mc.gui.screen();
			return new double[]{b.mapPanX(), b.mapPanY(), b.mapZoom()};
		});
		mapNode(c, 16);
		expectEntry(c, 16, true);
		bookClick(c, 28, 28);
		check(c.computeOnClient(mc -> {
			var b = (BookScreen) mc.gui.screen();
			return lens[0] == b.mapPanX() && lens[1] == b.mapPanY() && lens[2] == b.mapZoom();
		}), "article preserves the exact dragged map");
		bookClick(c, 356, 220);
		check(c.computeOnClient(mc -> {
			var b = (BookScreen) mc.gui.screen();
			return b.mapZoom() == 1 && b.mapPanX() == 0 && b.mapPanY() == 0;
		}), "restore the map centre and zoom");
		mapNode(c, 7);
		c.waitFor(mc -> mc.gui.screen() instanceof BookScreen b && b.showingArticle() && b.selectedNode() == 7, 40);
		c.waitTicks(5);
		shot(c, "page");
		check(c.computeOnClient(mc -> !((BookScreen)mc.gui.screen()).readyForInput()), "page covers the controls");
		bookClick(c, 355, 29);
		c.waitTicks(5);
		shot(c, "page_landing");
		c.waitTicks(10);
		check(c.computeOnClient(mc -> ((BookScreen)mc.gui.screen()).getMenu().bookmark() == -1), "hidden ribbon ignored");
		bookClick(c, 355, 29);
		c.waitFor(mc -> ((BookScreen)mc.gui.screen()).getMenu().bookmark() == 7, 60);
		shot(c, "recipe");
		c.waitFor(mc -> ((BookScreen) mc.gui.screen()).friendSubtitle() == null, 120);
		clickFriend(c);
		expectFriendLine(c, "invitation");
		c.waitTicks(10);
		shot(c, "friend_compact_spread");
		bookClick(c, 28, 28);
		check(c.computeOnClient(mc -> mc.gui.screen() instanceof BookScreen b && !b.showingArticle() && b.readyForInput()),
			"back button restores the map immediately");
		c.waitTicks(3);
		shot(c, "map_return");
		mapNode(c, 7);
		c.waitTicks(3);
		c.getInput().pressKey(InputConstants.KEY_ESCAPE);
		c.waitFor(mc -> mc.gui.screen() instanceof BookScreen b && !b.showingArticle() && b.readyForInput(), 5);
		shot(c, "map_interrupted");
		bookClick(c, 28, 116);
		c.waitFor(mc -> mc.gui.screen() instanceof BookScreen b && b.showingMemory() && !b.showingArticle(), 60);
		shot(c, "rift");
		bookClick(c, 215, 119);
		c.waitFor(mc -> ((BookScreen)mc.gui.screen()).showingArticle(), 40);
		c.waitTicks(18);
		shot(c, "memory");
		check(!clickBook(c, 352, 153), "removed companion has no voice button");
		c.getInput().pressKey(InputConstants.KEY_ESCAPE);
		c.waitFor(mc -> mc.gui.screen() instanceof BookScreen b && !b.showingArticle(), 40);
		c.waitTicks(18);
		bookClick(c, 28, 82);
		check(c.computeOnClient(mc -> !((BookScreen)mc.gui.screen()).showingMemory()), "return to craft branch");
		c.getInput().pressKey(InputConstants.KEY_ESCAPE);
		c.waitFor(mc -> mc.gui.screen() instanceof BookScreen && !BookMenu.reading(mc.player), 12);
		c.waitTicks(5);
		shot(c, "closing");
		c.waitFor(mc -> mc.gui.screen() == null && !BookMenu.reading(mc.player), 100);
		world.getServer().runOnServer(server -> {
			var player = world.getConnection().getServerPlayer();
			var renamed = new ItemStack(Izbornik.BOOK);
			renamed.set(net.minecraft.core.component.DataComponents.CUSTOM_NAME, Component.literal("Изборник исследователя из дальних северных земель"));
			player.getInventory().setItem(player.getInventory().getSelectedSlot(), renamed);
		});
		c.runOnClient(mc -> {
			mc.options.setCameraType(CameraType.THIRD_PERSON_FRONT);
			mc.gameMode.useItem(mc.player, InteractionHand.MAIN_HAND);
		});
		c.waitFor(mc -> mc.gui.screen() instanceof BookScreen b && b.selectedNode() == 7
			&& b.getMenu().memory() && b.getMenu().personality() == voice && b.getMenu().samples() == (Knowledge.CRYSTAL | Knowledge.MORION), 80);
		c.waitFor(mc -> BookMenu.reading(mc.player), 12);
		c.waitTicks(17);
		shot(c, "observer");
		c.waitFor(mc -> ((BookScreen) mc.gui.screen()).readyForInput(), 40);
		check(c.computeOnClient(mc -> ((BookScreen) mc.gui.screen()).friendSubtitle() == null),
			"Friend greets only once per connection");
		c.waitTicks(11);
		shot(c, "friend_reopen");
		clickFriend(c);
		expectFriendLine(c, "invitation");
		c.runOnClient(mc -> {
			var book = (BookScreen) mc.gui.screen();
			book.onClose();
			check(book.friendSubtitle() == null && book.friendPortrait().width() == 0 && book.friendDialogue().width() == 0,
				"closing the book immediately clears the dialogue and portrait");
		});
		c.waitFor(mc -> mc.gui.screen() == null, 30);
		c.runOnClient(mc -> {
			mc.options.setCameraType(CameraType.FIRST_PERSON);
			mc.options.guiScale().set(2);
		});
		c.waitFor(mc -> mc.getWindow().getGuiScale() == 2, 60);
		boolean hudWasHidden = c.computeOnClient(mc -> mc.gui.hud.isHidden());
		c.runOnClient(mc -> {
			if (!hudWasHidden) mc.gui.hud.toggle();
			mc.gameMode.useItem(mc.player, InteractionHand.MAIN_HAND);
		});
		try {
			c.waitForScreen(BookScreen.class);
			c.waitTicks(17);
			shot(c, "opening_sky_hidden_hud");
		} finally {
			c.runOnClient(mc -> {
				if (mc.gui.hud.isHidden() != hudWasHidden) mc.gui.hud.toggle();
			});
		}
		c.waitFor(mc -> ((BookScreen)mc.gui.screen()).readyForInput(), 50);
		check(c.computeOnClient(mc -> mc.gui.screen().getTitle().getString().endsWith("земель")), "custom title");
		checkBookLayout(c, true);
		shot(c, "long_title");
		mapNode(c, 18);
		expectEntry(c, 18, true);
		c.waitTicks(19);
		shot(c, "enlarged_study_table_article");
		clickFriend(c);
		expectFriendLine(c, "invitation");
		c.waitTicks(10);
		shot(c, "friend_wide_spread");
		c.getInput().resizeWindow(900, 720);
		checkFriendLayout(c, true);
		expectFriendLine(c, "invitation");
		expectEntry(c, 18, true);
		c.getInput().resizeWindow(640, 480);
		checkFriendLayout(c, true);
		expectFriendLine(c, "invitation");
		shot(c, "friend_tight_spread");
		c.getInput().resizeWindow(1280, 720);
		checkFriendLayout(c, false);
		expectFriendLine(c, "invitation");
		c.runOnClient(mc -> mc.options.guiScale().set(3));
		c.waitFor(mc -> mc.getWindow().getGuiScale() == 3, 60);
		expectEntry(c, 18, true);
		checkBookLayout(c, false);
		shot(c, "study_table_article_scale_3");
		c.runOnClient(mc -> mc.options.guiScale().set(2));
		c.waitFor(mc -> mc.getWindow().getGuiScale() == 2, 60);
		expectEntry(c, 18, true);
		exploreJournal(c, world);
		c.runOnClient(mc -> mc.player.closeContainer());
		c.waitFor(mc -> mc.gui.screen() == null && !BookMenu.reading(mc.player), 60);
		watchReader(c, world);
	}

	private static void watchReader(ClientGameTestContext c, TestSingleplayerContext world) {
		var reader = world.getServer().computeOnServer(server -> {
			var viewer = world.getConnection().getServerPlayer();
			viewer.getInventory().clearContent();
			var peer = TestUtil.connect(viewer.level(), viewer.position().add(0, 0, -2.6), "Scribe");
			var actor = peer.player();
			actor.setGameMode(GameType.SURVIVAL);
			actor.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
			actor.teleportTo(viewer.getX(), viewer.getY(), viewer.getZ() - 2.6);
			actor.setYRot(0);
			actor.setYHeadRot(0);
			actor.setXRot(22);
			return peer;
		});
		int id = reader.player().getId();
		try {
			c.waitFor(mc -> mc.level.getEntity(id) instanceof Player, 80);
			world.getServer().runOnServer(server -> {
				reader.player().setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Izbornik.BOOK));
				// Embedded peers have no client tick loop to drive vanilla equipment updates.
				reader.player().doTick();
			});
			c.waitFor(mc -> mc.level.getEntity(id) instanceof Player other && other.getOffhandItem().is(Izbornik.BOOK)
				&& !BookMenu.reading(other), 80);
			c.runOnClient(mc -> {
				mc.gui.hud.getChat().clearMessages(false);
				mc.player.setYRot(180);
				mc.player.setXRot(11);
			});
			world.getServer().runOnServer(server -> {
				var actor = reader.player();
				Izbornik.BOOK.use(actor.level(), actor, InteractionHand.OFF_HAND);
			});
			c.waitFor(mc -> mc.level.getEntity(id) instanceof Player other && BookMenu.reading(other)
				&& !BookMenu.reading(mc.player) && mc.gui.screen() == null, 80);
			c.waitTicks(28);
			shot(c, "remote_reading");
			// Stand above and to the side of the reader to see the inside of both pages.
			var frontView = world.getServer().computeOnServer(server -> {
				var viewer = world.getConnection().getServerPlayer();
				var origin = viewer.position();
				var actor = reader.player();
				var step = BlockPos.containing(actor.getX() + 1.65, actor.getY(), actor.getZ() - .65);
				viewer.level().setBlockAndUpdate(step, net.minecraft.world.level.block.Blocks.STONE.defaultBlockState());
				viewer.teleportTo(actor.getX() + 1.65, step.getY() + 1, actor.getZ() - .65);
				return origin;
			});
			c.waitFor(mc -> mc.player.getY() > frontView.y() + .8, 40);
			c.runOnClient(mc -> {
				mc.player.setYRot(54);
				mc.player.setXRot(39);
			});
			c.waitTicks(8);
			shot(c, "remote_reading_pages");
			world.getServer().runOnServer(server ->
				world.getConnection().getServerPlayer().teleportTo(frontView.x(), frontView.y(), frontView.z()));
			c.waitFor(mc -> Math.abs(mc.player.getY() - frontView.y()) < .1, 40);
			c.runOnClient(mc -> {
				mc.player.setYRot(180);
				mc.player.setXRot(11);
			});
			world.getServer().runOnServer(server -> {
				var actor = reader.player();
				check(actor.containerMenu.clickMenuButton(actor, BookMenu.BEGIN_CLOSE), "begin remote close");
			});
			c.waitFor(mc -> mc.level.getEntity(id) instanceof Player other && !BookMenu.reading(other), 12);
			c.waitTicks(15);
			shot(c, "remote_closed");
			world.getServer().runOnServer(server -> {
				var actor = reader.player();
				actor.closeContainer();
				Izbornik.BOOK.use(actor.level(), actor, InteractionHand.OFF_HAND);
			});
			c.waitFor(mc -> mc.level.getEntity(id) instanceof Player other && BookMenu.reading(other), 40);
			world.getServer().runOnServer(server -> reader.player().closeContainer());
			c.waitFor(mc -> mc.level.getEntity(id) instanceof Player other && !BookMenu.reading(other), 40);
		} finally {
			world.getServer().runOnServer(server -> reader.leave());
		}
	}

	private static void hoverBook(ClientGameTestContext c, int x, int y) {
		double[] pos = c.computeOnClient(mc -> {
			var b = (BookScreen)mc.gui.screen();
			var w = mc.getWindow();
			return new double[] {
				b.screenX(x) * w.getScreenWidth() / w.getGuiScaledWidth(),
				b.screenY(y) * w.getScreenHeight() / w.getGuiScaledHeight()
			};
		});
		c.getInput().setCursorPos(pos[0], pos[1]);
		c.waitTicks(3);
	}

	private static int[] nodePosition(ClientGameTestContext c, int id) {
		return c.computeOnClient(mc -> {
			var b = (BookScreen)mc.gui.screen();
			return new int[]{b.nodeX(id), b.nodeY(id)};
		});
	}

	private static void hoverNode(ClientGameTestContext c, int id) {
		int[] pos = nodePosition(c, id);
		hoverBook(c, pos[0], pos[1]);
	}

	private static void mapNode(ClientGameTestContext c, int id) {
		int[] pos = nodePosition(c, id);
		check(pos[0] >= 47 && pos[0] < 380 && pos[1] >= 40 && pos[1] < 204, "node on camera " + id);
		bookClick(c, pos[0], pos[1]);
	}

	private static void openFromMap(ClientGameTestContext c, int target) {
		openFromMap(c, target, null);
	}

	private static void openFromMap(ClientGameTestContext c, int target, String capture) {
		bookClick(c, 28, 28);
		bookClick(c, 47, 220);
		mapNode(c, target);
		expectEntry(c, target, false);
		c.getInput().pressKey(InputConstants.KEY_RETURN);
		if (capture != null) {
			c.waitTicks(5);
			shot(c, capture + "_front");
			c.waitTicks(5);
			shot(c, capture + "_back");
			check(c.computeOnClient(mc -> mc.gui.screen() instanceof BookScreen b
				&& b.showingArticle() && b.selectedNode() == target && !b.readyForInput()), "turn in progress " + target);
			c.waitTicks(4);
			shot(c, capture + "_landing");
		}
		expectEntry(c, target, true);
		if (capture != null) shot(c, capture + "_open");
	}

	private static void exploreJournal(ClientGameTestContext c, TestSingleplayerContext world) {
		bookClick(c, 28, 28);
		bookClick(c, 47, 220);
		shot(c, "overview");
		mapNode(c, 6);
		expectEntry(c, 6, false);
		shot(c, "craft_chart");
		mapNode(c, 6);
		expectEntry(c, 6, true);
		shot(c, "workbench_pattern");
		check(!clickBook(c, 39, 155), "old related icon position has no action");
		expectEntry(c, 6, true);
		openFromMap(c, 7);
		shot(c, "magic_grid");
		openFromMap(c, 9, "veladium");
		openFromMap(c, 10);
		shot(c, "crucible_recipe");
		openFromMap(c, 50);
		shot(c, "pedestal_grid");
		check(c.computeOnClient(mc -> {
			var diagrams = Journal.get(50).diagrams();
			var small = (Diagram.Crucible) diagrams.get(1);
			var large = (Diagram.Crucible) diagrams.get(2);
			return small.layout().pedestals().size() == 4 && small.offerings().size() == 2 && small.layout().corners().isEmpty()
				&& large.layout().pedestals().size() == 12 && large.offerings().size() == 2 && large.layout().corners().size() == 4
				&& small.center().choices().size() == 5 && small.etherCost() == 8 && large.minimumReserve() == 20;
		}), "the layout schemes show two occupied positions, different empty positions, corners and Ether requirements");
		bookClick(c, 324, 209);
		c.waitTicks(20);
		check(c.computeOnClient(mc -> ((BookScreen) mc.gui.screen()).displayedDiagram() instanceof Diagram.Crucible scheme
			&& scheme.layout() == CrucibleLayout.SMALL), "the small crucible diagram is open");
		shot(c, "crucible_small_layout");
		bookClick(c, 324, 209);
		c.waitTicks(20);
		check(c.computeOnClient(mc -> ((BookScreen) mc.gui.screen()).displayedDiagram() instanceof Diagram.Crucible scheme
			&& scheme.layout() == CrucibleLayout.LARGE && scheme.center().choices().size() == 5
			&& scheme.result().choices().contains(VeldarItems.CRUCIBLE_STABILIZER)), "the large Svetets stabilizer recipe is open");
		shotUnobstructed(c, "crucible_large_layout");
		c.runOnClient(mc -> mc.options.guiScale().set(3));
		c.waitFor(mc -> mc.getWindow().getGuiScale() == 3, 60);
		shotUnobstructed(c, "crucible_large_layout_scale_3");
		bookClick(c, 324, 209);
		expectEntry(c, 50, true);
		shotUnobstructed(c, "crucible_large_notes");
		openCrucibleDiagram(c, "repair");
		check(c.computeOnClient(mc -> {
			if (!(((BookScreen) mc.gui.screen()).displayedDiagram() instanceof Diagram.Crucible scheme)) return false;
			var offerings = scheme.offerings().values();
			return scheme.layout() == CrucibleLayout.LARGE && scheme.etherCost() == 8 && scheme.minimumReserve() == 0
				&& scheme.center().choices().contains(VeldarItems.SNAKE_TONGUE) && offerings.size() == 2
				&& offerings.stream().allMatch(cell -> cell.count() == 1)
				&& offerings.stream().anyMatch(cell -> cell.choices().contains(VeldarItems.VELADIUM_INGOT))
				&& offerings.stream().anyMatch(cell -> cell.choices().contains(Items.DIAMOND));
		}), "the repair diagram shows both unit offerings, the large ring and eight ether");
		shotUnobstructed(c, "crucible_repair_layout");
		openCrucibleDiagram(c, "ward");
		check(c.computeOnClient(mc -> ((BookScreen) mc.gui.screen()).displayedDiagram() instanceof Diagram.Crucible scheme
			&& scheme.layout() == CrucibleLayout.LARGE && scheme.center().choices().contains(VeldarItems.VELADIUM_BLOCK)
			&& scheme.result().choices().contains(VeldarItems.WARD) && scheme.offerings().size() == 9
			&& scheme.etherCost() == 12 && scheme.minimumReserve() == 30
			&& scheme.offerings().values().stream().allMatch(cell -> cell.count() == 1)
			&& scheme.offerings().values().stream().filter(cell -> cell.choices().contains(VeldarItems.CUT_ROCK_CRYSTAL)).count() == 4
			&& scheme.offerings().values().stream().filter(cell -> cell.choices().contains(VeldarItems.VELADIUM_INGOT)).count() == 4
			&& scheme.offerings().values().stream().anyMatch(cell -> cell.choices().contains(VeldarItems.TEAR))),
			"the large Ward rite shows all nine offerings, 12 Ether and a reserve of 30");
		shotUnobstructed(c, "crucible_ward_layout");
		c.runOnClient(mc -> mc.options.guiScale().set(2));
		c.waitFor(mc -> mc.getWindow().getGuiScale() == 2, 60);
		openFromMap(c, 51);
		shot(c, "locked_rite");
		world.getServer().runOnServer(server -> Knowledge.study(world.getConnection().getServerPlayer(), Knowledge.CRUCIBLE));
		c.waitFor(mc -> (((BookScreen) mc.gui.screen()).getMenu().samples() & Knowledge.CRUCIBLE) != 0, 60);
		c.waitTicks(3);
		shot(c, "rite");
		bookClick(c, 324, 209);
		c.waitTicks(20);
		shot(c, "rite_next");
		openFromMap(c, 74);
		hoverBook(c, 255, 145);
		shot(c, "small_rite");
		bookClick(c, 133, 195);
		check(c.computeOnClient(mc -> ((BookScreen)mc.gui.screen()).selectedVariant() == 75), "second small rite");
		shot(c, "small_rite_single");
		openFromMap(c, 60);
		check(c.computeOnClient(mc -> {
			var masters = Journal.variants(60);
			return masters.size() == 10 && masters.stream().allMatch(entry -> {
				var second = (Diagram.Crucible) entry.diagrams().getFirst();
				var third = (Diagram.Crucible) entry.diagrams().get(1);
				return second.layout() == CrucibleLayout.LARGE && third.layout() == CrucibleLayout.LARGE
					&& java.util.stream.Stream.of(second, third).allMatch(diagram ->
						diagram.offerings().size() < 12
						&& CrucibleLayout.LARGE.pedestals().containsAll(diagram.offerings().keySet())
						&& diagram.offerings().values().stream().allMatch(cell -> cell.count() == 1))
					&& second.offerings().values().stream().filter(cell -> cell.choices().contains(VeldarItems.RISEN_ASH)).count() == 2
					&& second.center().choices().contains(entry.icon()) && third.center().choices().contains(entry.icon())
					&& second.etherCost() == 12 && second.minimumReserve() == 30
					&& third.etherCost() == 30 && third.minimumReserve() == 60
					&& third.offerings().values().stream().anyMatch(cell -> cell.count() == 1 && cell.choices().contains(VeldarItems.TEAR))
					&& third.notes().stream().anyMatch(note -> note.getString().contains("Складень"));
			});
		}), "all twenty promotion pages show the large layout, fixed requirements, and the Folder source of the Tear");
		c.runOnClient(mc -> mc.options.guiScale().set(3));
		c.waitFor(mc -> mc.getWindow().getGuiScale() == 3, 60);
		check(c.computeOnClient(mc -> ((BookScreen) mc.gui.screen()).displayedDiagram() instanceof Diagram.Crucible scheme
			&& scheme.layout() == CrucibleLayout.LARGE && scheme.etherCost() == 12), "the first promotion page opens with its large layout");
		shotUnobstructed(c, "iron_heart_stage_two");
		c.runOnClient(mc -> mc.options.guiScale().set(2));
		c.waitFor(mc -> mc.getWindow().getGuiScale() == 2, 60);
		shotUnobstructed(c, "iron_heart_stage_two_scale_2");
		openCrucibleDiagram(c, 60, 30, 0);
		shotUnobstructed(c, "iron_heart_stage_three_scale_2");
		c.runOnClient(mc -> mc.options.guiScale().set(3));
		c.waitFor(mc -> mc.getWindow().getGuiScale() == 3, 60);
		shotUnobstructed(c, "iron_heart_stage_three_scale_3");
		c.runOnClient(mc -> mc.options.guiScale().set(2));
		c.waitFor(mc -> mc.getWindow().getGuiScale() == 2, 60);
		bookClick(c, 133, 195);
		check(c.computeOnClient(mc -> ((BookScreen)mc.gui.screen()).selectedVariant() == 61), "master variant");
		shot(c, "master");
		openCrucibleDiagram(c, 61, 30, 0);
		shotUnobstructed(c, "master_stage_three");
		openCrucibleDiagram(c, 61, 0, 20);
		check(c.computeOnClient(mc -> ((BookScreen) mc.gui.screen()).displayedDiagram() instanceof Diagram.Crucible scheme
			&& scheme.offerings().size() == 11 && scheme.offerings().values().stream().allMatch(cell -> cell.count() == 1)),
			"the second honing page shows eleven physical offerings");
		shotUnobstructed(c, "master_second_tuning");
		c.runOnClient(mc -> mc.options.guiScale().set(3));
		c.waitFor(mc -> mc.getWindow().getGuiScale() == 3, 60);
		shotUnobstructed(c, "master_second_tuning_scale_3");
		c.runOnClient(mc -> mc.options.guiScale().set(2));
		c.waitFor(mc -> mc.getWindow().getGuiScale() == 2, 60);
		bookClick(c, 65, 195);
		check(c.computeOnClient(mc -> ((BookScreen)mc.gui.screen()).selectedVariant() == 60), "previous master variant");
		openFromMap(c, 70);
		bookClick(c, 133, 195);
		check(c.computeOnClient(mc -> ((BookScreen)mc.gui.screen()).selectedVariant() == 71), "tuning variant");
		shot(c, "tuning");
		openFromMap(c, 60);
		openFromMap(c, 76);
		check(c.computeOnClient(mc -> {
			var pages = Journal.variants(76);
			return pages.size() == 8
				&& pages.getFirst().lines().stream().anyMatch(line -> line.getString().contains("25%"))
				&& pages.getLast().lines().stream().anyMatch(line -> line.getString().contains("хрусталя"));
		}), "all eight III recipes include a localized ether price and selector");
		for (int i = 1; i < 8; i++) bookClick(c, 133, 195);
		check(c.computeOnClient(mc -> ((BookScreen)mc.gui.screen()).selectedVariant() == 83), "last addition variant");
		shotUnobstructed(c, "stage_three_addition");
		c.runOnClient(mc -> mc.options.guiScale().set(3));
		c.waitFor(mc -> mc.getWindow().getGuiScale() == 3, 60);
		shotUnobstructed(c, "stage_three_addition_scale_3");
		c.runOnClient(mc -> mc.options.guiScale().set(2));
		c.waitFor(mc -> mc.getWindow().getGuiScale() == 2, 60);
		openFromMap(c, 60);
		bookClick(c, 355, 29);
		c.waitFor(mc -> ((BookScreen) mc.gui.screen()).getMenu().bookmark() == 60, 60);
		bookClick(c, 28, 28);
		bookClick(c, 28, 148);
		expectEntry(c, 50, false);
		shot(c, "rites_map");
		world.getServer().runOnServer(server -> Knowledge.study(world.getConnection().getServerPlayer(),
			Knowledge.MORION | Knowledge.AMBER | Knowledge.JACINTH));
		c.waitFor(mc -> Integer.bitCount(((BookScreen)mc.gui.screen()).getMenu().samples() & Knowledge.CUTTING) == 4, 60);
		c.runOnClient(mc -> mc.options.guiScale().set(3));
		c.waitFor(mc -> mc.getWindow().getGuiScale() == 3, 60);
		bookClick(c, 28, 53);
		expectEntry(c, 25, false);
		shot(c, "crystals_four");
		hoverNode(c, 25);
		shot(c, "cutting_hover");
		c.getInput().setCursorPos(10, 10);
		c.waitTicks(2);
		mapNode(c, 25);
		expectEntry(c, 25, true);
		shot(c, "missing");
		openFromMap(c, 15);
		shot(c, "serpentine_source");
		openFromMap(c, 25);
		world.getServer().runOnServer(server -> Knowledge.study(world.getConnection().getServerPlayer(), Knowledge.SERPENTINE));
		c.waitFor(mc -> Knowledge.canCut(((BookScreen)mc.gui.screen()).getMenu().samples()), 60);
		c.waitTicks(3);
		for (int i = 0; i < 5; i++) {
			if (i > 0) bookClick(c, 133, 195);
			int variant = c.computeOnClient(mc -> ((BookScreen)mc.gui.screen()).selectedVariant());
			check(variant == 25 + i, "cutting variant " + i);
			shot(c, "cut_" + i);
		}
		openFromMap(c, 36);
		shot(c, "charging");
		openFromMap(c, 35, "reverse");
		shot(c, "charger");
		bookClick(c, 324, 209);
		c.waitTicks(20);
		shot(c, "charger_alternate");
		openFromMap(c, 36);
		openFromMap(c, 25);
		bookClick(c, 28, 28);
		bookClick(c, 28, 53);
		expectEntry(c, 25, false);
		shot(c, "crystals");
		bookClick(c, 47, 220);
		shot(c, "tree");
		bookClick(c, 28, 179);
		expectEntry(c, 110, false);
		mapNode(c, 112);
		expectEntry(c, 112, true);
		shot(c, "sensitive");
		check(c.computeOnClient(mc -> !((BookScreen) mc.gui.screen()).getMenu().sensitive()), "sign alone is not a meeting");
		world.getServer().runOnServer(server -> Knowledge.observeSensitive(world.getConnection().getServerPlayer()));
		c.waitFor(mc -> ((BookScreen) mc.gui.screen()).getMenu().sensitive(), 60);
		c.waitTicks(2);
		bookClick(c, 28, 28);
		mapNode(c, 114);
		expectEntry(c, 114, true);
		openFromMap(c, 112);
		openFromMap(c, 4);
		c.runOnClient(mc -> mc.gui.screen().onClose());
		c.waitFor(mc -> mc.gui.screen() == null, 50);
		c.runOnClient(mc -> mc.gameMode.useItem(mc.player, InteractionHand.MAIN_HAND));
		c.waitForScreen(BookScreen.class);
		expectEntry(c, 60, false);
		c.getInput().pressKey(InputConstants.KEY_RETURN);
		expectEntry(c, 60, true);
	}

	private static void expectEntry(ClientGameTestContext c, int node, boolean article) {
		c.waitFor(mc -> mc.gui.screen() instanceof BookScreen b && b.selectedNode() == node
			&& b.showingArticle() == article && b.readyForInput(), 70);
		c.waitTicks(2);
	}

	private static void expectFriendLine(ClientGameTestContext c, String key) {
		var expected = Component.translatable("menu.veldar.izbornik.friend." + key);
		c.waitFor(mc -> expected.equals(((BookScreen) mc.gui.screen()).friendSubtitle()), 8);
		check(c.computeOnClient(mc -> {
			var book = (BookScreen) mc.gui.screen();
			var frame = book.friendPortrait();
			var dialogue = book.friendDialogue();
			var rows = mc.font.split(expected, dialogue.width() - 12);
			var name = Component.translatable("menu.veldar.izbornik.friend.name");
			return dialogue.left() > book.screenX(390) && dialogue.right() <= book.width - 2
				&& dialogue.top() > frame.bottom() && dialogue.bottom() <= book.height - 2
				&& dialogue.left() + dialogue.right() == frame.left() + frame.right()
				&& dialogue.height() == 16 + (1 + rows.size()) * mc.font.lineHeight
				&& mc.font.width(name) <= dialogue.width() - 12
				&& rows.stream().allMatch(row -> mc.font.width(row) <= dialogue.width() - 12);
		}), "localized Friend dialogue fits beside the spread: " + key);
	}

	private static void clickFriend(ClientGameTestContext c) {
		c.runOnClient(mc -> {
			var book = (BookScreen) mc.gui.screen();
			var frame = book.friendPortrait();
			var event = new MouseButtonEvent(frame.left() + frame.width() / 2, frame.top() + frame.height() / 2,
				new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, 0));
			check(book.mouseClicked(event, false), "clicked Friend");
			book.mouseReleased(event);
		});
	}

	private static void checkFriendLayout(ClientGameTestContext c, boolean compact) {
		check(c.computeOnClient(mc -> {
			var book = (BookScreen) mc.gui.screen();
			var frame = book.friendPortrait();
			int frameInset = compact ? 8 : 0;
			float bookWidth = book.screenX(390) - book.screenX(0);
			return frame.width() == (compact ? 44 : 80) && frame.width() == frame.height()
				&& frame.top() == book.screenY(0) && frame.top() >= 0 && frame.bottom() <= book.height
				&& frame.left() - frameInset > book.screenX(390)
				&& Math.abs(book.screenX(0) - (book.width - frame.right() - frameInset)) <= 1
				&& (compact ? bookWidth <= 390 * 1.15f : bookWidth > 390 * 1.15f);
		}), compact ? "compact portrait fits to the right of the spread" : "enlarged spread and portrait are centered together");
	}

	private static void checkBookLayout(ClientGameTestContext c, boolean enlarged) {
		check(c.computeOnClient(mc -> {
			var book = (BookScreen) mc.gui.screen();
			float width = book.screenX(390) - book.screenX(0);
			return book.screenX(0) >= 0 && book.screenX(390) <= book.width
				&& book.screenY(0) >= 0 && book.screenY(240) <= book.height
				&& (!enlarged || width > 390);
		}), enlarged ? "enlarged book fits at GUI scale 2" : "book fits at GUI scale 3");
	}

	private static void bookClick(ClientGameTestContext c, int x, int y) {
		check(clickBook(c, x, y), "book click " + x + ", " + y);
	}

	private static boolean clickBook(ClientGameTestContext c, int x, int y) {
		return c.computeOnClient(mc -> {
			var screen = (BookScreen) mc.gui.screen();
			var event = new MouseButtonEvent(screen.screenX(x + .5f), screen.screenY(y + .5f),
				new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, 0));
			boolean handled = screen.mouseClicked(event, false);
			screen.mouseReleased(event);
			return handled;
		});
	}

	private static void use(ClientGameTestContext c, BlockPos pos) {
		c.runOnClient(mc -> mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND,
			new BlockHitResult(Vec3.atBottomCenterOf(pos).add(0, .7, -.48), Direction.NORTH, pos, false)));
	}

	private static void click(ClientGameTestContext c, int w, int h, int x, int y) {
		c.runOnClient(mc -> {
			var screen = mc.gui.screen();
			var click = new MouseButtonEvent((screen.width-w)/2+x, (screen.height-h)/2+y, new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, 0));
			check(screen.mouseClicked(click, false), "clicked " + x + ", " + y);
			screen.mouseReleased(click);
		});
	}

	private static void openCrucibleDiagram(ClientGameTestContext c, String key) {
		var title = Component.translatable("veldar.izbornik.rite.diagram." + key);
		for (int page = 0; page < 6; page++) {
			if (c.computeOnClient(mc -> {
				var diagram = ((BookScreen) mc.gui.screen()).displayedDiagram();
				return diagram != null && title.equals(diagram.title());
			})) return;
			bookClick(c, 324, 209);
			expectEntry(c, 50, true);
		}
		throw new AssertionError("Crucible diagram missing: " + key);
	}

	private static void openCrucibleDiagram(ClientGameTestContext c, int variant, int etherCost, int manaPercent) {
		expectEntry(c, 60, true);
		for (int attempt = 0; attempt < 8; attempt++) {
			if (c.computeOnClient(mc -> mc.gui.screen() instanceof BookScreen screen
					&& screen.selectedVariant() == variant
					&& screen.displayedDiagram() instanceof Diagram.Crucible scheme
					&& scheme.layout() == CrucibleLayout.LARGE
					&& scheme.etherCost() == etherCost && scheme.manaPercent() == manaPercent)) return;
			bookClick(c, 324, 209);
			expectEntry(c, 60, true);
		}
		throw new AssertionError("Crucible diagram missing on variant " + variant
			+ " for " + etherCost + " Ether and " + manaPercent + "% reserve");
	}

	private static void shotUnobstructed(ClientGameTestContext c, String name) {
		hoverBook(c, 5, 230);
		shot(c, name);
	}

	private static void shot(ClientGameTestContext c, String name) {
		c.runOnClient(mc -> mc.gui.toastManager().clear());
		check(Files.isRegularFile(c.takeScreenshot("izbornik_" + name)), name);
	}

	private static void check(boolean ok, String what) {
		if (!ok) throw new AssertionError(what);
	}
}
