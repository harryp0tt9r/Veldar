/*
 * Part of veldar-graves, a fork of Universal Graves 3.13.0+26.3 by Patbox (LGPL-3.0-only).
 * Veldar addition, 2026-10-26. See NOTICE and CHANGES.md.
 */
package eu.pb4.graves.mixin;

import eu.pb4.graves.GravesMod;
import eu.pb4.graves.other.GraveUtils;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.PlayerList;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(PlayerList.class)
public abstract class PlayerListMixin {
    /** Before vanilla removes the dead player (his closing menus would drop their stacks on the ground then). */
    @Inject(method = "respawn", at = @At("HEAD"))
    private void graves$sweepBeforeRespawn(ServerPlayer player, boolean keepAllPlayerData, Entity.RemovalReason reason, CallbackInfoReturnable<ServerPlayer> cir) {
        if (!keepAllPlayerData) {
            try {
                GraveUtils.sweepBeforeRespawn(player);
            } catch (Throwable e) {
                GravesMod.LOGGER.error("[Veldar Graves] sweep before respawn failed for {}", player.getPlainTextName(), e);
            }
        }
    }
}
