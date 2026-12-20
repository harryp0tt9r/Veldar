package dev.veldar.sensitive;

import net.fabricmc.fabric.api.object.builder.v1.entity.FabricDefaultAttributeRegistry;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.ai.attributes.Attributes;

import dev.veldar.Veldar;

public enum SensitiveKind {
	FACELESS("sensitive_faceless", 0.60F, 1.90F, 20, 0.23, 3, true),
	WATCHMAN("sensitive_watchman", 0.90F, 2.70F, 34, 0.23, 5, true),
	CRAWLER("sensitive_crawler", 0.85F, 0.75F, 18, 0.27, 3, true),
	FOLDER("sensitive_folder", 0.85F, 2.15F, 32, 0.23, 4, true),
	LOST("sensitive_lost", 0.60F, 1.95F, 18, 0.24, 0, false);

	private final String path;
	private final float width;
	private final float height;
	private final double health;
	private final double speed;
	private final double damage;
	private final boolean hostile;
	private EntityType<SensitiveMob> type;

	SensitiveKind(String path, float width, float height, double health, double speed, double damage, boolean hostile) {
		this.path = path;
		this.width = width;
		this.height = height;
		this.health = health;
		this.speed = speed;
		this.damage = damage;
		this.hostile = hostile;
	}

	public EntityType<SensitiveMob> type() {
		return type;
	}

	boolean hostile() {
		return hostile;
	}

	public static void register() {
		FolderBolt.register();
		for (SensitiveKind kind : values()) {
			ResourceKey<EntityType<?>> key = ResourceKey.create(Registries.ENTITY_TYPE, Veldar.id(kind.path));
			EntityType.Builder<SensitiveMob> builder = EntityType.Builder.<SensitiveMob>of(
				(type, level) -> kind.hostile ? new SensitiveMob.Hostile(type, level, kind) : new SensitiveMob(type, level, kind),
				kind.hostile ? MobCategory.MONSTER : MobCategory.CREATURE).sized(kind.width, kind.height)
				.clientTrackingRange(8);
			if (kind.hostile) builder.notInPeaceful();
			kind.type = Registry.register(BuiltInRegistries.ENTITY_TYPE, key, builder.build(key));
			FabricDefaultAttributeRegistry.register(kind.type, SensitiveMob.createMobAttributes()
				.add(Attributes.MAX_HEALTH, kind.health)
				.add(Attributes.MOVEMENT_SPEED, kind.speed)
				.add(Attributes.ATTACK_DAMAGE, kind.damage)
				.add(Attributes.FOLLOW_RANGE, kind == FOLDER ? FolderCombat.AWARENESS : 20));
		}
	}
}
