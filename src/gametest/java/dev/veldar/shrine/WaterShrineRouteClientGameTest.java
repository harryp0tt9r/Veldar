package dev.veldar.shrine;

import java.util.List;
import java.util.Set;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.client.gametest.v1.world.TestWorldSave;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import net.minecraft.world.phys.Vec3;

@SuppressWarnings("UnstableApiUsage")
public final class WaterShrineRouteClientGameTest implements FabricClientGameTest {
	private static final List<Site> SITES = List.of(
		new Site(ShrineMasters.SNAKE_TONGUE, new BlockPos(1760, 22, -1121), Rotation.COUNTERCLOCKWISE_90),
		new Site(ShrineMasters.LODESTAR, new BlockPos(-1184, 21, -4960), Rotation.NONE));

	private static final BlockPos ENTRANCE = new BlockPos(62, 45, 2);
	private static final BlockPos ARENA = new BlockPos(93, 34, 77);
	private static final BlockPos STARTER = new BlockPos(93, 33, 79);
	private static final BlockPos LEVER = new BlockPos(95, 35, 86);
	private static final BlockPos PORT = new BlockPos(83, 32, 86);
	private static final BlockPos REWARD = new BlockPos(93, 4, 230);
	private static final List<BlockPos> GALLERY = List.of(
		new BlockPos(93, 34, 92), new BlockPos(93, 26, 100), new BlockPos(93, 26, 104),
		new BlockPos(101, 26, 104), new BlockPos(101, 26, 120), new BlockPos(94, 26, 120),
		new BlockPos(94, 26, 149), new BlockPos(94, 15, 162), new BlockPos(94, 4, 174),
		new BlockPos(93, 4, 185), new BlockPos(85, 4, 186), new BlockPos(85, 4, 187),
		new BlockPos(84, 4, 188), new BlockPos(84, 4, 197), new BlockPos(82, 4, 197),
		new BlockPos(82, 4, 213), new BlockPos(85, 4, 213), new BlockPos(85, 4, 215),
		new BlockPos(86, 4, 215), new BlockPos(86, 4, 222), new BlockPos(92, 4, 222),
		new BlockPos(92, 4, 228), new BlockPos(93, 4, 228));

	@Override
	public void runTest(ClientGameTestContext context) {
		for (Site site : SITES) visit(context, site);
	}

	private static void visit(ClientGameTestContext context, Site site) {
		TestWorldSave save;
		try (var world = context.worldBuilder().adjustSettings(settings -> {
			settings.setName("Veldar 0.9.8 — " + site.name());
			settings.setSeed("716403");
			settings.setWorldType(settings.getNormalPresetList().stream()
				.filter(entry -> entry.preset() != null && entry.preset().is(WorldPresets.NORMAL)).findFirst().orElseThrow());
			settings.setGenerateStructures(true);
			settings.setDifficulty(Difficulty.NORMAL);
			settings.setGameMode(WorldCreationUiState.SelectedGameMode.SURVIVAL);
		}).create()) {
			world.getConnection().waitForChunksDownload();
			world.getServer().runOnServer(server -> setup(world.getConnection().getServerPlayer(), site));
			world.getConnection().waitForChunksRender();
			save = world.getWorldSave();
		}
		DryWindClientGameTest.export(save, site.exportName());

		try (var world = save.open()) {
			world.getConnection().waitForChunksRender();
			context.getInput().lookAt(site.world(ENTRANCE.south(6)));
			context.takeScreenshot(site.frame("entrance"));
			world.getServer().runOnServer(server -> move(world.getConnection().getServerPlayer(), site, ARENA.south(5)));
			captureWindup(context, site, false, "arena");
			world.getServer().runOnServer(server -> {
				var boss = boss(world.getConnection().getServerPlayer(), site);
				boss.setHealth(boss.getMaxHealth() / 2);
			});
			captureWindup(context, site, true, "phase2");
			defeat(context, world, site);
			DryWindClientGameTest.walk(context, List.of(site.world(ARENA.south(8)), site.world(ARENA.south(9))));
			DryWindClientGameTest.useBlock(context, site.world(LEVER));
			context.waitFor(mc -> mc.level.getBlockState(site.world(PORT)).is(Blocks.REDSTONE_BLOCK), 100);
			context.waitTicks(45);
			context.getInput().lookAt(site.world(ARENA.south(15)));
			context.takeScreenshot(site.frame("shutter"));
			DryWindClientGameTest.walk(context, GALLERY.stream().map(site::world).toList());
			collect(context, site);
		}

		try (var world = save.open()) {
			world.getConnection().waitForChunksDownload();
			world.getServer().runOnServer(server -> {
				var player = world.getConnection().getServerPlayer();
				require(ShrineTrials.completed(player.level(), site.world(STARTER)), "victory survives restart at " + site.name());
				var chest = (ChestBlockEntity) player.level().getBlockEntity(site.world(REWARD));
				require(chest != null && chest.isEmpty(), "looted natural chest stays empty");
				ShrineTrials.open(player, chest);
				require(chest.isEmpty(), "opening the natural chest after restart supplies no duplicate");
				move(player, site, ARENA.south(5));
			});
			context.waitTicks(60);
			require(context.computeOnClient(mc -> spirit(mc.level.entitiesForRendering(), site) == null), "the spirit stays defeated");
		}
	}

