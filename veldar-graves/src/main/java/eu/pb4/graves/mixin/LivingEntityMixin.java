/*
 * Part of veldar-graves, a fork of Universal Graves 3.13.0+26.3 by Patbox (LGPL-3.0-only).
 * Modified by Veldar, 2026-10-26. See NOTICE and CHANGES.md.
 */
package eu.pb4.graves.mixin;

import eu.pb4.graves.GravesMod;
import eu.pb4.graves.other.GraveUtils;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LivingEntity.class)
public abstract class LivingEntityMixin {

    /** Before vanilla drops the equipment: the obelisk takes the stacks first (Player.dropEquipment checks keepInventory itself). */
    @Inject(method = "dropAllDeathLoot", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/LivingEntity;dropEquipment(Lnet/minecraft/server/level/ServerLevel;)V", shift = At.Shift.BEFORE))
    private void replaceWithGrave(ServerLevel world, DamageSource damageSource, CallbackInfo ci) {
        if (((Object) this) instanceof ServerPlayer player) {
            try {
                GraveUtils.createGrave(player, world, damageSource);
            } catch (Throwable e) {
                // the last net: createGrave undid its record, so vanilla drops what is still on the player (a stack on the ground beats a lost one)
                GravesMod.LOGGER.error("[Veldar Graves] FAILED to make an obelisk for {}: vanilla drops the stacks now. Stacks: {}",
                        player.getPlainTextName(), describe(player), e);
            }
        }
    }

    private static String describe(ServerPlayer player) {
        StringBuilder out = new StringBuilder();
        var inventory = player.getInventory();
        for (int i = 0; i < inventory.getContainerSize(); i++) {
            var stack = inventory.getItem(i);
            if (!stack.isEmpty()) {
                out.append(i).append('=').append(stack.getCount()).append('x').append(stack.getItem()).append(' ');
            }
        }
        return out.toString();
    }
}
