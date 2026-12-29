package dev.veldar.mixin;

import java.util.function.Consumer;

import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

import dev.veldar.master.MasterService;
import dev.veldar.protect.Protection;

@Mixin(ItemStack.class)
public abstract class ItemStackMixin {
	@WrapMethod(method = "hurtAndBreak(ILnet/minecraft/server/level/ServerLevel;Lnet/minecraft/server/level/ServerPlayer;Ljava/util/function/Consumer;)V")
	private void veldar$recordBrokenMaster(int damage, ServerLevel level, @Nullable ServerPlayer player,
			Consumer<ItemStack> onBreak, Operation<Void> original) {
		ItemStack stack = (ItemStack) (Object) this;
		if (!Protection.isMasterItem(stack.getItem())) {
			original.call(damage, level, player, onBreak);
			return;
		}
		Consumer<ItemStack> recordLoss = broken -> {
			MasterService.markLost(level.getServer(), broken);
			onBreak.accept(broken);
		};
		original.call(damage, level, player, recordLoss);
	}
}
