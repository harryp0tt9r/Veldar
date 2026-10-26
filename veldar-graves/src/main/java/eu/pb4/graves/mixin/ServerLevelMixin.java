/*
 * Part of veldar-graves, a fork of Universal Graves 3.13.0+26.3 by Patbox (LGPL-3.0-only).
 * Modified by Veldar, 2026-10-26. See NOTICE and CHANGES.md.
 */
package eu.pb4.graves.mixin;

import eu.pb4.graves.registry.GravesRegistry;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.RegistryAccess;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.storage.WritableLevelData;

@Mixin(value = ServerLevel.class, priority = 1005)
public abstract class ServerLevelMixin extends Level {
    protected ServerLevelMixin(WritableLevelData properties, ResourceKey<Level> registryRef, RegistryAccess registryManager, Holder<DimensionType> dimensionEntry, boolean isClient, boolean debugWorld, long seed, int maxChainedNeighborUpdates) {
        super(properties, registryRef, registryManager, dimensionEntry, isClient, debugWorld, seed, maxChainedNeighborUpdates);
    }

    /**
     * Players always may interact with an obelisk (opening is open to everyone: nothing is checked); other entities may not.
     * Protection comes from the block itself, not from here.
     */
    @Inject(method = "mayInteract", at = @At("HEAD"), cancellable = true)
    private void grave_onlyPlayersInteract(Entity entity, BlockPos pos, CallbackInfoReturnable<Boolean> cir) {
        if (this.getBlockState(pos).is(GravesRegistry.GRAVE_BLOCK)) {
            cir.setReturnValue(entity instanceof Player);
        }
    }
}
