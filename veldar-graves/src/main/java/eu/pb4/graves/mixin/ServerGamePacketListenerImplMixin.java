/*
 * Part of veldar-graves, a fork of Universal Graves 3.13.0+26.3 by Patbox (LGPL-3.0-only).
 * Veldar addition, 2026-10-26. See NOTICE and CHANGES.md.
 */
package eu.pb4.graves.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import eu.pb4.graves.registry.GravesRegistry;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * On a dedicated server with spawn-protection above 0 and at least one operator, handleUseItemOn asks
 * MinecraftServer.isUnderSpawnProtection before anything else and drops the use of a block near the world spawn for a
 * player who is no operator: an obelisk there could not be opened by anyone (javap 26.3). The use of an obelisk is exempt
 * from that check; breaking, placing and every other block stay protected.
 */
@Mixin(ServerGamePacketListenerImpl.class)
public abstract class ServerGamePacketListenerImplMixin {
    @WrapOperation(method = "handleUseItemOn", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/MinecraftServer;isUnderSpawnProtection(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/entity/player/Player;)Z"))
    private boolean graves$useIsNotSpawnProtected(MinecraftServer server, ServerLevel level, BlockPos pos, Player player, Operation<Boolean> original) {
        return !level.getBlockState(pos).is(GravesRegistry.GRAVE_BLOCK) && original.call(server, level, pos, player);
    }
}
