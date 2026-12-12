package dev.veldar.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import net.minecraft.world.entity.ai.goal.RangedBowAttackGoal;

@Mixin(RangedBowAttackGoal.class)
public interface RangedBowAttackGoalAccessor {
	@Accessor("attackTime")
	void veldar$attackTime(int ticks);
}
