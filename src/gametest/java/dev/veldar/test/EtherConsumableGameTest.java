package dev.veldar.test;

import java.util.List;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.gametest.v1.GameTest;

import dev.veldar.artifact.Artifacts;
import dev.veldar.combat.CombatClock;
import dev.veldar.crystal.CrystalKind;
import dev.veldar.data.ManaGrowth;
import dev.veldar.data.Oskomina;
import dev.veldar.data.VeldarAttachments;
import dev.veldar.item.VeldarItems;
import dev.veldar.mana.ChillService;
import dev.veldar.mana.ManaService;
import dev.veldar.mana.ManaStats;

public final class EtherConsumableGameTest {
	private static final InteractionHand MAIN = InteractionHand.MAIN_HAND;
	private static final InteractionHand OFF = InteractionHand.OFF_HAND;
	private static final long FIRST_TICK = 100_000;

	@GameTest
	public void infusionRecipe(GameTestHelper helper) {
		ResourceKey<Recipe<?>> key = ResourceKey.create(Registries.RECIPE, TestUtil.id("ether_infusion"));
		var recipe = (CraftingRecipe) helper.getLevel().getServer().getRecipeManager().byKey(key).orElseThrow().value();
		var input = CraftingInput.of(3, 2, List.of(new ItemStack(Items.HONEY_BOTTLE), new ItemStack(Items.HONEY_BOTTLE),
			new ItemStack(Items.HONEY_BOTTLE), new ItemStack(CrystalKind.AMBER.shard()), new ItemStack(Items.SUGAR), ItemStack.EMPTY));
		helper.assertTrue(recipe.matches(input, helper.getLevel()), "shapeless recipe accepts the five ingredients");
		var result = recipe.assemble(input);
		helper.assertTrue(result.is(VeldarItems.ETHER_INFUSION) && result.getCount() == 3, "the recipe makes three infusions");
		var remainders = recipe.getRemainingItems(input);
		for (int slot = 0; slot < remainders.size(); slot++) {
			helper.assertTrue(slot < 3 ? remainders.get(slot).is(Items.GLASS_BOTTLE) : remainders.get(slot).isEmpty(),
				"only a honey bottle leaves glass in its own slot: " + slot);
		}
		helper.succeed();
	}

