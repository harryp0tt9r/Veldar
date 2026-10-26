package dev.veldar.client.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;

import dev.veldar.client.ClientPatrol;

/**
 * An entity the Обход marks for this player is drawn with an outline (EntityRenderer.extractRenderState sets the outline of an
 * entity for which Minecraft.shouldEntityAppearGlowing is true, and takes its colour from Entity.getTeamColor, javap 26.3). The
 * outline shows through walls and is the client's own: neither the Glowing effect nor the shared flag is touched.
 */
@Mixin(Minecraft.class)
public abstract class PatrolMinecraftMixin {
	@ModifyReturnValue(method = "shouldEntityAppearGlowing", at = @At("RETURN"))
	private boolean veldar$patrolMarks(boolean original, Entity entity) {
		return original || ClientPatrol.kind(entity) != ClientPatrol.NONE;
	}
}
