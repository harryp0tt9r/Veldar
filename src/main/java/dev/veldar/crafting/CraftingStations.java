package dev.veldar.crafting;

import java.util.Set;

import com.mojang.serialization.MapCodec;
import net.fabricmc.fabric.api.menu.v1.ExtendedMenuType;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.block.entity.BlockEntityType;

import dev.veldar.Veldar;
import dev.veldar.item.VeldarBlocks;

public final class CraftingStations {
	static final BlockEntityType<FoundryBlockEntity> FOUNDRY_ENTITY = Registry.register(BuiltInRegistries.BLOCK_ENTITY_TYPE,
		Veldar.id("small_foundry"), new BlockEntityType<>(FoundryBlockEntity::new, Set.of(VeldarBlocks.SMALL_FOUNDRY)));
	public static final BlockEntityType<WorkbenchBlockEntity> WORKBENCH_ENTITY = Registry.register(BuiltInRegistries.BLOCK_ENTITY_TYPE,
		Veldar.id("magical_workbench"), new BlockEntityType<>(WorkbenchBlockEntity::new, Set.of(VeldarBlocks.MAGICAL_WORKBENCH)));

	public static final BlockEntityType<CrystalChargerBlockEntity> CHARGER_ENTITY = Registry.register(BuiltInRegistries.BLOCK_ENTITY_TYPE,
		Veldar.id("crystal_charger"), new BlockEntityType<>(CrystalChargerBlockEntity::new, Set.of(VeldarBlocks.CRYSTAL_CHARGER)));

	public static final MenuType<FoundryMenu> FOUNDRY_MENU = Registry.register(BuiltInRegistries.MENU, Veldar.id("small_foundry"),
		new ExtendedMenuType<>(FoundryMenu::new, BlockPos.STREAM_CODEC));
	public static final MenuType<WorkbenchMenu> WORKBENCH_MENU = Registry.register(BuiltInRegistries.MENU, Veldar.id("magical_workbench"),
		new ExtendedMenuType<>(WorkbenchMenu::new, BlockPos.STREAM_CODEC));

	static final RecipeType<StationRecipe.Foundry> FOUNDRY_RECIPE = recipeType("foundry");
	static final RecipeType<WorkbenchRecipe> WORKBENCH_RECIPE = recipeType("magical_workbench");
	static final RecipeSerializer<StationRecipe.Foundry> FOUNDRY_SERIALIZER = serializer("foundry", StationRecipe.Foundry.CODEC);
	static final RecipeSerializer<WorkbenchRecipe> WORKBENCH_SERIALIZER = serializer("magical_workbench", WorkbenchRecipe.CODEC);
	static final RecipeSerializer<MasterMoldRecipe> MASTER_MOLD_SERIALIZER = serializer("master_mold", MasterMoldRecipe.CODEC);

	private CraftingStations() {
	}

	public static void init() {
		CrystalChargerSettings.register();
	}

	private static <T extends Recipe<?>> RecipeType<T> recipeType(String path) {
		return Registry.register(BuiltInRegistries.RECIPE_TYPE, Veldar.id(path), new RecipeType<T>() {
			@Override
			public String toString() {
				return Veldar.id(path).toString();
			}
		});
	}

	private static <T extends Recipe<?>> RecipeSerializer<T> serializer(String path, MapCodec<T> codec) {
		return Registry.register(BuiltInRegistries.RECIPE_SERIALIZER, Veldar.id(path),
			new RecipeSerializer<>(codec, ByteBufCodecs.fromCodecWithRegistries(codec.codec())));
	}
}
