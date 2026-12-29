package dev.veldar.ward;

import java.util.List;
import java.util.Optional;

import dev.veldar.Veldar;
import dev.veldar.artifact.OpalData;
import dev.veldar.item.VeldarBlocks;
import dev.veldar.item.VeldarItems;
import dev.veldar.sensitive.SensitiveKind;
import dev.veldar.test.TestUtil;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.stats.Stats;
import net.minecraft.util.ProblemReporter;
import net.minecraft.util.RandomSource;
import net.minecraft.world.Difficulty;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.SpawnPlacements;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Phantom;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.levelgen.PhantomSpawner;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

public final class WardGameTest {
	private static final BlockPos PLACED = new BlockPos(2, 1, 2);

	@GameTest
	public void modesHaveIndependentCostsAndReserveTakesOver(GameTestHelper helper) {
		var ward = place(helper);
		var core = new OpalData(Optional.of(Veldar.id("sword")), List.of(Veldar.id("test_tuning")), 1,
			Optional.of(Component.literal("Test Opal")));
		ward.opals.setItem(0, core.toItem());
		ward.opals.setItem(1, new OpalData(core.type(), core.tuning(), 1, Optional.of(Component.literal("Reserve"))).toItem());
		tick(helper, ward, WardBlockEntity.PASSIVE_INTERVAL + 1);
		helper.assertValueEqual(charge(ward, 0), 1, "disarmed ward preserves Opals");
		ward.toggle(WardMenu.SPAWN);
		ward.toggle(WardMenu.BY_ANY_PLAYER);
		tick(helper, ward, WardBlockEntity.PASSIVE_INTERVAL);
		helper.assertTrue(ward.opals.getItem(0).isEmpty(), "the depleted primary moves to the output immediately");
		var discharged = ward.opals.getItem(WardMenu.OUTPUT);
		helper.assertValueEqual(charge(ward, WardMenu.OUTPUT), 0, "the output Opal is depleted");
		helper.assertValueEqual(OpalData.fromItem(discharged).tuning(), core.tuning(), "tuning survives depletion");
		helper.assertValueEqual(OpalData.fromItem(discharged).name(), core.name(), "anvil name survives depletion");
		helper.assertTrue(ward.isRunning(WardMenu.SPAWN), "reserve powers the ward instantly");
		tick(helper, ward, WardBlockEntity.PASSIVE_INTERVAL);
		helper.assertTrue(ward.opals.getItem(1).is(VeldarItems.OPAL), "the full output leaves the depleted reserve in its input");
		helper.assertValueEqual(charge(ward, 1), 0, "the reserve depletes second");
		ward.opals.removeItem(WardMenu.OUTPUT, 1);
		tick(helper, ward, 1);
		helper.assertTrue(ward.opals.getItem(1).isEmpty() && ward.opals.getItem(WardMenu.OUTPUT).is(VeldarItems.OPAL),
			"once emptied, the output receives the exhausted reserve");
		helper.assertFalse(ward.isRunning(WardMenu.SPAWN), "an empty ward cannot protect");
		helper.assertFalse(ward.isRunning(WardMenu.HOSTILE), "spawn control never enables attacks");
		helper.succeed();
	}

