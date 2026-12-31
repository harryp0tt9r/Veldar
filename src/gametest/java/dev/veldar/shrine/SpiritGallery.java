package dev.veldar.shrine;

import java.util.List;
import java.util.Set;

import dev.veldar.Veldar;
import dev.veldar.master.MasterDef;
import dev.veldar.master.Masters;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.world.TestWorldSave;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.SignBlockEntity;
import net.minecraft.world.level.block.entity.SignText;
import net.minecraft.world.level.block.entity.SignTextSlot;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.EntityHitResult;

@SuppressWarnings("UnstableApiUsage")
public final class SpiritGallery implements FabricClientGameTest {
	private static final List<Booth> BOOTHS = List.of(
		new Booth("dry_wind", "Арена", Blocks.RED_SANDSTONE),
		new Booth("windfall", "Арена", Blocks.MOSSY_STONE_BRICKS),
		new Booth("storm_petrel", "Арена", Blocks.CALCITE),
		new Booth("iron_heart", "Башня", Blocks.POLISHED_DEEPSLATE),
		new Booth("starfall", "Башня", Blocks.POLISHED_BLACKSTONE_BRICKS),
		new Booth("great_serpent", "Пещера", Blocks.DEEPSLATE_TILES),
		new Booth("earth_rumble", "Пещера", Blocks.POLISHED_TUFF),
		new Booth("night_hag", "Пещера", Blocks.MUD_BRICKS),
		new Booth("snake_tongue", "Водное", Blocks.DARK_PRISMARINE),
		new Booth("lodestar", "Водное", Blocks.PRISMARINE_BRICKS)
	);

	@Override
	public void runTest(ClientGameTestContext context) {
		context.runOnClient(mc -> dev.veldar.client.SpiritModelCheck.verify());
		TestWorldSave save;
		int y;
		try (var world = context.worldBuilder().adjustSettings(settings -> {
			settings.setName("Veldar 0.9.3 — Стенд духов");
			settings.setDifficulty(Difficulty.NORMAL);
			settings.setGameMode(WorldCreationUiState.SelectedGameMode.SURVIVAL);
			settings.setAllowCommands(true);
		}).create()) {
			world.getConnection().waitForChunksDownload();
			y = world.getServer().computeOnServer(server -> setup(world.getConnection().getServerPlayer()));
			save = world.getWorldSave();
		}
		DryWindClientGameTest.export(save, "Veldar-093-Spirit-Gallery");
		try (var world = save.open()) {
			world.getConnection().waitForChunksDownload();
			context.getInput().pressKey(options -> options.keyToggleGui);
			for (int index = 0; index < BOOTHS.size(); index++) {
				Booth booth = BOOTHS.get(index);
				BlockPos center = center(index, y);
				int row = row(index);
				world.getServer().runOnServer(server -> {
					ServerPlayer player = world.getConnection().getServerPlayer();
					player.setGameMode(GameType.SURVIVAL);
					move(player, center.offset(0, 0, -12 * row), row > 0 ? 0 : 180);
				});
				world.getConnection().waitForChunksRender();
				context.waitFor(mc -> {
					for (var entity : mc.level.entitiesForRendering()) {
						if (entity instanceof DryWindSpirit spirit && spirit.masterId().equals(Veldar.id(booth.id()))) return true;
					}
					return false;
				}, 120);
				BlockPos portrait = center.south(3);
				world.getServer().runOnServer(server -> {
					ServerPlayer player = world.getConnection().getServerPlayer();
					player.setGameMode(GameType.CREATIVE);
					move(player, portrait, 180);
				});
				context.waitFor(mc -> mc.gameMode.getPlayerMode() == GameType.CREATIVE
					&& mc.player.blockPosition().equals(portrait), 60);
				world.getConnection().waitForChunksRender();
				context.getInput().lookAt(180, 8);
				context.waitFor(mc -> mc.hitResult instanceof EntityHitResult hit
					&& hit.getEntity() instanceof DryWindSpirit spirit && spirit.masterId().equals(Veldar.id(booth.id())), 120);
				context.takeScreenshot("093_spirit_" + booth.id());
			}
			context.getInput().pressKey(options -> options.keyToggleGui);
		}
	}

