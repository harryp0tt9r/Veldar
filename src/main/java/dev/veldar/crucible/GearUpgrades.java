package dev.veldar.crucible;

import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;

import dev.veldar.item.VeldarItems;
import dev.veldar.rite.crucible.SmallCrucibleRecipe;
import dev.veldar.sign.Feedback;

public final class GearUpgrades {
	private static final String BUCKLE = "veldar:guard_buckle";
	private static final int SHIELD_BONUS = 112;

	private GearUpgrades() {
	}

	static InteractionResult apply(ServerPlayer player, CrucibleBlockEntity crucible, ItemStack material) {
		ItemStack item = crucible.getItem();
		boolean buckle = item.is(VeldarItems.VELADIUM_CHESTPLATE) && material.is(VeldarItems.GUARD_BUCKLE);
		boolean shell = item.is(Items.SHIELD) && material.is(VeldarItems.SHELL_FRAGMENT);
		if (!buckle && !shell) return InteractionResult.PASS;
		int vanillaShieldDurability = Items.SHIELD.getDefaultInstance().getMaxDamage();
		if (!SmallCrucibleRecipe.canCraftWith(material) || !SmallCrucibleRecipe.canCraftWith(item) || item.getCount() != 1
				|| (buckle && hasBuckle(item)) || (shell && item.getMaxDamage() != vanillaShieldDurability)) {
			Feedback.REFUSED.show(player);
			return InteractionResult.FAIL;
		}
		ItemStack result = item.copy();
		if (buckle) CustomData.update(DataComponents.CUSTOM_DATA, result, tag -> tag.putBoolean(BUCKLE, true));
		else result.set(DataComponents.MAX_DAMAGE, vanillaShieldDurability + SHIELD_BONUS);
		material.shrink(1);
		crucible.setItem(result);
		Feedback.DONE.show(player);
		return InteractionResult.SUCCESS;
	}

	public static double groundKnockback(LivingEntity victim, double strength) {
		return victim instanceof ServerPlayer && victim.onGround() && hasBuckle(victim.getItemBySlot(EquipmentSlot.CHEST))
			? strength * 0.70 : strength;
	}

	private static boolean hasBuckle(ItemStack item) {
		return item.is(VeldarItems.VELADIUM_CHESTPLATE)
			&& item.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag().getBooleanOr(BUCKLE, false);
	}
}
