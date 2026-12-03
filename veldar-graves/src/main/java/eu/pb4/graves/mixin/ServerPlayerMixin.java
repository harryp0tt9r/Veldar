/*
 * Part of veldar-graves, a fork of Universal Graves 3.13.0+26.3 by Patbox (LGPL-3.0-only).
 * Modified by Veldar, 2026-10-26. See NOTICE and CHANGES.md.
 */
package eu.pb4.graves.mixin;

import com.mojang.authlib.GameProfile;
import eu.pb4.graves.other.PlayerAdditions;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerPlayer.class)
public abstract class ServerPlayerMixin extends Player implements PlayerAdditions {
    public ServerPlayerMixin(Level world, GameProfile gameProfile) {
        super(world, gameProfile);
    }

    @Unique
    private long graves$location = -1;

    @Inject(method = "readAdditionalSaveData", at = @At("TAIL"))
    private void graves$loadNbt(ValueInput view, CallbackInfo ci) {
        this.graves$location = view.getLongOr("LastGraveId", -1);
    }

    @Inject(method = "addAdditionalSaveData", at = @At("TAIL"))
    private void graves$writeNbt(ValueOutput view, CallbackInfo ci) {
        if (this.graves$location != -1) {
            view.putLong("LastGraveId", this.graves$location);
        }
    }

    @Inject(method = "restoreFrom", at = @At("TAIL"))
    private void graves$copyDate(ServerPlayer oldPlayer, boolean alive, CallbackInfo ci) {
        this.graves$location = ((PlayerAdditions) oldPlayer).graves$lastGrave();
    }

    /** A new death starts with no obelisk; createGrave sets it. */
    @Inject(method = "die", at = @At("HEAD"))
    private void graves$setupThings(DamageSource source, CallbackInfo ci) {
        this.graves$location = -1;
    }

    @Override
    public long graves$lastGrave() {
        return this.graves$location;
    }

    @Override
    public void graves$setLastGrave(long id) {
        this.graves$location = id;
    }
}
