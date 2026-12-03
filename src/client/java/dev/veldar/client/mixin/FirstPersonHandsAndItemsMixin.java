package dev.veldar.client.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import net.minecraft.client.player.FirstPersonHandsAndItems;
import net.minecraft.world.item.ItemStack;

import dev.veldar.item.MasterBowItem;

/**
 * While a bow is drawn, first person shows only the drawing hand; evaluateWhichHandsToRender decides that with
 * stack.is(Items.BOW) and stack.is(Items.CROSSBOW) (javap 26.3). Every is call there is wrapped; only the bow ones change.
 */
@Mixin(FirstPersonHandsAndItems.class)
public abstract class FirstPersonHandsAndItemsMixin {
	@WrapOperation(method = "evaluateWhichHandsToRender",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/world/item/ItemStack;is(Ljava/lang/Object;)Z"))
	private static boolean veldar$masterBowHidesOtherHand(ItemStack stack, Object item, Operation<Boolean> original) {
		return original.call(stack, item) || MasterBowItem.countsAsBow(stack, item);
	}
}
