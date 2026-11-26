package dev.veldar.crucible;

import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.entity.BlockEntityType;

import dev.veldar.Veldar;
import dev.veldar.item.VeldarBlocks;

public final class CrucibleBlockEntities {
	public static final BlockEntityType<CrucibleBlockEntity> CRUCIBLE = Registry.register(BuiltInRegistries.BLOCK_ENTITY_TYPE,
		Veldar.id("crucible"), new BlockEntityType<>(CrucibleBlockEntity::new, java.util.Set.of(VeldarBlocks.CRUCIBLE)));
	public static final BlockEntityType<PedestalBlockEntity> PEDESTAL = Registry.register(BuiltInRegistries.BLOCK_ENTITY_TYPE,
		Veldar.id("pedestal"), new BlockEntityType<>(PedestalBlockEntity::new, java.util.Set.of(VeldarBlocks.PEDESTAL)));

	private CrucibleBlockEntities() {
	}

	public static void init() {
	}
}
