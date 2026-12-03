package dev.veldar.client.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.world.item.ItemStack;

import dev.veldar.item.MasterBowItem;

// The bow pull zooms the view only for stack.is(Items.BOW) (javap 26.3: the method's single is call): Змееуст counts as a bow
@Mixin(AbstractClientPlayer.class)
public abstract class AbstractClientPlayerMixin {
	@WrapOperation(method = "getFieldOfViewModifier(ZF)F",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/world/item/ItemStack;is(Ljava/lang/Object;)Z"))
	private boolean veldar$masterBowZooms(ItemStack stack, Object item, Operation<Boolean> original) {
		return original.call(stack, item) || MasterBowItem.countsAsBow(stack, item);
	}
}
