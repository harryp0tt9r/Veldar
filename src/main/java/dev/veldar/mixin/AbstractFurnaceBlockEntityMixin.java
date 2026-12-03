package dev.veldar.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;

import dev.veldar.protect.Protection;

/**
 * Furnace fuel (Skript hole 5): the master bow has no COOKING_FUEL, but a master id on a vanilla bow keeps the bow's.
 * A furnace starts burning its fuel only for a positive burn time (serverTick, javap 26.3), so a protected stack in the
 * fuel slot is never consumed; it stays there until taken out. The input slot is closed by IngredientMixin.
 */
@Mixin(AbstractFurnaceBlockEntity.class)
public abstract class AbstractFurnaceBlockEntityMixin {
	@ModifyReturnValue(method = "getBurnDuration", at = @At("RETURN"))
	private int veldar$neverFuel(int original, ServerLevel level, ItemStack fuel) {
		return Protection.isProtected(fuel) ? 0 : original;
	}
}
