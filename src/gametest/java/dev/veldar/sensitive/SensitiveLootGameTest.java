package dev.veldar.sensitive;

import java.util.List;
import java.util.Random;

import dev.veldar.item.VeldarItems;
import dev.veldar.test.TestUtil;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.parameters.LootContextParamSets;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

public final class SensitiveLootGameTest {
	@GameTest
	public void allNaturallySpawnedKindsGiveOnlyTheirOwnLoot(GameTestHelper helper) {
		var level = helper.getLevel();
		var player = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		var pos = helper.absolutePos(new BlockPos(1, 2, 1));
		for (SensitiveKind kind : SensitiveKind.values()) {
			Item rare = rareFind(kind);
			var victim = kind.type().create(level, EntitySpawnReason.NATURAL);
			victim.setPos(Vec3.atBottomCenterOf(pos));
			level.addFreshEntity(victim);
			var blow = level.damageSources().playerAttack(player);
			var playerKill = new LootParams.Builder(level)
				.withParameter(LootContextParams.THIS_ENTITY, victim)
				.withParameter(LootContextParams.ORIGIN, victim.position())
				.withParameter(LootContextParams.DAMAGE_SOURCE, blow)
				.withParameter(LootContextParams.ATTACKING_ENTITY, player)
				.withParameter(LootContextParams.DIRECT_ATTACKING_ENTITY, player)
				.withParameter(LootContextParams.LAST_DAMAGE_PLAYER, player)
				.create(LootContextParamSets.ENTITY);
			var environmentalDeath = new LootParams.Builder(level)
				.withParameter(LootContextParams.THIS_ENTITY, victim)
				.withParameter(LootContextParams.ORIGIN, victim.position())
				.withParameter(LootContextParams.DAMAGE_SOURCE, level.damageSources().fall())
				.create(LootContextParamSets.ENTITY);
			var loot = level.getServer().reloadableRegistries().getLootTable(kind.type().getDefaultLootTable().orElseThrow());
			int discoveries = 0;
			// Adjacent seeds produce correlated first samples with Minecraft's legacy loot RNG.
			var seedGenerator = new Random(0x5E115171L);
			for (int trial = 0; trial < 400; trial++) {
				long seed = seedGenerator.nextLong();
				var drops = loot.getRandomItems(playerKill, seed);
				assertDrops(helper, drops, kind, rare);
				discoveries += count(drops, rare);
				helper.assertTrue(loot.getRandomItems(environmentalDeath, seed).isEmpty(),
					kind + " gives no unattended drops");
			}
			helper.assertTrue(discoveries >= 45 && discoveries <= 115, kind + " rare finds at 20%: " + discoveries + "/400");

			helper.assertTrue(victim.hurtServer(level, blow, 500) && !victim.isAlive(), kind + " dies from the player's blow");
			var entities = level.getEntitiesOfClass(ItemEntity.class, new AABB(pos).inflate(2));
			try {
				assertDrops(helper, entities.stream().map(ItemEntity::getItem).toList(), kind, rare);
			} finally {
				entities.forEach(ItemEntity::discard);
				victim.discard();
			}
		}
		helper.succeed();
	}

	@GameTest
	public void ashAndThreadDecodeFromTheirPreviousSaveIds(GameTestHelper helper) {
		assertSavedStack(helper, "risen_ash", VeldarItems.RISEN_ASH);
		assertSavedStack(helper, "sensitive_thread", VeldarItems.SENSITIVE_THREAD);
		helper.assertTrue(VeldarItems.RISEN_ASH.getDefaultInstance().getHoverName().getString().equals("Пепел Скверны"),
			"the existing ash id uses the new display name");
		helper.succeed();
	}

	private static void assertSavedStack(GameTestHelper helper, String path, Item item) {
		var saved = new CompoundTag();
		saved.putString("id", "veldar:" + path);
		saved.putInt("count", 7);
		var ops = TestUtil.regs(helper).createSerializationContext(NbtOps.INSTANCE);
		ItemStack restored = ItemStack.CODEC.parse(ops, saved).getOrThrow();
		helper.assertTrue(restored.is(item) && restored.getCount() == 7, "the old " + path + " stack survives loading");
	}

	private static void assertDrops(GameTestHelper helper, List<ItemStack> drops, SensitiveKind kind, Item rare) {
		helper.assertTrue(count(drops, VeldarItems.RISEN_ASH) == 1, kind + " gives exactly one ash");
		helper.assertTrue(count(drops, rare) <= 1, kind + " gives at most one rare find per kill");
		boolean folder = kind == SensitiveKind.FOLDER;
		helper.assertValueEqual(count(drops, VeldarItems.TEAR), folder ? 1 : 0, "only the Folder gives one guaranteed Tear");
		helper.assertTrue(drops.stream().allMatch(stack -> stack.is(VeldarItems.RISEN_ASH) || stack.is(rare)
			|| folder && stack.is(VeldarItems.TEAR)), kind + " gives only its documented loot");
	}

	private static int count(List<ItemStack> drops, Item item) {
		return drops.stream().filter(stack -> stack.is(item)).mapToInt(ItemStack::getCount).sum();
	}

	private static Item rareFind(SensitiveKind kind) {
		return switch (kind) {
			case FACELESS -> VeldarItems.SENSITIVE_THREAD;
			case CRAWLER -> VeldarItems.SHELL_FRAGMENT;
			case WATCHMAN -> VeldarItems.GUARD_BUCKLE;
			case FOLDER -> VeldarItems.ETHER_LENS;
			case LOST -> VeldarItems.SMOLDERING_WICK;
		};
	}
}
