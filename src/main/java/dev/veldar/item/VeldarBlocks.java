package dev.veldar.item;

import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.material.PushReaction;

import dev.veldar.fx.VeldarSound;
import dev.veldar.Veldar;
import dev.veldar.crafting.CrystalChargerBlock;
import dev.veldar.crafting.FoundryBlock;
import dev.veldar.crafting.WorkbenchBlock;

public final class VeldarBlocks {
	public static final ResourceKey<Block> LAST_HEARTH_KEY = ResourceKey.create(Registries.BLOCK, Veldar.id("last_hearth"));

	/**
	 * Lodestone look and feel, but no requiresCorrectToolForDrops (a hand break never loses the artifact), resistance
	 * 3.6M against TNT, creepers, beds and anchors, immovable by pistons. Pickaxe, wither and dragon rules are in tags.
	 */
	public static final Block LAST_HEARTH = Registry.register(BuiltInRegistries.BLOCK, LAST_HEARTH_KEY,
		new HearthBlock(BlockBehaviour.Properties.of().setId(LAST_HEARTH_KEY).mapColor(MapColor.METAL)
			.strength(3.5F, 3_600_000F).noOcclusion().sound(VeldarSound.BASALT).pushReaction(PushReaction.IMMOVEABLE)));

	public static final ResourceKey<Block> CRUCIBLE_KEY = ResourceKey.create(Registries.BLOCK, Veldar.id("crucible"));
	public static final ResourceKey<Block> PEDESTAL_KEY = ResourceKey.create(Registries.BLOCK, Veldar.id("pedestal"));
	public static final Block CRUCIBLE = Registry.register(BuiltInRegistries.BLOCK, CRUCIBLE_KEY,
		new dev.veldar.crucible.CrucibleBlock(BlockBehaviour.Properties.of().setId(CRUCIBLE_KEY).mapColor(MapColor.METAL)
			.strength(3.5F, 6.0F).sound(VeldarSound.BRONZE).pushReaction(PushReaction.IMMOVEABLE)));
	public static final Block PEDESTAL = Registry.register(BuiltInRegistries.BLOCK, PEDESTAL_KEY,
		new dev.veldar.crucible.PedestalBlock(BlockBehaviour.Properties.of().setId(PEDESTAL_KEY).mapColor(MapColor.STONE)
			.strength(2.0F, 6.0F).sound(VeldarSound.BASALT).pushReaction(PushReaction.IMMOVEABLE)));

	private static final ResourceKey<Block> CRUCIBLE_STABILIZER_KEY =
		ResourceKey.create(Registries.BLOCK, Veldar.id("crucible_stabilizer"));
	public static final Block CRUCIBLE_STABILIZER = Registry.register(BuiltInRegistries.BLOCK, CRUCIBLE_STABILIZER_KEY,
		new dev.veldar.crucible.CrucibleStabilizerBlock(BlockBehaviour.Properties.of().setId(CRUCIBLE_STABILIZER_KEY)
			.mapColor(MapColor.STONE).strength(2.0F, 6.0F).sound(VeldarSound.BRONZE).noOcclusion()
			.pushReaction(PushReaction.IMMOVEABLE)));

	private static final ResourceKey<Block> VELADIUM_BLOCK_KEY = ResourceKey.create(Registries.BLOCK, Veldar.id("veladium_block"));
	public static final Block VELADIUM_BLOCK = Registry.register(BuiltInRegistries.BLOCK, VELADIUM_BLOCK_KEY,
		new Block(BlockBehaviour.Properties.of().setId(VELADIUM_BLOCK_KEY).mapColor(MapColor.METAL)
			.strength(5.0F, 6.0F).sound(VeldarSound.BRONZE).requiresCorrectToolForDrops()));

	public static final Block SMALL_FOUNDRY = craftingStation("small_foundry", true);
	public static final Block MAGICAL_WORKBENCH = craftingStation("magical_workbench", false);

	private static final ResourceKey<Block> WARD_KEY = ResourceKey.create(Registries.BLOCK, Veldar.id("ward"));
	public static final Block WARD = Registry.register(BuiltInRegistries.BLOCK, WARD_KEY,
		new dev.veldar.ward.WardBlock(BlockBehaviour.Properties.of().setId(WARD_KEY).mapColor(MapColor.METAL)
			.strength(3.5F, 6.0F).noOcclusion().sound(VeldarSound.BRONZE).pushReaction(PushReaction.IMMOVEABLE)));

	private static final ResourceKey<Block> CRYSTAL_CHARGER_KEY = ResourceKey.create(Registries.BLOCK, Veldar.id("crystal_charger"));
	public static final Block CRYSTAL_CHARGER = Registry.register(BuiltInRegistries.BLOCK, CRYSTAL_CHARGER_KEY,
		new CrystalChargerBlock(BlockBehaviour.Properties.of().setId(CRYSTAL_CHARGER_KEY).mapColor(MapColor.DEEPSLATE)
			.strength(3.5F, 6.0F).noOcclusion().sound(VeldarSound.BASALT).pushReaction(PushReaction.IMMOVEABLE)
			.lightLevel(state -> state.getValue(CrystalChargerBlock.LIT) ? 7 : 0)));

	private static Block craftingStation(String path, boolean foundry) {
		ResourceKey<Block> key = ResourceKey.create(Registries.BLOCK, Veldar.id(path));
		var properties = BlockBehaviour.Properties.of().setId(key).mapColor(foundry ? MapColor.METAL : MapColor.DEEPSLATE)
			.strength(3.5F, 6.0F).noOcclusion().sound(foundry ? VeldarSound.BRONZE : VeldarSound.WOOD)
			.pushReaction(PushReaction.IMMOVEABLE);
		return Registry.register(BuiltInRegistries.BLOCK, key, foundry
			? new FoundryBlock(properties.lightLevel(state -> state.getValue(FoundryBlock.LIT) ? 13 : 0))
			: new WorkbenchBlock(properties));
	}

	public static final Block BLACKENED_EARTH = blackened("blackened_earth", MapColor.COLOR_GRAY, false, 0.6F);
	public static final Block BLACKENED_STONE = blackened("blackened_stone", MapColor.STONE, true, 1.5F);
	public static final ResourceKey<Block> CLEANSING_FLOWER_KEY = ResourceKey.create(Registries.BLOCK, Veldar.id("cleansing_flower"));
	public static final Block CLEANSING_FLOWER = Registry.register(BuiltInRegistries.BLOCK, CLEANSING_FLOWER_KEY,
		new dev.veldar.grave.CleansingFlower(BlockBehaviour.Properties.of().setId(CLEANSING_FLOWER_KEY).mapColor(MapColor.PLANT)
			.noCollision().instabreak().sound(VeldarSound.HERB).pushReaction(PushReaction.POPPED)));

	private static Block blackened(String path, MapColor map, boolean stone, float strength) {
		ResourceKey<Block> key = ResourceKey.create(Registries.BLOCK, Veldar.id(path));
		return Registry.register(BuiltInRegistries.BLOCK, key, new dev.veldar.grave.BlackenedGround(BlockBehaviour.Properties.of()
			.setId(key).mapColor(map).strength(strength, 6.0F).pushReaction(PushReaction.IMMOVEABLE), stone));
	}

	private VeldarBlocks() {
	}

	// Loads the class, registering the blocks
	public static void init() {
	}
}
