package dev.veldar.item;

import org.jspecify.annotations.Nullable;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import dev.veldar.access.Reconciler;

/**
 * A master tool, weapon or armor piece of the masters' metal. May lie in a shulker box (0.2.14); a bundle refuses it
 * (BundleContentsMixin), as does a master id on a vanilla item.
 */
public class MasterItem extends Item {
	public MasterItem(Properties properties) {
		super(properties);
	}

	@Override
	public void inventoryTick(ItemStack stack, ServerLevel level, Entity holder, @Nullable EquipmentSlot slot) {
		if (holder instanceof ServerPlayer player) Reconciler.refreshOpal(stack, player);
	}
}
