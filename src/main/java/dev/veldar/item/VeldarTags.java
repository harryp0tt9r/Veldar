package dev.veldar.item;

import net.minecraft.core.registries.Registries;
import net.minecraft.tags.TagKey;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.item.Item;

import dev.veldar.Veldar;

public final class VeldarTags {
	// Frameable items (0.1 stand-in for the forge's «оправа»): EMPTY, EMPTY / EMPTY, EMPTY, DORMANT
	public static final TagKey<Item> FRAME_TWO = TagKey.create(Registries.ITEM, Veldar.id("frame/two_sockets"));
	public static final TagKey<Item> FRAME_THREE = TagKey.create(Registries.ITEM, Veldar.id("frame/three_sockets"));

	// Damage a dropped master or Hearth item ignores: fire, lava, explosions, lightning, cactus
	public static final TagKey<DamageType> ARTIFACT_IMMUNE = TagKey.create(Registries.DAMAGE_TYPE, Veldar.id("artifact_immune"));

	// Repair material of the masters' metal: empty, since masters are unbreakable and netherite must not repair them
	public static final TagKey<Item> REPAIRS_MASTER = TagKey.create(Registries.ITEM, Veldar.id("repairs_master"));

	// The four bosses the offensive powers leave alone, and the «вставшие» (the risen) Был человек needs; vanilla has no
	// boss tag (CanAffect)
	public static final TagKey<EntityType<?>> BOSSES = TagKey.create(Registries.ENTITY_TYPE, Veldar.id("bosses"));
	public static final TagKey<EntityType<?>> RISEN = TagKey.create(Registries.ENTITY_TYPE, Veldar.id("risen"));

	private VeldarTags() {
	}
}