	private static int setup(ServerPlayer player) {
		ServerLevel level = player.level();
		int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, 0, 0);
		level.getGameRules().set(GameRules.SPAWN_MOBS, false, level.getServer());
		level.getGameRules().set(GameRules.RESPAWN_RADIUS, 0, level.getServer());
		level.getGameRules().set(GameRules.KEEP_INVENTORY, true, level.getServer());
		level.getGameRules().set(GameRules.ADVANCE_TIME, false, level.getServer());
		for (int x = -6; x <= 126; x++) {
			for (int z = -2; z <= 2; z++) place(level, new BlockPos(x, y - 1, z), Blocks.SMOOTH_STONE);
		}
		for (int index = 0; index < BOOTHS.size(); index++) build(level, index, y);
		BlockPos spawn = new BlockPos(-4, y, 0);
		level.getServer().getCommands().performPrefixedCommand(level.getServer().createCommandSourceStack(),
			"setworldspawn -4 " + y + " 0 -90 0");
		move(player, spawn, -90);
		DryWindClientGameTest.equip(player);
		DryWindClientGameTest.placeSupplyChest(level, spawn.south(2));
		return y;
	}

	private static void build(ServerLevel level, int index, int y) {
		Booth booth = BOOTHS.get(index);
		int row = row(index);
		BlockPos center = center(index, y);
		for (int x = -8; x <= 8; x++) {
			for (int z = -8; z <= 8; z++) {
				BlockPos tile = center.offset(x, -1, z);
				place(level, tile, Math.abs(x) == 8 || Math.abs(z) == 8 ? Blocks.CHISELED_STONE_BRICKS : booth.floor());
			}
		}
		for (int distance = 3; distance <= 15; distance++) {
			for (int x = -1; x <= 1; x++) {
				place(level, new BlockPos(center.getX() + x, y - 1, row * distance), booth.floor());
			}
		}
		for (int side : new int[] { -1, 1 }) {
			for (int z : new int[] { -8, 8 }) {
				BlockPos pier = center.offset(side * 8, 0, z);
				place(level, pier, booth.floor());
				place(level, pier.above(), Blocks.LANTERN);
			}
		}
		MasterDef master = Masters.byId(Veldar.id(booth.id())).orElseThrow();
		sign(level, new BlockPos(center.getX(), y, row * 4), row, master, booth.type());
		BlockPos reward = center.offset(6, 0, row * 7);
		place(level, reward, Blocks.CHEST);
		ShrineTrials.placeDemoSite(level, center, center, reward, master.id());
	}

	private static void sign(ServerLevel level, BlockPos pos, int row, MasterDef master, String type) {
		level.setBlockAndUpdate(pos, Blocks.SPRUCE_SIGN.defaultBlockState()
			.setValue(BlockStateProperties.ROTATION_16, row > 0 ? 8 : 0));
		var text = SignText.EMPTY.asMutable().setColor(DyeColor.WHITE).setTextGlowing(true);
		String name = master.name();
		int split = name.indexOf(' ');
		if (split >= 0) {
			text.setLine(0, Component.literal(name.substring(0, split)));
			text.setLine(1, Component.literal(name.substring(split + 1)));
		} else {
			text.setLine(0, Component.literal(name));
		}
		text.setLine(2, Component.literal(type));
		var sign = (SignBlockEntity) level.getBlockEntity(pos);
		sign.setText(text.asImmutable(), SignTextSlot.FRONT);
		sign.setChanged();
	}

	private static void move(ServerPlayer player, BlockPos pos, float yaw) {
		player.teleportTo(player.level(), pos.getX() + .5, pos.getY(), pos.getZ() + .5, Set.of(), yaw, 0, true);
	}

	private static void place(ServerLevel level, BlockPos pos, Block material) {
		level.setBlockAndUpdate(pos, material.defaultBlockState());
	}

	private static BlockPos center(int index, int y) {
		return new BlockPos(index % 5 * 30, y, row(index) * 24);
	}

	private static int row(int index) {
		return index < 5 ? -1 : 1;
	}

	private record Booth(String id, String type, Block floor) {
	}
}
