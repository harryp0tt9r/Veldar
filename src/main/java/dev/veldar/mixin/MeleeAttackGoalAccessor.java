package dev.veldar.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import net.minecraft.world.entity.ai.goal.MeleeAttackGoal;

@Mixin(MeleeAttackGoal.class)
public interface MeleeAttackGoalAccessor {
	@Accessor("ticksUntilNextAttack")
	int veldar$attackCooldown();

	@Accessor("ticksUntilNextAttack")
	void veldar$attackCooldown(int ticks);
}
