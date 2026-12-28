package dev.veldar.item;

import org.jspecify.annotations.Nullable;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import dev.veldar.access.Reconciler;
import dev.veldar.access.StrangerGuard;
import dev.veldar.chase.Adder;
import dev.veldar.chase.Atonement;
import dev.veldar.chase.Chase;
import dev.veldar.chase.ChaseSteer;

/**
 * Змееуст: a vanilla bow in behaviour. The client compares the held stack with Items.BOW for the FOV pull and for
 * hiding the other hand while drawing; the client mixins count this bow as one through countsAsBow. For the Гон (0.2.12) it
 * tags the arrow it makes (createProjectile, so a later swap of items changes nothing) and turns it once at the shot
 * (shootProjectile: BowItem's own calls shootFromRotation, which would overwrite a turn made before it, docs/dev/powers/snake_tongue.md).
 */
public class MasterBowItem extends BowItem {
	public MasterBowItem(Properties properties) {
		super(properties);
	}

	@Override
	public void inventoryTick(ItemStack stack, ServerLevel level, Entity holder, @Nullable EquipmentSlot slot) {
		if (holder instanceof ServerPlayer player) Reconciler.refreshOpal(stack, player);
	}


	// True where vanilla asks stack.is(Items.BOW) and the stack is a master bow
	public static boolean countsAsBow(ItemStack stack, Object item) {
		return item == Items.BOW && stack.getItem() instanceof MasterBowItem;
	}

	// A draw begun while the bow answered shoots nothing once it no longer does (owner changed or reissued mid-draw, A45)
	@Override
	public boolean releaseUsing(ItemStack stack, Level level, LivingEntity entity, int remainingTime) {
		if (entity instanceof Player player && StrangerGuard.refuseHeld(player, stack) != InteractionResult.PASS) return false;
		return super.releaseUsing(stack, level, entity, remainingTime);
	}

	// ProjectileWeaponItem.shoot makes the arrow here, then Projectile.spawnProjectile calls shootProjectile and adds it to the world
	@Override
	protected Projectile createProjectile(Level level, LivingEntity shooter, ItemStack weapon, ItemStack ammo, boolean crit) {
		Projectile projectile = super.createProjectile(level, shooter, weapon, ammo, crit);
		Chase.tag(shooter, weapon, projectile);
		Adder.tag(shooter, weapon, projectile);
		Atonement.tag(shooter, weapon, projectile);
		return projectile;
	}

	@Override
	protected void shootProjectile(LivingEntity shooter, Projectile projectile, int index, float power, float uncertainty, float angle, @Nullable LivingEntity target) {
		super.shootProjectile(shooter, projectile, index, power, uncertainty, angle, target);
		ChaseSteer.steer(shooter, projectile, angle);
	}
}
