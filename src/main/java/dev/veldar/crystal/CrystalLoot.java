package dev.veldar.crystal;

import java.util.Map;

import net.fabricmc.fabric.api.loot.v3.LootTableEvents;
import net.fabricmc.fabric.api.loot.v3.LootTableSource;
import net.minecraft.advancements.predicates.DamageSourcePredicate;
import net.minecraft.advancements.predicates.TagPredicate;
import net.minecraft.advancements.predicates.entity.EntityPredicate;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.tags.EntityTypeTags;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.level.storage.loot.BuiltInLootTables;
import net.minecraft.world.level.storage.loot.LootPool;
import net.minecraft.world.level.storage.loot.LootTable;
import net.minecraft.world.level.storage.loot.entries.LootItem;
import net.minecraft.world.level.storage.loot.entries.NestedLootTable;
import net.minecraft.world.level.storage.loot.predicates.AnyOfCondition;
import net.minecraft.world.level.storage.loot.predicates.DamageSourceCondition;

import dev.veldar.Veldar;

public final class CrystalLoot {
	private CrystalLoot() {
	}

	public static void init() {
		Map<ResourceKey<LootTable>, String> mobTables = Map.of(
			EntityTypes.PIGLIN_BRUTE.getDefaultLootTable().orElseThrow(), "piglin_brute",
			EntityTypes.PILLAGER.getDefaultLootTable().orElseThrow(), "pillager",
			EntityTypes.EVOKER.getDefaultLootTable().orElseThrow(), "evoker",
			EntityTypes.STRAY.getDefaultLootTable().orElseThrow(), "stray",
			EntityTypes.WARDEN.getDefaultLootTable().orElseThrow(), "warden"
		);
		Map<ResourceKey<LootTable>, String> chestTables = Map.of(
			BuiltInLootTables.BASTION_TREASURE, "bastion",
			BuiltInLootTables.BASTION_OTHER, "bastion",
			BuiltInLootTables.BASTION_BRIDGE, "bastion",
			BuiltInLootTables.BASTION_HOGLIN_STABLE, "bastion",
			BuiltInLootTables.WOODLAND_MANSION, "woodland_mansion",
			BuiltInLootTables.ANCIENT_CITY, "ancient_city",
			BuiltInLootTables.JUNGLE_TEMPLE, "jungle_temple"
		);

		LootTableEvents.MODIFY.register((key, table, source, registries) -> {
			String chest = chestTables.get(key);
			if (chest != null && source != LootTableSource.REPLACED) {
				// Vanilla's optional trade rebalance pack also replaces chest tables.
				table.withPool(nestedPool(registries.getOrThrow(shardTable("chests/" + chest))));
			}
			if (source != LootTableSource.VANILLA) return;

			String mob = mobTables.get(key);
			if (mob != null) {
				var types = registries.lookupOrThrow(Registries.ENTITY_TYPE);
				var player = EntityPredicate.Builder.entity().of(types, EntityTypes.PLAYER);
				var arrow = EntityPredicate.Builder.entity().of(types, EntityTypeTags.ARROWS);
				var damageTypes = registries.lookupOrThrow(Registries.DAMAGE_TYPE);
				var meleeHit = DamageSourcePredicate.Builder.damageType().source(player).direct(player)
					.tag(TagPredicate.is(damageTypes, DamageTypeTags.IS_PLAYER_ATTACK));
				var arrowHit = DamageSourcePredicate.Builder.damageType().source(player).direct(arrow);
				table.withPool(nestedPool(registries.getOrThrow(shardTable("mobs/" + mob)))
					.when(AnyOfCondition.anyOf(DamageSourceCondition.hasDamageSource(meleeHit),
						DamageSourceCondition.hasDamageSource(arrowHit)).build()));
			} else if (key.equals(BuiltInLootTables.TRAIL_RUINS_ARCHAEOLOGY_COMMON)) {
				// Brushing only yields one stack. Add amber to the existing one-roll selection.
				table.modifyPools(pool -> pool.add(LootItem.lootTableItem(CrystalKind.AMBER.shard()).setWeight(2)));
			}
		});
	}

	private static ResourceKey<LootTable> shardTable(String path) {
		return ResourceKey.create(Registries.LOOT_TABLE, Veldar.id("crystals/" + path));
	}

	private static LootPool.Builder nestedPool(Holder<LootTable> loot) {
		return LootPool.lootPool().add(NestedLootTable.lootTableReference(loot));
	}
}
