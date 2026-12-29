package dev.veldar.ward;

import java.util.Set;

import dev.veldar.Veldar;
import dev.veldar.item.VeldarBlocks;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.NeutralMob;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.entity.animal.equine.AbstractHorse;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.level.block.entity.BlockEntityType;

public final class Ward {
	static final BlockEntityType<WardBlockEntity> ENTITY = Registry.register(BuiltInRegistries.BLOCK_ENTITY_TYPE,
		Veldar.id("ward"), new BlockEntityType<>(WardBlockEntity::new, Set.of(VeldarBlocks.WARD)));
	public static final MenuType<WardMenu> MENU = Registry.register(BuiltInRegistries.MENU, Veldar.id("ward"),
		new MenuType<>(WardMenu::new, net.minecraft.world.flag.FeatureFlags.DEFAULT_FLAGS));

	private Ward() {}

	static boolean isHostile(Mob mob) {
		return mob instanceof Enemy && !(mob instanceof NeutralMob);
	}

	static boolean isNeutralAttacker(Mob mob) {
		return !isHostile(mob) && !(mob instanceof TamableAnimal animal && animal.isTame())
			&& !(mob instanceof AbstractHorse horse && horse.isTamed());
	}

	public static void init() {
		ServerLivingEntityEvents.AFTER_DAMAGE.register((entity, source, baseDamage, damage, blocked) -> {
			if (damage > 0 && !blocked && entity instanceof ServerPlayer player
					&& source.getEntity() instanceof Mob mob && isNeutralAttacker(mob)) {
				WardArea.forEachNear(player.level(), player.position(), ward -> ward.recordThreat(player, mob));
			}
		});
	}
}