	@GameTest
	public void naturalHostilesOnlyWithinRadius(GameTestHelper helper) {
		var ward = place(helper);
		ward.opals.setItem(0, new OpalData(Optional.empty(), List.of(), 2, Optional.empty()).toItem());
		ward.toggle(WardMenu.SPAWN);
		var level = helper.getLevel();
		var pos = ward.getBlockPos();
		helper.assertTrue(WardArea.blocksNaturalSpawn(level, Vec3.atBottomCenterOf(pos.east(48))), "radius includes 48");
		helper.assertTrue(WardArea.blocksNaturalSpawn(level, Vec3.atBottomCenterOf(pos.above(48))), "radius includes vertically");
		helper.assertFalse(WardArea.blocksNaturalSpawn(level, Vec3.atBottomCenterOf(pos.east(49))), "radius ends before 49");
		var difficulty = level.getDifficulty();
		try {
			level.getServer().setDifficulty(Difficulty.NORMAL, true);
			ward.toggle(WardMenu.SPAWN);
			var vanillaRaid = SpawnPlacements.checkSpawnRules(EntityTypes.PILLAGER, level, EntitySpawnReason.EVENT,
				pos.above(), RandomSource.create(591));
			helper.assertTrue(SpawnPlacements.checkSpawnRules(EntityTypes.PIGLIN_BRUTE, level, EntitySpawnReason.NATURAL,
				pos.above(), RandomSource.create(591)), "the vanilla spawn rules allow this hostile without suppression");
			ward.toggle(WardMenu.SPAWN);
			for (var reason : List.of(EntitySpawnReason.SPAWNER, EntitySpawnReason.TRIAL_SPAWNER)) {
				helper.assertTrue(SpawnPlacements.checkSpawnRules(EntityTypes.SHULKER, level, reason,
					pos.above(), RandomSource.create(591)), "ward permits hostile mob spawn reason " + reason);
			}
			helper.assertValueEqual(SpawnPlacements.checkSpawnRules(EntityTypes.PILLAGER, level, EntitySpawnReason.EVENT,
				pos.above(), RandomSource.create(591)), vanillaRaid, "raid spawn rules remain vanilla");
			helper.assertFalse(SpawnPlacements.checkSpawnRules(EntityTypes.PIGLIN_BRUTE, level, EntitySpawnReason.NATURAL,
				pos.above(), RandomSource.create(591)), "vanilla spawn rules reject a natural hostile under the ward");
		} finally {
			level.getServer().setDifficulty(difficulty, true);
		}
		helper.setBlock(PLACED, Blocks.AIR);
		helper.assertFalse(WardArea.blocksNaturalSpawn(level, Vec3.atBottomCenterOf(pos)), "a removed ward stops suppressing immediately");
		helper.succeed();
	}

	@GameTest(skyAccess = true, padding = 16)
	public void insomniaChecksPhantomSpawnPosition(GameTestHelper helper) {
		var level = helper.getLevel();
		var server = level.getServer();
		var rules = level.getGameRules();
		boolean savedPhantoms = rules.get(GameRules.SPAWN_PHANTOMS);
		var difficulty = level.getDifficulty();
		var clock = level.dimensionType().defaultClock().orElseThrow();
		var clocks = server.clockManager();
		long savedTime = clocks.getInstance(clock).totalTicks();
		var base = helper.absolutePos(PLACED);
		var at = base.atY(Math.max(base.getY() + 8, level.getSeaLevel() + 2));
		var old = level.getBlockState(at);
		var conn = TestUtil.connect(level, Vec3.atBottomCenterOf(at.above(3)), TestUtil.player().name());
		var player = conn.player();
		var sky = new AABB(at).inflate(12, 72, 12);
		try {
			server.setDifficulty(Difficulty.HARD, true);
			rules.set(GameRules.SPAWN_PHANTOMS, true, server);
			clocks.setTotalTicks(clock, 18_000);
			level.updateSkyBrightness();
			player.getStats().setValue(player, Stats.CUSTOM.get(Stats.TIME_SINCE_REST), Integer.MAX_VALUE);
			level.setBlockAndUpdate(at, VeldarBlocks.WARD.defaultBlockState());
			level.setBlockAndUpdate(at.above(), VeldarBlocks.WARD.defaultBlockState().setValue(WardBlock.PART, WardBlock.Part.MIDDLE));
			level.setBlockAndUpdate(at.above(2), VeldarBlocks.WARD.defaultBlockState().setValue(WardBlock.PART, WardBlock.Part.EYE));
			var ward = (WardBlockEntity) level.getBlockEntity(at);
			ward.opals.setItem(0, OpalData.CLEAN.charged().toItem());

			helper.assertTrue(tryPhantomSpawn(level, sky), "insomnia can spawn a phantom over the disarmed ward");
			ward.toggle(WardMenu.SPAWN);
			helper.assertFalse(tryPhantomSpawn(level, sky), "the armed ward suppresses the same area");

			// The player is still protected, but even the lowest phantom candidate is above the ward's radius.
			player.snapTo(Vec3.atBottomCenterOf(at.above(35)));
			helper.assertTrue(tryPhantomSpawn(level, sky), "insomnia can spawn outside the radius for a player inside it");
		} finally {
			level.setBlockAndUpdate(at, old);
			level.getEntitiesOfClass(Phantom.class, sky).forEach(Phantom::discard);
			conn.leave();
			rules.set(GameRules.SPAWN_PHANTOMS, savedPhantoms, server);
			server.setDifficulty(difficulty, true);
			clocks.setTotalTicks(clock, savedTime);
			level.updateSkyBrightness();
		}
		helper.succeed();
	}

