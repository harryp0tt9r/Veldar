package dev.veldar.protect;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.animal.parrot.ShoulderRidingEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.npc.InventoryCarrier;
import net.minecraft.world.item.ItemStack;

import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;

import dev.veldar.Veldar;

/**
 * Mobs may pick up masters (A51, as in Skript), and a mob that holds or wears a protected stack keeps it safe: it never
 * despawns and the slot drops for sure. Vanilla does this for Mob.equipItemIfPossible (zombies, skeletons, piglins) and
 * nothing more: a fox or a dolphin sets the sure drop but may despawn, a stack put on by a command or a dispenser in a
 * pre-set slot keeps the low default chance, and the death drop of equipment needs the doMobLoot rule and (for every
 * mob but monsters) an adult. So: any protected stack in a mob's slot makes it persistent with a sure drop for that
 * slot; at death every protected stack it carries (equipment and InventoryCarrier inventory) drops whatever the rules;
 * a mob removed without dying (peaceful difficulty, a conversion that leaves the equipment, a bee entering its hive)
 * drops them too, unless it is only unloaded, moved to another dimension or sitting on a player's shoulder.
 */
public final class MobCarriers {
	private MobCarriers() {
	}

	public static void init() {
		// Fires in the mob's tick after any change of a slot, and once when the mob joins the level
		ServerEntityEvents.EQUIPMENT_CHANGE.register((entity, slot, previous, current) -> {
			if (entity instanceof Mob mob && Protection.isProtected(current)) keep(mob, slot);
		});
		ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
			if (entity instanceof Mob mob && mob.level() instanceof ServerLevel level) dropProtected(mob, level);
		});
		// A bee entering its hive is discarded too: the hive keeps its data without "equipment" (IGNORED_BEE_TAGS), so it
		// drops here. A parrot that sits on a shoulder is saved whole into the player (equipment included) and discarded:
		// it comes back with what it carries, so a drop would make a second copy.
		ServerEntityEvents.ENTITY_UNLOAD.register((entity, level) -> {
			Entity.RemovalReason reason = entity.getRemovalReason();
			if (!(entity instanceof Mob mob) || reason == null || !reason.shouldDestroy()) return;
			if (entity instanceof ShoulderRidingEntity && reason == Entity.RemovalReason.DISCARDED) return;
			dropProtected(mob, level);
		});
	}

	// The mob stays and the slot drops for sure
	public static void keep(Mob mob, EquipmentSlot slot) {
		mob.setGuaranteedDrop(slot);
		mob.setPersistenceRequired();
	}

	/**
	 * Drops every protected stack the mob still carries, in its slots and its inventory, where it stands; the drops are
	 * protected item entities (and come back from the void). Vanilla's own death drop has cleared what it dropped, so
	 * nothing drops twice. Returns how many stacks dropped.
	 */
	public static int dropProtected(Mob mob, ServerLevel level) {
		int dropped = 0;
		for (EquipmentSlot slot : EquipmentSlot.VALUES) {
			ItemStack stack = mob.getItemBySlot(slot);
			if (!Protection.isProtected(stack)) continue;
			mob.setItemSlot(slot, ItemStack.EMPTY);
			drop(mob, level, stack);
			dropped++;
		}
		if (mob instanceof InventoryCarrier carrier) {
			SimpleContainer inventory = carrier.getInventory();
			for (int i = 0; i < inventory.getContainerSize(); i++) {
				ItemStack stack = inventory.getItem(i);
				if (!Protection.isProtected(stack)) continue;
				inventory.setItem(i, ItemStack.EMPTY);
				drop(mob, level, stack);
				dropped++;
			}
		}
		return dropped;
	}

	private static void drop(Mob mob, ServerLevel level, ItemStack stack) {
		ItemEntity item = new ItemEntity(level, mob.getX(), mob.getY(), mob.getZ(), stack);
		item.setDefaultPickUpDelay();
		level.addFreshEntity(item);
		Veldar.LOGGER.info("[Veldar] {} выронил {} в {} {}", mob.getType().getDescriptionId(), stack.getHoverName().getString(),
			level.dimension().identifier(), mob.blockPosition());
	}
}
