package dev.veldar.test;

import java.util.List;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.raid.Raid;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BrushableBlockEntity;
import net.minecraft.world.level.storage.loot.BuiltInLootTables;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.LootTable;
import net.minecraft.world.level.storage.loot.parameters.LootContextParamSets;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import dev.veldar.crystal.CrystalKind;

public class CrystalLootGameTest {
	private static final BlockPos DROP = new BlockPos(1, 2, 1);

	@GameTest
	public void crystalMobsRequirePlayerOrPlayerArrow(GameTestHelper helper) {
		ServerLevel level = helper.getLevel();
		var player = helper.makeMockServerPlayer(GameType.SURVIVAL);
		DamageSource melee = level.damageSources().playerAttack(player);
		var brute = helper.spawnWithNoFreeWill(EntityTypes.PIGLIN_BRUTE, DROP);
		assertKill(helper, brute, melee, CrystalKind.JACINTH, 1, 3);

		var arrow = helper.spawn(EntityTypes.ARROW, DROP.above());
		arrow.setOwner(player);
		var evoker = helper.spawnWithNoFreeWill(EntityTypes.EVOKER, DROP);
		assertKill(helper, evoker, level.damageSources().arrow(arrow, arrow.getOwner()), CrystalKind.SERPENTINE, 3, 5);
		arrow.discard();

		var spectralArrow = helper.spawn(EntityTypes.SPECTRAL_ARROW, DROP.above());
		spectralArrow.setOwner(player);
		assertKill(helper, helper.spawnWithNoFreeWill(EntityTypes.EVOKER, DROP),
			level.damageSources().arrow(spectralArrow, spectralArrow.getOwner()), CrystalKind.SERPENTINE, 3, 5);
		spectralArrow.discard();

		var warden = helper.spawnWithNoFreeWill(EntityTypes.WARDEN, DROP);
		assertKill(helper, warden, melee, CrystalKind.MORION, 6, 10);

		var pillager = helper.spawnWithNoFreeWill(EntityTypes.PILLAGER, DROP);
		pillager.setPatrolLeader(true);
		pillager.setItemSlot(EquipmentSlot.HEAD, Raid.getOminousBannerInstance(level.registryAccess().lookupOrThrow(Registries.BANNER_PATTERN)));
		helper.assertTrue(pillager.isCaptain(), "The patrol leader is a vanilla captain");
		assertKill(helper, pillager, melee, CrystalKind.SERPENTINE, 2, 3);
		helper.assertItemEntityPresent(Items.OMINOUS_BOTTLE, DROP, 2);

		var dispenserArrow = helper.spawn(EntityTypes.ARROW, DROP.above());
		assertKill(helper, helper.spawnWithNoFreeWill(EntityTypes.EVOKER, DROP),
			level.damageSources().arrow(dispenserArrow, dispenserArrow.getOwner()), CrystalKind.SERPENTINE, 0, 0);
		dispenserArrow.discard();

		var lavaVictim = helper.spawnWithNoFreeWill(EntityTypes.EVOKER, DROP);
		lavaVictim.hurtServer(level, melee, 1);
		helper.assertTrue(lavaVictim.getLastHurtByPlayer() == player, "The victim remembers a recent player hit");
		assertKill(helper, lavaVictim, level.damageSources().lava(), CrystalKind.SERPENTINE, 0, 0);

		var tnt = helper.spawn(EntityTypes.TNT, DROP.above());
		assertKill(helper, helper.spawnWithNoFreeWill(EntityTypes.PIGLIN_BRUTE, DROP),
			level.damageSources().explosion(tnt, player), CrystalKind.JACINTH, 0, 0);
		tnt.discard();
		assertKill(helper, helper.spawnWithNoFreeWill(EntityTypes.PIGLIN_BRUTE, DROP),
			level.damageSources().thorns(player), CrystalKind.JACINTH, 0, 0);
		helper.succeed();
	}