	private static boolean tryPhantomSpawn(ServerLevel level, AABB sky) {
		// Fresh spawners avoid the cooldown. Give the vanilla insomnia roll several chances at its maximum stat.
		for (int attempt = 0; attempt < 16; attempt++) {
			new PhantomSpawner().tick(level, true);
			var spawned = level.getEntitiesOfClass(Phantom.class, sky);
			if (spawned.isEmpty()) continue;
			spawned.forEach(Phantom::discard);
			return true;
		}
		return false;
	}

	@GameTest
	public void attackRequiresLineOfSightAndPaysOnlyOnHit(GameTestHelper helper) {
		var ward = arm(helper, WardMenu.HOSTILE);
		var mob = helper.spawn(EntityTypes.ZOMBIE, PLACED.east(4));
		mob.setNoAi(true);
		mob.setHealth(2);
		mob.setItemSlot(EquipmentSlot.MAINHAND, Items.STICK.getDefaultInstance());
		mob.setGuaranteedDrop(EquipmentSlot.MAINHAND);
		for (int height = 0; height <= 2; height++) helper.setBlock(PLACED.east(2).above(height), Blocks.STONE);
		tick(helper, ward, WardBlockEntity.ATTACK_INTERVAL);
		helper.assertValueEqual(mob.getHealth(), 2F, "a wall protects hostile target");
		helper.assertValueEqual(charge(ward, 0), OpalData.FULL, "no charge spent on an obstructed target");
		for (int height = 0; height <= 2; height++) helper.setBlock(PLACED.east(2).above(height), Blocks.AIR);
		tick(helper, ward, WardBlockEntity.ATTACK_INTERVAL);
		helper.assertFalse(mob.isAlive(), "the exposed hostile takes damage");
		helper.assertValueEqual(charge(ward, 0), OpalData.FULL - WardBlockEntity.HIT_COST, "only the landed attack costs charge");
		helper.assertTrue(helper.getLevel().getEntitiesOfClass(ItemEntity.class, mob.getBoundingBox().inflate(2)).stream()
			.anyMatch(drop -> drop.getItem().is(Items.STICK)), "unattended vanilla equipment loot remains enabled");
		mob.discard();
		helper.succeed();
	}

