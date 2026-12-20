package dev.veldar.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityProcessor;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntitySpawnRequest;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.ValueInput;

import dev.veldar.combat.CanAffect;
import dev.veldar.windfall.OnceHumanApples;

@Mixin(EntityType.class)
abstract class EntityTypeMixin {
	// Both vanilla spawners load entity NBT here. Mark after loading because loading replaces entity tags.
	@Inject(method = "loadEntityRecursive(Lnet/minecraft/world/level/storage/ValueInput;Lnet/minecraft/world/level/Level;Lnet/minecraft/world/entity/EntitySpawnRequest;Lnet/minecraft/world/entity/EntityProcessor;)Lnet/minecraft/world/entity/Entity;",
		at = @At("RETURN"))
	private static void veldar$markSpawnerRisen(ValueInput input, Level level, EntitySpawnRequest request,
			EntityProcessor processor, CallbackInfoReturnable<Entity> callback) {
		Entity entity = callback.getReturnValue();
		if (EntitySpawnReason.isSpawner(request.reason()) && entity != null && CanAffect.risen(entity)) {
			entity.addTag(OnceHumanApples.SPAWNER_RISEN);
		}
	}
}
