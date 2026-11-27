package dev.veldar.item;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.ItemStack;

import net.fabricmc.fabric.api.creativetab.v1.FabricCreativeModeTab;

import dev.veldar.Veldar;
import dev.veldar.artifact.ArtifactData;
import dev.veldar.artifact.ArtifactSchema;
import dev.veldar.artifact.VeldarSeason;
import dev.veldar.master.MasterDef;
import dev.veldar.master.MasterItems;
import dev.veldar.master.Masters;

/**
 * Tab veldar:artifacts: the Hearth item and one display stack per master. Display masters get a fresh random instance
 * UUID that no registry entry knows, so they stay silent twins: a creative admin sees the looks without minting a
 * working master.
 */
public final class VeldarCreativeTab {
	public static final ResourceKey<CreativeModeTab> KEY = ResourceKey.create(Registries.CREATIVE_MODE_TAB, Veldar.id("artifacts"));
	public static final String TITLE_KEY = "itemGroup.veldar.artifacts";
	// Display masters show the stage an issued master starts at
	private static final int DISPLAY_STAGE = 2;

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
				for (MasterDef def : Masters.all()) output.accept(MasterItems.create(def, params.holders(), displayData(def)));
			})
			.build());
	}

	private static ArtifactData displayData(MasterDef def) {
		return new ArtifactData(ArtifactSchema.CURRENT, UUID.randomUUID(), Optional.of(def.id()), DISPLAY_STAGE,
			List.of(), Optional.empty(), List.of(), 0, VeldarSeason.CURRENT);
	}
}
