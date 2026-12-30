package dev.veldar.item;

import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import net.fabricmc.fabric.api.creativetab.v1.FabricCreativeModeTab;

import dev.veldar.Veldar;
import dev.veldar.artifact.OpalData;
import dev.veldar.crystal.CrystalKind;
import dev.veldar.izbornik.Izbornik;
import dev.veldar.master.MasterDef;
import dev.veldar.master.Masters;
import dev.veldar.shrine.MasterImprint;

/**
 * Tab veldar:artifacts: Veldar devices, master items and crafting resources.
 */
public final class VeldarCreativeTab {
	public static final ResourceKey<CreativeModeTab> KEY = ResourceKey.create(Registries.CREATIVE_MODE_TAB, Veldar.id("artifacts"));
	public static final String TITLE_KEY = "itemGroup.veldar.artifacts";

	private VeldarCreativeTab() {
	}

	public static void init() {
		Registry.register(BuiltInRegistries.CREATIVE_MODE_TAB, KEY, FabricCreativeModeTab.builder()
			.title(Component.translatable(TITLE_KEY))
			.icon(() -> new ItemStack(VeldarItems.LAST_HEARTH))
			.displayItems((params, output) -> {
				output.accept(VeldarItems.LAST_HEARTH);
				output.accept(VeldarItems.CRUCIBLE);
				output.accept(VeldarItems.PEDESTAL);
				output.accept(VeldarItems.CRUCIBLE_STABILIZER);
				for (MasterDef def : Masters.all()) output.accept(def.item());
				for (MasterDef def : Masters.all()) output.accept(MasterImprint.create(def.id()));
				for (MasterDef def : Masters.all()) {
					if (!MasterForgePart.supported(def)) continue;
					output.accept(forgePart(VeldarItems.MASTER_MOLD, def));
					output.accept(forgePart(VeldarItems.MASTER_BLANK, def));
				}
				output.accept(VeldarItems.VELADIUM_INGOT);
				output.accept(VeldarItems.SWORD_HILT);
				output.accept(VeldarItems.OPAL);
				output.accept(OpalData.CLEAN.charged().toItem());
				output.accept(VeldarItems.VELADIUM_BLOCK);
				output.accept(VeldarItems.VELADIUM_HELMET);
				output.accept(VeldarItems.VELADIUM_CHESTPLATE);
				output.accept(VeldarItems.VELADIUM_LEGGINGS);
				output.accept(VeldarItems.VELADIUM_BOOTS);
				output.accept(VeldarItems.CRYSTAL_POWDER);
				output.accept(VeldarItems.RISEN_ASH);
				output.accept(VeldarItems.SENSITIVE_THREAD);
				output.accept(VeldarItems.SHELL_FRAGMENT);
				output.accept(VeldarItems.GUARD_BUCKLE);
				output.accept(VeldarItems.ETHER_LENS);
				output.accept(VeldarItems.SMOLDERING_WICK);
				output.accept(VeldarItems.CHIME);
				output.accept(VeldarItems.TEAR);
				output.accept(VeldarItems.CUT_JACINTH);
				output.accept(VeldarItems.CUT_SERPENTINE);
				output.accept(VeldarItems.CUT_ROCK_CRYSTAL);
				output.accept(VeldarItems.CUT_MORION);
				output.accept(VeldarItems.CUT_AMBER);
				output.accept(VeldarItems.OPAL_TONGS);
				output.accept(VeldarItems.WARD);
				output.accept(VeldarItems.ETHER_BELT);
				output.accept(VeldarItems.ACCUMULATION_AMULET);
				output.accept(VeldarItems.RENEWAL_AMULET);
				output.accept(VeldarItems.CRYSTAL_CHARGER);
				output.accept(VeldarItems.SMALL_FOUNDRY);
				output.accept(VeldarItems.MAGICAL_WORKBENCH);
				output.accept(VeldarItems.ETHER_INFUSION);
				for (CrystalKind crystal : CrystalKind.values()) {
					output.accept(crystal.druseItem());
					output.accept(crystal.shard());
				}
				for (Svetets lamp : Svetets.values()) output.accept(lamp.item());
				output.accept(VeldarItems.CLEANSING_FLOWER);
				output.accept(Izbornik.BOOK);
				output.accept(Izbornik.TABLE_ITEM);
			})
			.build());
	}
	private static ItemStack forgePart(Item item, MasterDef master) {
		ItemStack stack = new ItemStack(item);
		stack.set(MasterImprint.MASTER, master.id());
		return stack;
	}
}