	@GameTest
	public void heldUseInBothHandsAndCombat(GameTestHelper helper) {
		var connected = TestUtil.connect(helper);
		var player = connected.player();
		try {
			player.setGameMode(GameType.SURVIVAL);
			player.setAttached(VeldarAttachments.MANA_GROWTH, ManaGrowth.EMPTY.with(1));
			player.setItemInHand(MAIN, new ItemStack(CrystalKind.AMBER.shard(), 2));
			player.setItemInHand(OFF, new ItemStack(VeldarItems.ETHER_INFUSION));
			helper.assertTrue(Artifacts.data(player.getMainHandItem()) == null && Artifacts.data(player.getOffhandItem()) == null,
				"neither consumable has artifact data");
			ManaService.set(player, 0);
			CombatClock.start(player);
			var movement = player.getAttribute(Attributes.MOVEMENT_SPEED);
			helper.assertTrue(movement.getModifier(ChillService.MOVEMENT) != null, "low Ether applies a cold penalty");

			var block = new BlockPos(2, 1, 3);
			helper.setBlock(block, Blocks.CRAFTING_TABLE);
			var pos = helper.absolutePos(block);
			var click = new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false);
			helper.assertTrue(player.gameMode.useItemOn(player, player.level(), player.getMainHandItem(), MAIN, click).consumesAction()
				&& !player.isUsingItem(), "an interactive block gets the click before the shard");
			player.closeContainer();

			start(helper, player, MAIN, 20);
			tick(player, 19);
			helper.assertTrue(player.isUsingItem() && player.getMainHandItem().getCount() == 2, "one tick short gives nothing");
			player.releaseUsingItem();
			assertCenti(helper, player, 0);
			helper.assertTrue(VeldarAttachments.oskomina(player).entries().isEmpty(), "cancellation leaves no credit mark");

			start(helper, player, MAIN, 20);
			tick(player, 20);
			assertCenti(helper, player, 400);
			helper.assertValueEqual(player.getMainHandItem().getCount(), 1, Component.literal("one shard consumed"));
			helper.assertTrue(movement.getModifier(ChillService.MOVEMENT) != null, "400 hundredths still leaves a chill at reserve 18");

			player.getFoodData().setFoodLevel(10);
			player.addEffect(new MobEffectInstance(MobEffects.WEAKNESS, 200));
			start(helper, player, OFF, 32);
			tick(player, 31);
			assertCenti(helper, player, 400);
			tick(player, 1);
			assertCenti(helper, player, 1600);
			helper.assertTrue(player.getOffhandItem().isEmpty(), "the infusion uses only its own hand and returns no second glass bottle");
			helper.assertValueEqual(player.getMainHandItem().getCount(), 1, Component.literal("other hand untouched"));
			helper.assertValueEqual(player.getFoodData().getFoodLevel(), 12, Component.literal("two food points"));
			helper.assertTrue(player.hasEffect(MobEffects.WEAKNESS), "the infusion has no vanilla status effect");
			helper.assertTrue(movement.getModifier(ChillService.MOVEMENT) == null, "refilling removes the cold immediately");
			helper.assertTrue(CombatClock.inCombat(player), "both consumables completed in combat");
		} finally {
			CombatClock.clear(player);
			connected.leave();
		}
		helper.succeed();
	}

	@GameTest
	public void sharedCapAndFlaskSpace(GameTestHelper helper) {
		var connected = TestUtil.connect(helper);
		var player = connected.player();
		try {
			player.setGameMode(GameType.SURVIVAL);
			player.setAttached(VeldarAttachments.MANA_GROWTH, ManaGrowth.EMPTY.with(1));
			player.setItemInHand(MAIN, new ItemStack(VeldarItems.ETHER_INFUSION, 2));
			ManaService.set(player, 0);
			start(helper, player, MAIN, 32);
			ManaService.fill(player);
			tick(player, 32);
			assertCenti(helper, player, 1800);
			helper.assertTrue(player.getMainHandItem().getCount() == 2
				&& VeldarAttachments.oskomina(player).entries().isEmpty(), "full at completion still spends nothing");
			helper.assertTrue(use(player, MAIN) == InteractionResult.FAIL && !player.isUsingItem(), "full at start refuses to begin");

			ManaService.set(player, 0);
			start(helper, player, MAIN, 32);
			tick(player, 32);
			assertCenti(helper, player, 1200);
			player.setItemInHand(OFF, new ItemStack(CrystalKind.JACINTH.shard(), 2));
			ManaService.set(player, 0);
			start(helper, player, OFF, 20);
			tick(player, 20);
			assertCenti(helper, player, 800);
			helper.assertTrue(use(player, OFF) == InteractionResult.FAIL && player.getOffhandItem().getCount() == 1,
				"another jacinth refuses instead of giving only the last four units of the cap");
			player.setItemInHand(OFF, new ItemStack(CrystalKind.MORION.shard(), 2));
			ManaService.set(player, 1401);
			start(helper, player, OFF, 20);
			tick(player, 20);
			assertCenti(helper, player, 1800);
			var history = VeldarAttachments.oskomina(player);
			helper.assertValueEqual(history.entries().stream().mapToInt(Oskomina.Entry::centi).sum(), 2399,
				Component.literal("the partial flask accounts for exactly 399 hundredths from the shard"));
			helper.assertValueEqual(ManaStats.incomeCenti(player.getUUID(), ManaStats.Income.INFUSION), 1200L,
				Component.literal("infusion income"));
			helper.assertValueEqual(ManaStats.incomeCenti(player.getUUID(), ManaStats.Income.SHARD), 1199L,
				Component.literal("shard income"));

			ManaService.set(player, 1798);
			helper.assertTrue(use(player, OFF) == InteractionResult.FAIL, "two hundredths still exceed the remaining cap");
			ManaService.set(player, 1799);
			start(helper, player, OFF, 20);
			tick(player, 20);
			assertCenti(helper, player, 1800);
			helper.assertTrue(player.getOffhandItem().isEmpty(), "the last hundredth fits exactly");
			ManaService.set(player, 0);
			helper.assertTrue(use(player, MAIN) == InteractionResult.FAIL && player.getMainHandItem().getCount() == 1,
				"the shared cap refuses the infusion without using it");
		} finally {
			connected.leave();
		}
		helper.succeed();
	}

	@GameTest
	@SuppressWarnings("removal")
	public void saturationSurvivesDeathAndRelog(GameTestHelper helper) {
		helper.assertTrue(VeldarAttachments.OSKOMINA.isPersistent() && VeldarAttachments.OSKOMINA.copyOnDeath(),
			"the marks persist and copy on death");
		var server = helper.getLevel().getServer();
		var connected = TestUtil.connect(helper);
		long now = server.overworld().getGameTime();
		var history = Oskomina.EMPTY.withCredit(now, 2400);
		connected.player().setAttached(VeldarAttachments.OSKOMINA, history);
		connected = ManaTestUtil.relog(helper, connected);
		try {
			var player = connected.player();
			player.setGameMode(GameType.SURVIVAL);
			player.setItemInHand(MAIN, new ItemStack(CrystalKind.JACINTH.shard()));
			ManaService.set(player, 0);
			helper.assertValueEqual(VeldarAttachments.oskomina(player), history, Component.literal("same entry after disk-backed relog"));
			helper.assertTrue(use(player, MAIN) == InteractionResult.FAIL, "relog cannot bypass saturation");
		} finally {
			connected.leave();
		}

		ServerPlayer mock = helper.makeMockServerPlayerInLevel();
		try {
			mock.setAttached(VeldarAttachments.OSKOMINA, history);
			mock = server.getPlayerList().respawn(mock, false, Entity.RemovalReason.KILLED);
			helper.assertValueEqual(VeldarAttachments.oskomina(mock), history, Component.literal("same entry after death"));
		} finally {
			server.getPlayerList().remove(mock);
		}
		helper.succeed();
	}

	@GameTest
	public void rollingWindowBoundary(GameTestHelper helper) {
		var history = Oskomina.EMPTY.withCredit(FIRST_TICK, 400).withCredit(FIRST_TICK + 500, 800)
			.withCredit(FIRST_TICK + 1500, 1200);
		var reloaded = TestUtil.nbtRoundTrip(helper, Oskomina.CODEC, history);
		helper.assertValueEqual(reloaded.waitTicks(FIRST_TICK + 5999, 400), 1L, Component.literal("first credit almost expired"));
		helper.assertValueEqual(reloaded.waitTicks(FIRST_TICK + 6000, 400), 0L, Component.literal("first credit expires after 6000"));
		helper.assertValueEqual(reloaded.waitTicks(FIRST_TICK + 6000, 1200), 500L,
			Component.literal("another credit must expire before an infusion fits"));
		helper.assertValueEqual(reloaded.waitTicks(FIRST_TICK + 6500, 1200), 0L, Component.literal("the exact boundary fits"));
		helper.assertValueEqual(reloaded.waitTicks(FIRST_TICK + 6500, 2400), 1000L,
			Component.literal("the window itself ends at the newest entry"));
		helper.assertValueEqual(Oskomina.countdown(3799), "3:10", Component.literal("the visible countdown rounds up"));
		helper.succeed();
	}

	private static void start(GameTestHelper helper, ServerPlayer player, InteractionHand hand, int ticks) {
		helper.assertTrue(use(player, hand).consumesAction(), "item use began in " + hand);
		helper.assertTrue(player.isUsingItem() && player.getUsedItemHand() == hand, "active hand is " + hand);
		helper.assertValueEqual(player.getUseItemRemainingTicks(), ticks, Component.literal("hold length"));
	}

	private static InteractionResult use(ServerPlayer player, InteractionHand hand) {
		return player.gameMode.useItem(player, player.level(), player.getItemInHand(hand), hand);
	}

	private static void tick(ServerPlayer player, int ticks) {
		for (int tick = 0; tick < ticks; tick++) player.doTick();
	}

	private static void assertCenti(GameTestHelper helper, ServerPlayer player, int expected) {
		helper.assertValueEqual(ManaService.centi(player), expected, Component.literal("Ether in the flask"));
	}
}