	@GameTest
	public void neutralRetaliationRequiresAttackingProtectedPlayer(GameTestHelper helper) {
		var ward = arm(helper, WardMenu.NEUTRAL);
		var ownerConn = TestUtil.connect(helper);
		var visitorConn = TestUtil.connect(helper);
		var owner = ownerConn.player();
		var visitor = visitorConn.player();
		var wolf = helper.spawn(EntityTypes.WOLF, PLACED.east(4));
		var llama = helper.spawn(EntityTypes.LLAMA, PLACED.east(4).south(2));
		var level = helper.getLevel();
		var difficulty = level.getDifficulty();
		try {
			level.getServer().setDifficulty(Difficulty.NORMAL, true);
			owner.setGameMode(GameType.SURVIVAL);
			visitor.setGameMode(GameType.SURVIVAL);
			owner.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
			visitor.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
			wolf.setNoAi(true);
			llama.setNoAi(true);
			ward.initializePlacement(owner.getUUID());
			ward.toggle(WardMenu.NEUTRAL);
			wolf.setTarget(owner);
			float health = wolf.getHealth();
			tick(helper, ward, WardBlockEntity.ATTACK_INTERVAL);
			helper.assertValueEqual(wolf.getHealth(), health, "an angry target alone does not trigger retaliation");
			helper.assertTrue(visitor.hurtServer(level, level.damageSources().mobAttack(wolf), 3), "visitor takes neutral damage");
			tick(helper, ward, WardBlockEntity.ATTACK_INTERVAL);
			helper.assertValueEqual(wolf.getHealth(), health, "owner scope ignores attack on a visitor");
			for (int height = 0; height <= 2; height++) helper.setBlock(PLACED.east(2).above(height), Blocks.STONE);
			helper.assertTrue(owner.hurtServer(level, level.damageSources().mobAttack(wolf), 3), "owner takes neutral damage");
			tick(helper, ward, WardBlockEntity.ATTACK_INTERVAL);
			helper.assertValueEqual(wolf.getHealth(), health, "retaliation also respects line of sight");
			for (int height = 0; height <= 2; height++) helper.setBlock(PLACED.east(2).above(height), Blocks.AIR);
			ward.toggle(WardMenu.BY_ANY_PLAYER);
			visitor.damageCooldownTime = 0;
			helper.assertTrue(visitor.hurtServer(level, level.damageSources().mobAttack(wolf), 3), "visitor takes further neutral damage");
			tick(helper, ward, WardBlockEntity.ATTACK_INTERVAL);
			helper.assertTrue(wolf.getHealth() < health, "all-player scope retaliates against a visitor's attacker");

			visitor.damageCooldownTime = 0;
			float llamaHealth = llama.getHealth();
			helper.assertTrue(visitor.hurtServer(level, level.damageSources().mobAttack(llama), 3), "wild llama hits the visitor");
			tick(helper, ward, WardBlockEntity.ATTACK_INTERVAL);
			helper.assertTrue(llama.getHealth() < llamaHealth, "retaliation includes a mob without persistent anger");
			llama.damageCooldownTime = 0;
			visitor.damageCooldownTime = 0;
			llamaHealth = llama.getHealth();
			helper.assertTrue(visitor.hurtServer(level, level.damageSources().mobAttack(llama), 3), "the llama hits again");
			llama.setTamed(true);
			tick(helper, ward, WardBlockEntity.ATTACK_INTERVAL);
			helper.assertValueEqual(llama.getHealth(), llamaHealth, "taming a queued attacker stops retaliation");
		} finally {
			level.getServer().setDifficulty(difficulty, true);
			wolf.discard();
			llama.discard();
			visitorConn.leave();
			ownerConn.leave();
		}
		helper.succeed();
	}

	@GameTest
	public void folderDoesNotAwardPlayerOnlyLootToAWard(GameTestHelper helper) {
		var ward = arm(helper, WardMenu.HOSTILE);
		var folder = helper.spawn(SensitiveKind.FOLDER.type(), PLACED.east(4));
		folder.setNoAi(true);
		folder.setHealth(1);
		var box = new AABB(folder.blockPosition()).inflate(2);
		tick(helper, ward, WardBlockEntity.ATTACK_INTERVAL);
		helper.assertFalse(folder.isAlive(), "ward can kill a hostile Sensitive");
		helper.assertFalse(helper.getLevel().getEntitiesOfClass(ItemEntity.class, box).stream()
			.anyMatch(drop -> drop.getItem().is(VeldarItems.TEAR) || drop.getItem().is(VeldarItems.RISEN_ASH)),
			"ward does not trigger player-only Sensitive loot");
		folder.discard();
		helper.succeed();
	}

