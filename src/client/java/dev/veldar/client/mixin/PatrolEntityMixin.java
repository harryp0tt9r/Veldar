package dev.veldar.client.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import net.minecraft.world.entity.Entity;

import dev.veldar.client.ClientPatrol;

/**
 * The colour of the outline of an entity is its team's colour, white without a team (Entity.getTeamColor, javap 26.3): an entity
 * the Обход marks gets the moon, the Warden a dark one. Only the client's mixin config names this class, so the server never
 * sees it, and the colour is read for the outline alone.
 */
@Mixin(Entity.class)
public abstract class PatrolEntityMixin {
	@ModifyReturnValue(method = "getTeamColor", at = @At("RETURN"))
	private int veldar$patrolColour(int original) {
		return ClientPatrol.colour((Entity) (Object) this, original);
	}
}
