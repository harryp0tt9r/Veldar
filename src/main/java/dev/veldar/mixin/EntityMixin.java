package dev.veldar.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;

import dev.veldar.protect.Protection;
import dev.veldar.protect.VoidRescue;

/**
 * The void (P15, D11): checkBelowWorld calls onBelowWorld 64 blocks under the level's floor, and for an item entity
 * (which does not override it, javap 26.3) that only discards it, with no damage and no event. The unique Hearth is
 * never discarded there: the server moves it to the world's respawn point (or tries again next tick), and the client
 * keeps its copy until the server's move reaches it, so the item does not vanish from view.
 */
@Mixin(Entity.class)
public abstract class EntityMixin {
	@Inject(method = "onBelowWorld", at = @At("HEAD"), cancellable = true)
	private void veldar$rescueProtected(CallbackInfo ci) {
		if (!((Object) this instanceof ItemEntity item)) return;
		if (Protection.carriedHearth(item.getItem()) == null) {
			Protection.recordLostDrop(item, true);
			return;
		}
		if (!item.level().isClientSide()) VoidRescue.rescue(item);
		ci.cancel();
	}
}