	@GameTest
	public void allSegmentsBreakAsOneWardWithSeparateOpals(GameTestHelper helper) {
		var level = helper.getLevel();
		var pos = helper.absolutePos(PLACED);
		var oldOwner = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		var newOwner = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		oldOwner.snapTo(Vec3.atBottomCenterOf(pos.west(2)));
		newOwner.snapTo(Vec3.atBottomCenterOf(pos.west(2)));
		var stack = VeldarItems.WARD.getDefaultInstance();
		var item = (BlockItem) stack.getItem();
		var hit = new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false);
		var placement = new BlockPlaceContext(oldOwner, InteractionHand.MAIN_HAND, stack, hit);
		for (int height = 1; height <= 2; height++) {
			helper.setBlock(PLACED.above(height), Blocks.STONE);
			helper.assertFalse(item.place(placement).consumesAction(), "an occupied elevated position blocks placement");
			helper.assertValueEqual(stack.getCount(), 1, "failed placement keeps the item");
			helper.assertBlockPresent(Blocks.AIR, PLACED);
			helper.setBlock(PLACED.above(height), Blocks.AIR);
		}
		helper.assertTrue(item.place(placement).consumesAction(), "an unobstructed placement builds both halves");
		helper.assertBlockProperty(PLACED, WardBlock.PART, WardBlock.Part.BASE);
		helper.assertBlockProperty(PLACED.above(), WardBlock.PART, WardBlock.Part.MIDDLE);
		helper.assertBlockProperty(PLACED.above(2), WardBlock.PART, WardBlock.Part.EYE);
		helper.assertTrue(level.getBlockEntity(pos.above()) == null && level.getBlockEntity(pos.above(2)) == null,
			"only the base has an inventory");
		var ward = (WardBlockEntity) level.getBlockEntity(pos);
		helper.assertTrue(ward.canConfigure(oldOwner), "the original placer owns the Ward");
		ward.opals.setItem(0, OpalData.CLEAN.charged().toItem());
		ward.opals.setItem(1, new OpalData(Optional.empty(), List.of(), 27, Optional.empty()).toItem());
		ward.opals.setItem(WardMenu.OUTPUT, OpalData.CLEAN.toItem());
		ward.toggle(WardMenu.HOSTILE);
		helper.assertTrue(level.destroyBlock(pos.above(2), true), "breaking the eye breaks the Ward");
		helper.assertBlockPresent(Blocks.AIR, PLACED);
		helper.assertBlockPresent(Blocks.AIR, PLACED.above());
		helper.assertBlockPresent(Blocks.AIR, PLACED.above(2));
		var drops = level.getEntitiesOfClass(ItemEntity.class, new AABB(pos).inflate(3));
		var wardDrops = drops.stream().filter(drop -> drop.getItem().is(VeldarItems.WARD)).toList();
		helper.assertValueEqual(wardDrops.size(), 1, "exactly one Ward item drops");
		helper.assertValueEqual(drops.stream().map(ItemEntity::getItem).filter(WardBlockEntity::accepts)
			.map(WardBlockEntity::charge).sorted().toList(), List.of(0, 27, OpalData.FULL), "all Opals drop separately with their charge");
		ItemStack recovered = wardDrops.getFirst().getItem().copy();
		drops.forEach(ItemEntity::discard);
		helper.assertTrue(item.place(new BlockPlaceContext(newOwner, InteractionHand.MAIN_HAND, recovered, hit)).consumesAction(),
			"the dropped Ward can be placed by a new owner");
		var moved = (WardBlockEntity) level.getBlockEntity(pos);
		helper.assertTrue(moved.canConfigure(newOwner) && !moved.canConfigure(oldOwner), "ownership follows the new placement");
		helper.assertValueEqual(moved.settings(), 0, "all modes are off after moving");
		helper.assertTrue(moved.opals.isEmpty(), "the moved Ward starts with no Opals");
		for (int height : new int[]{1, 0}) {
			helper.assertTrue(level.destroyBlock(pos.above(height), true), "breaking another segment also breaks the Ward");
			for (int part = 0; part <= 2; part++) helper.assertBlockPresent(Blocks.AIR, PLACED.above(part));
			helper.assertItemEntityCountIs(VeldarItems.WARD, PLACED, 3, 1);
			if (height == 0) break;
			var next = level.getEntitiesOfClass(ItemEntity.class, new AABB(pos).inflate(3)).getFirst();
			var wardStack = next.getItem().copy();
			next.discard();
			helper.assertTrue(item.place(new BlockPlaceContext(newOwner, InteractionHand.MAIN_HAND, wardStack, hit)).consumesAction(),
				"the Ward can be placed again after breaking the middle");
		}
		helper.succeed();
	}

	@GameTest
	public void allSegmentsOpenTheSameOwnedMenu(GameTestHelper helper) {
		var ward = place(helper);
		var conn = TestUtil.connect(helper);
		var player = conn.player();
		player.snapTo(Vec3.atBottomCenterOf(ward.getBlockPos().west(2)));
		ward.initializePlacement(player.getUUID());
		ward.opals.setItem(0, OpalData.CLEAN.charged().toItem());
		var level = helper.getLevel();
		try {
			for (var part : WardBlock.Part.values()) {
				var pos = part.at(ward.getBlockPos());
				var hit = new BlockHitResult(Vec3.atCenterOf(pos), Direction.WEST, pos, false);
				level.getBlockState(pos).useWithoutItem(level, player, hit);
				helper.assertTrue(player.containerMenu instanceof WardMenu, part + " opens the Ward menu");
				var menu = (WardMenu) player.containerMenu;
				helper.assertValueEqual(WardBlockEntity.charge(menu.getSlot(0).getItem()), OpalData.FULL,
					"each segment exposes the base inventory");
				helper.assertTrue(menu.clickMenuButton(player, WardMenu.SPAWN), "each segment configures the same owner settings");
				player.closeContainer();
			}
			helper.assertValueEqual(ward.settings(), WardMenu.SPAWN, "three toggles leave the setting enabled");
		} finally {
			conn.leave();
		}
		helper.succeed();
	}

	@GameTest
	public void depletedOutputMergesToSixteenAndShiftClickCollectsIt(GameTestHelper helper) {
		var ward = place(helper);
		var owner = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		ward.initializePlacement(owner.getUUID());
		var clean = OpalData.CLEAN.toItem();
		ward.opals.setItem(WardMenu.OUTPUT, clean.copyWithCount(15));
		ward.opals.setItem(0, clean.copy());
		ward.opals.setItem(1, clean.copy());
		ward.flushDepleted();
		helper.assertValueEqual(ward.opals.getItem(WardMenu.OUTPUT).getCount(), 16, "matching depleted Opals merge up to sixteen");
		helper.assertTrue(ward.opals.getItem(0).isEmpty(), "the first depleted core enters the stack");
		helper.assertTrue(ItemStack.isSameItemSameComponents(ward.opals.getItem(1), clean), "overflow stays in its input");

		var menu = ward.createMenu(1, owner.getInventory(), owner);
		owner.containerMenu = menu;
		menu.clicked(WardMenu.OUTPUT, 0, ContainerInput.QUICK_MOVE, owner);
		int collected = 0;
		for (int slot = 0; slot < owner.getInventory().getContainerSize(); slot++) {
			ItemStack stack = owner.getInventory().getItem(slot);
			if (ItemStack.isSameItemSameComponents(stack, clean)) collected += stack.getCount();
		}
		helper.assertTrue(ward.opals.getItem(1).isEmpty(), "shift-clicking output makes space for overflow");
		helper.assertValueEqual(collected + ward.opals.getItem(WardMenu.OUTPUT).getCount(), 17, "all depleted Opals are preserved");
		helper.assertTrue(collected >= 16, "shift-click moves the whole visible stack to inventory");
		owner.containerMenu = owner.inventoryMenu;
		helper.succeed();
	}

	@GameTest
	public void ownMenuValidatesSlotsAndSurvivesPersistence(GameTestHelper helper) {
		var ward = arm(helper, WardMenu.NEUTRAL);
		var owner = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		var visitor = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		helper.assertTrue(ward.createMenu(1, owner.getInventory(), owner) == null, "an ownerless ward cannot be configured");
		ward.initializePlacement(owner.getUUID());
		ward.toggle(WardMenu.NEUTRAL);
		var menu = ward.createMenu(1, owner.getInventory(), owner);
		helper.assertTrue(menu != null, "owner can open the ward");
		helper.assertTrue(ward.createMenu(2, visitor.getInventory(), visitor) == null, "guest cannot configure it");
		helper.assertFalse(menu.getSlot(0).mayPlace(Items.QUARTZ.getDefaultInstance()), "non-Opals are rejected");
		helper.assertFalse(menu.getSlot(1).mayPlace(VeldarItems.OPAL.getDefaultInstance()), "depleted Opals cannot power the input");
		helper.assertTrue(menu.getSlot(1).mayPlace(OpalData.CLEAN.charged().toItem()), "charged Opals can power the reserve");
		helper.assertFalse(menu.getSlot(WardMenu.OUTPUT).mayPlace(OpalData.CLEAN.charged().toItem()), "the output slot refuses insertion");
		helper.assertFalse(menu.clickMenuButton(owner, WardMenu.BY_ANY_PLAYER), "closed menu has no authority");
		owner.containerMenu = menu;
		helper.assertFalse(menu.clickMenuButton(owner, WardMenu.SPAWN | WardMenu.HOSTILE), "invalid button cannot set mode bits");
		helper.assertTrue(menu.clickMenuButton(owner, WardMenu.BY_ANY_PLAYER), "owner can change scope independently");
		owner.containerMenu = owner.inventoryMenu;
		tick(helper, ward, WardBlockEntity.PASSIVE_INTERVAL - 1);
		var registries = helper.getLevel().registryAccess();
		var output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, registries);
		ward.saveAdditional(output);
		var restored = new WardBlockEntity(ward.getBlockPos(), ward.getBlockState());
		restored.setLevel(helper.getLevel());
		restored.loadAdditional(TagValueInput.create(ProblemReporter.DISCARDING, registries, output.buildResult()));
		helper.assertValueEqual(restored.settings(), WardMenu.NEUTRAL | WardMenu.BY_ANY_PLAYER, "settings survive reload");
		helper.assertValueEqual(charge(restored, 0), OpalData.FULL, "inventory survives reload");
		tick(helper, restored, 1);
		helper.assertValueEqual(charge(restored, 0), OpalData.FULL - 1, "partial passive timer survives reload");
		helper.succeed();
	}

	private static WardBlockEntity place(GameTestHelper helper) {
		helper.setBlock(PLACED, VeldarBlocks.WARD);
		helper.setBlock(PLACED.above(), VeldarBlocks.WARD.defaultBlockState().setValue(WardBlock.PART, WardBlock.Part.MIDDLE));
		helper.setBlock(PLACED.above(2), VeldarBlocks.WARD.defaultBlockState().setValue(WardBlock.PART, WardBlock.Part.EYE));
		return (WardBlockEntity) helper.getLevel().getBlockEntity(helper.absolutePos(PLACED));
	}

	private static WardBlockEntity arm(GameTestHelper helper, int flags) {
		var ward = place(helper);
		ward.opals.setItem(0, OpalData.CLEAN.charged().toItem());
		ward.toggle(flags);
		return ward;
	}

	private static int charge(WardBlockEntity ward, int slot) {
		return WardBlockEntity.charge(ward.opals.getItem(slot));
	}

	private static void tick(GameTestHelper helper, WardBlockEntity ward, int count) {
		for (int i = 0; i < count; i++) ward.tick(helper.getLevel());
	}
}