	@GameTest
	public void crystalMobChancesAndRaidCaptain(GameTestHelper helper) {
		ServerLevel level = helper.getLevel();
		var player = helper.makeMockServerPlayer(GameType.SURVIVAL);
		var pillager = helper.spawnWithNoFreeWill(EntityTypes.PILLAGER, DROP);
		var stray = helper.spawnWithNoFreeWill(EntityTypes.STRAY, DROP);
		var pillagerLoot = loot(level, EntityTypes.PILLAGER.getDefaultLootTable().orElseThrow());
		var strayLoot = loot(level, EntityTypes.STRAY.getDefaultLootTable().orElseThrow());
		var pillagerParams = mobParams(level, pillager, level.damageSources().playerAttack(player));
		var strayParams = mobParams(level, stray, level.damageSources().playerAttack(player));
		int pillagerDrops = 0;
		int strayDrops = 0;
		var rng = RandomSource.create(42043);
		for (int trial = 0; trial < 1_000; trial++) {
			int serpentine = count(pillagerLoot.getRandomItems(pillagerParams, rng), CrystalKind.SERPENTINE);
			int crystal = count(strayLoot.getRandomItems(strayParams, rng), CrystalKind.ROCK_CRYSTAL);
			helper.assertTrue(serpentine <= 1 && crystal <= 1, "The two common mob drops yield at most one shard");
			pillagerDrops += serpentine;
			strayDrops += crystal;
		}
		helper.assertValueInBetween(30, pillagerDrops, 70, "Only about 5% of regular pillagers drop a shard");
		helper.assertValueInBetween(55, strayDrops, 105, "Only about 8% of strays drop a shard");

		pillager.setPatrolLeader(true);
		pillager.setItemSlot(EquipmentSlot.HEAD, Raid.getOminousBannerInstance(level.registryAccess().lookupOrThrow(Registries.BANNER_PATTERN)));
		pillager.setCurrentRaid(new Raid(pillager.blockPosition(), level.getDifficulty()));
		helper.assertTrue(pillager.hasRaid() && pillager.isCaptain(), "The pillager is a raid captain");
		for (int trial = 0; trial < 100; trial++) {
			int n = count(pillagerLoot.getRandomItems(pillagerParams, rng), CrystalKind.SERPENTINE);
			helper.assertValueInBetween(2, n, 3, "The raid captain uses the same range as a patrol captain");
		}
		helper.succeed();
	}

	@GameTest
	public void crystalStructureLootPreservesVanilla(GameTestHelper helper) {
		ServerLevel level = helper.getLevel();
		LootParams params = new LootParams.Builder(level)
			.withParameter(LootContextParams.ORIGIN, Vec3.atCenterOf(helper.absolutePos(DROP)))
			.create(LootContextParamSets.CHEST);
		for (ResourceKey<LootTable> bastion : List.of(BuiltInLootTables.BASTION_TREASURE, BuiltInLootTables.BASTION_OTHER,
			BuiltInLootTables.BASTION_BRIDGE, BuiltInLootTables.BASTION_HOGLIN_STABLE)) {
			int successes = 0;
			for (long seed = 1; seed <= 1000; seed++) {
				var stacks = loot(level, bastion).getRandomItems(params, seed);
				int shards = count(stacks, CrystalKind.JACINTH);
				helper.assertTrue(shards == 0 || shards >= 2 && shards <= 6, bastion.identifier() + " range");
				helper.assertTrue(stacks.stream().anyMatch(stack -> !stack.is(CrystalKind.JACINTH.shard())),
					bastion.identifier() + " still yields vanilla items");
				if (shards > 0) successes++;
			}
			helper.assertValueInBetween(350, successes, 450, bastion.identifier() + " roughly 40% chance");
		}
		for (long seed = 1; seed <= 64; seed++) {
			assertChest(helper, params, BuiltInLootTables.ANCIENT_CITY, seed, CrystalKind.MORION, 3, 8);
			assertChest(helper, params, BuiltInLootTables.WOODLAND_MANSION, seed, CrystalKind.SERPENTINE, 1, 1);
			assertChest(helper, params, BuiltInLootTables.JUNGLE_TEMPLE, seed, CrystalKind.AMBER, 1, 1);
		}
		helper.succeed();
	}