	private static void setup(ServerPlayer player, Site site) {
		var level = player.level();
		level.getGameRules().set(GameRules.SPAWN_MOBS, false, level.getServer());
		level.getGameRules().set(GameRules.RESPAWN_RADIUS, 0, level.getServer());
		level.getGameRules().set(GameRules.ADVANCE_TIME, false, level.getServer());
		DryWindClientGameTest.equip(player);
		var entrance = site.world(ENTRANCE);
		level.getServer().getCommands().performPrefixedCommand(level.getServer().createCommandSourceStack(),
			"setworldspawn " + entrance.getX() + " " + entrance.getY() + " " + entrance.getZ() + " " + site.yaw() + " 0");
		move(player, site, ENTRANCE);
		require(!level.getBlockState(site.world(STARTER)).is(ShrineTrials.STARTER), "the natural encounter has no trial button");
		require(level.getBlockState(site.world(REWARD)).is(Blocks.CHEST), "the seed contains the natural reward chest");
		require(ShrineMasters.select(level, site.world(STARTER), site.world(ARENA)) == site.master(), "the seed chooses " + site.name());
	}

	private static void captureWindup(ClientGameTestContext context, Site site, boolean second, String frame) {
		context.waitFor(mc -> {
			var boss = spirit(mc.level.entitiesForRendering(), site);
			return boss != null && boss.phase() == DryWindSpirit.Phase.WINDUP && boss.secondPhase() == second;
		}, 180);
		var position = context.computeOnClient(mc -> spirit(mc.level.entitiesForRendering(), site).blockPosition());
		context.getInput().lookAt(position.above());
		context.waitTicks(12);
		context.takeScreenshot(site.frame(frame));
	}

	private static DryWindSpirit boss(ServerPlayer player, Site site) {
		var spirits = player.level().getEntities(DryWindSpirit.TYPE,
			spirit -> spirit.isAlive() && spirit.masterId().equals(site.master().id()));
		require(spirits.size() == 1, "one active spirit in the natural arena for " + site.name());
		return spirits.getFirst();
	}

	private static void defeat(ClientGameTestContext context, TestSingleplayerContext world, Site site) {
		// Isolate the route check from combat balance. The client stand and server combat tests exercise attacks.
		world.getServer().runOnServer(server -> {
			var player = world.getConnection().getServerPlayer();
			var boss = boss(player, site);
			require(boss.hurtServer(player.level(), player.level().damageSources().playerAttack(player), boss.getMaxHealth() * 4),
				"the survival player can defeat the naturally selected boss");
		});
		context.waitFor(mc -> spirit(mc.level.entitiesForRendering(), site) == null, 80);
	}

	private static void collect(ClientGameTestContext context, Site site) {
		context.getInput().lookAt(site.world(REWARD));
		context.takeScreenshot(site.frame("gallery"));
		DryWindClientGameTest.useBlock(context, site.world(REWARD));
		context.waitFor(mc -> mc.gui.screen() instanceof ContainerScreen, 60);
		var rewardSlot = context.computeOnClient(mc -> {
			var screen = (ContainerScreen) mc.gui.screen();
			var contents = screen.getMenu().slots.stream().limit(27).filter(slot -> slot.hasItem()).toList();
			require(contents.size() == 1, "the natural chest contains exactly one stack");
			var slot = contents.getFirst();
			require(slot.getItem().getCount() == 1 && matches(slot.getItem(), site),
				"the natural chest contains one imprint of " + site.name());
			return slot.index;
		});
		context.takeScreenshot(site.frame("imprint"));
		context.runOnClient(mc -> {
			var menu = ((ContainerScreen) mc.gui.screen()).getMenu();
			mc.gameMode.handleContainerInput(menu.containerId, rewardSlot, 0, ContainerInput.QUICK_MOVE, mc.player);
		});
		context.waitFor(mc -> mc.player.getInventory().contains(stack -> matches(stack, site)), 60);
		context.getInput().pressKey(options -> options.keyInventory);
	}

	private static boolean matches(ItemStack stack, Site site) {
		return stack.is(MasterImprint.ITEM) && site.master().id().equals(stack.get(MasterImprint.MASTER));
	}

	private static void move(ServerPlayer player, Site site, BlockPos local) {
		var dest = Vec3.atBottomCenterOf(site.world(local));
		player.teleportTo(player.level(), dest.x, dest.y, dest.z, Set.of(), site.yaw(), 0, true);
	}

	private static DryWindSpirit spirit(Iterable<? extends net.minecraft.world.entity.Entity> entities, Site site) {
		for (var entity : entities) {
			if (entity instanceof DryWindSpirit spirit && spirit.isAlive() && spirit.masterId().equals(site.master().id())) return spirit;
		}
		return null;
	}

	private static void require(boolean condition, String reason) {
		if (!condition) throw new AssertionError(reason);
	}

	private record Site(ShrineMasters master, BlockPos origin, Rotation rotation) {
		BlockPos world(BlockPos local) {
			return origin.offset(StructureTemplate.transform(local, Mirror.NONE, rotation, BlockPos.ZERO));
		}

		float yaw() {
			return rotation == Rotation.NONE ? 0 : -90;
		}

		String name() {
			return master == ShrineMasters.SNAKE_TONGUE ? "Змееуст" : "Путеводная Звезда";
		}

		String exportName() {
			return master == ShrineMasters.SNAKE_TONGUE ? "Veldar-098-Snake-Tongue" : "Veldar-098-Lodestar";
		}

		String frame(String purpose) {
			return "098_natural_" + master.id().getPath() + "_" + purpose;
		}
	}
}
