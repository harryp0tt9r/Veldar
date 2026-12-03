package dev.veldar.combat;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.monster.Enemy;

import dev.veldar.item.VeldarTags;

/**
 * Who an offensive power may strike, trap or mark (docs/MASTER_POWERS.md, «Кто «враг» для сил»): the shared node every
 * such power asks (Подхват's ring, Подруб, Обход, Подколодная, Перекличка, Отвод). A power that meets someone who is no
 * enemy goes round or refuses without a cooldown and without Ether.
 * <p>
 * An enemy is a hostile mob, by the vanilla marker interface Enemy (on 26.3 the Monster family, the illagers and raiders,
 * the piglins and zombified piglins, the Hoglin and Zoglin, the Enderman, spiders, slimes, the Ghast, the Phantom, the
 * Shulker, the Warden, both guardians, the Wither and the Ender Dragon, ...): never a villager, a trader, a pet, a farm
 * animal, an iron or snow golem, an armor stand or a player, none of which carries it. The bosses are left out (tag
 * #veldar:bosses: vanilla has none). The Hoglin is an Animal and an Enemy: it counts as an enemy, it hunts the player.
 * Nothing calls this yet: the powers that will are stubs.
 */
public final class CanAffect {
	private CanAffect() {
	}

	public static boolean enemy(Entity entity) {
		return entity instanceof Mob && entity instanceof Enemy && !boss(entity);
	}

	// A boss of #veldar:bosses: the Ender Dragon, the Wither, the Warden, the Elder Guardian
	public static boolean boss(Entity entity) {
		return entity.typeHolder().is(VeldarTags.BOSSES);
	}

	// «Вставшие» of #veldar:risen (Был человек): zombie, husk, drowned, zombie villager, zombified piglin
	public static boolean risen(Entity entity) {
		return entity.typeHolder().is(VeldarTags.RISEN);
	}

	// Whether the attacker's offensive power may touch the target: an enemy, never a player (powers do not hurt players)
	public static boolean offensive(ServerPlayer attacker, Entity target) {
		return enemy(target);
	}
}