	@GameTest
	public void suspiciousGravelCanBrushOutAmber(GameTestHelper helper) {
		ServerLevel level = helper.getLevel();
		var player = helper.makeMockServerPlayer(GameType.SURVIVAL);
		var brush = new ItemStack(Items.BRUSH);
		BlockPos pos = helper.absolutePos(DROP);
		LootParams params = new LootParams.Builder(level)
			.withParameter(LootContextParams.ORIGIN, Vec3.atCenterOf(pos))
			.withParameter(LootContextParams.THIS_ENTITY, player)
			.withParameter(LootContextParams.TOOL, brush)
			.create(LootContextParamSets.ARCHAEOLOGY);
		var common = loot(level, BuiltInLootTables.TRAIL_RUINS_ARCHAEOLOGY_COMMON);
		var rare = loot(level, BuiltInLootTables.TRAIL_RUINS_ARCHAEOLOGY_RARE);
		long amberSeed = 0;
		int vanilla = 0;
		for (long seed = 1; seed <= 1000; seed++) {
			var stacks = common.getRandomItems(params, seed);
			helper.assertValueEqual(stacks.size(), 1, "Brushing chooses exactly one stack");
			if (count(stacks, CrystalKind.AMBER) == 1) amberSeed = seed;
			else vanilla++;
			var rareStacks = rare.getRandomItems(params, seed);
			helper.assertTrue(rareStacks.size() == 1 && count(rareStacks, CrystalKind.AMBER) == 0, "Rare loot is unchanged");
		}
		helper.assertTrue(amberSeed > 0 && vanilla > 0, "Common loot includes both amber and vanilla items");
		helper.setBlock(DROP.below(), Blocks.STONE);
		helper.setBlock(DROP, Blocks.SUSPICIOUS_GRAVEL);
		var gravel = (BrushableBlockEntity) level.getBlockEntity(pos);
		gravel.setLootTable(BuiltInLootTables.TRAIL_RUINS_ARCHAEOLOGY_COMMON, amberSeed);
		for (int step = 0; step < 10; step++) {
			gravel.brush(level.getGameTime() + step * 10, level, player, Direction.UP, brush);
		}
		helper.assertBlockPresent(Blocks.GRAVEL, DROP);
		helper.assertItemEntityCountIs(CrystalKind.AMBER.shard(), DROP, 2, 1);
		helper.succeed();
	}

	private static void assertChest(GameTestHelper helper, LootParams params, ResourceKey<LootTable> key, long seed,
			CrystalKind kind, int min, int max) {
		var stacks = loot(helper.getLevel(), key).getRandomItems(params, seed);
		helper.assertValueInBetween(min, count(stacks, kind), max, key.identifier() + " shards");
		helper.assertTrue(stacks.stream().anyMatch(stack -> !stack.is(kind.shard())), key.identifier() + " vanilla items");
	}

	private static void assertKill(GameTestHelper helper, LivingEntity victim, DamageSource source, CrystalKind kind, int min, int max) {
		var level = helper.getLevel();
		victim.hurtServer(level, source, 500);
		helper.assertFalse(victim.isAlive(), "The damage source killed " + victim.getType());
		var drops = level.getEntitiesOfClass(ItemEntity.class, new AABB(victim.blockPosition()).inflate(2),
			entity -> entity.getItem().is(kind.shard()));
		int count = drops.stream().mapToInt(drop -> drop.getItem().getCount()).sum();
		helper.assertValueInBetween(min, count, max, victim.getType() + " " + source.getMsgId() + " shards");
		drops.forEach(ItemEntity::discard);
	}

	private static LootTable loot(ServerLevel level, ResourceKey<LootTable> key) {
		return level.getServer().reloadableRegistries().getLootTable(key);
	}

	private static int count(List<ItemStack> stacks, CrystalKind kind) {
		return stacks.stream().filter(stack -> stack.is(kind.shard())).mapToInt(ItemStack::getCount).sum();
	}

	private static LootParams mobParams(ServerLevel level, LivingEntity victim, DamageSource damage) {
		return new LootParams.Builder(level)
			.withParameter(LootContextParams.ORIGIN, victim.position())
			.withParameter(LootContextParams.THIS_ENTITY, victim)
			.withParameter(LootContextParams.DAMAGE_SOURCE, damage)
			.withParameter(LootContextParams.ATTACKING_ENTITY, damage.getEntity())
			.withParameter(LootContextParams.DIRECT_ATTACKING_ENTITY, damage.getDirectEntity())
			.create(LootContextParamSets.ENTITY);
	}
}
