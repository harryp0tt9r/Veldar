package dev.veldar.test;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.UUID;

import dev.veldar.Veldar;
import dev.veldar.access.AccessService;
import dev.veldar.artifact.Artifacts;
import dev.veldar.artifact.OpalData;
import dev.veldar.crafting.FoundryBlockEntity;
import dev.veldar.crafting.WorkbenchMenu;
import dev.veldar.crucible.CrucibleBlockEntity;
import dev.veldar.crucible.CrucibleLayout;
import dev.veldar.crystal.CrystalKind;
import dev.veldar.data.MasterRegistry;
import dev.veldar.data.VeldarAttachments;
import dev.veldar.drought.Drought;
import dev.veldar.item.VeldarBlocks;
import dev.veldar.item.VeldarCreativeTab;
import dev.veldar.item.VeldarItems;
import dev.veldar.izbornik.Izbornik;
import dev.veldar.izbornik.ResearchTableMenu;
import dev.veldar.mana.ManaService;
import dev.veldar.rite.crucible.CrucibleRiteService;
import dev.veldar.rite.crucible.SmallCrucibleRites;
import dev.veldar.ritual.Rituals;
import dev.veldar.shrine.DryWindSpirit;
import dev.veldar.shrine.MasterImprint;
import dev.veldar.shrine.ShrineTrials;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.NbtOps;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

public final class MasterForgeGameTest {
	private static final BlockPos FOUNDRY = new BlockPos(2, 1, 2);
	private static final BlockPos CHARGER = new BlockPos(2, 1, 4);
	private static final BlockPos CENTER = new BlockPos(5, 1, 5);
	private static final int FUEL = 3;
	private static final int OUTPUT = 4;
	private static final Identifier MASTER = Veldar.id("dry_wind");

	@GameTest(maxTicks = 1120, environment = "veldar-test:master_forge")
	public void castsTwiceAndJoinsChargedOpalInSurvival(GameTestHelper helper) {
		var owner = TestUtil.connect(helper);
		var other = TestUtil.connect(helper);
		var player = owner.player();
		prepare(helper, player);
		prepare(helper, other.player());
		var level = helper.getLevel();
		var arena = CENTER.north(2);
		var vault = CENTER.west(2);
		helper.setBlock(arena.below(), Blocks.STONE);
		var spawn = helper.absolutePos(arena);
		ShrineTrials.placeDemoSite(level, spawn, spawn, helper.absolutePos(vault), MASTER);
		helper.runAfterDelay(25, () -> {
			var spirit = level.getEntitiesOfClass(DryWindSpirit.class, new AABB(spawn).inflate(3), DryWindSpirit::isAlive)
				.stream().findFirst().orElseThrow();
			spirit.setHealth(1);
			helper.assertTrue(spirit.hurtServer(level, level.damageSources().playerAttack(player), 12)
				&& !spirit.isAlive(), "the smith earns the key by defeating the shrine spirit");
			var key = player.getInventory().getNonEquipmentItems().stream()
				.filter(stack -> !stack.is(MasterImprint.ITEM) && MASTER.equals(stack.get(MasterImprint.MASTER)))
				.findFirst().orElseThrow();
			var ingot = new ItemStack(Items.NETHERITE_INGOT);
			helper.assertTrue(craft(helper, 2, 2, key, ingot, ingot, ItemStack.EMPTY).isEmpty(), "a key cannot replace an imprint");
			var inventory = player.getInventory();
			int keySlot = inventory.findSlotMatchingItem(key);
			player.setItemInHand(InteractionHand.MAIN_HAND, inventory.removeItem(keySlot, 1));
			helper.assertTrue(CrucibleTestUtil.click(helper, player, vault).consumesAction(), "the earned key opens the vault");
			var imprint = player.getMainHandItem();
			helper.assertTrue(imprint.is(MasterImprint.ITEM) && imprint.getCount() == 1, "the vault gives one imprint");
			player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
			castAndAssemble(helper, owner, other, imprint);
		});
	}

	private static void castAndAssemble(GameTestHelper helper, TestUtil.Connected owner, TestUtil.Connected other, ItemStack earnedImprint) {
		var player = owner.player();
		var regs = TestUtil.regs(helper);
		var ops = regs.createSerializationContext(NbtOps.INSTANCE);
		ItemStack legacy = new ItemStack(MasterImprint.ITEM);
		legacy.set(MasterImprint.MASTER, MASTER);
		ItemStack imprint = ItemStack.CODEC.parse(ops, ItemStack.CODEC.encodeStart(ops, legacy).getOrThrow()).getOrThrow();
		var ingot = new ItemStack(Items.NETHERITE_INGOT);
		helper.assertTrue(craft(helper, 2, 2, imprint, ingot, ItemStack.EMPTY, ItemStack.EMPTY).isEmpty(), "one ingot is insufficient");
		helper.assertTrue(craft(helper, 2, 2, new ItemStack(MasterImprint.ITEM), ingot, ingot, ItemStack.EMPTY).isEmpty(),
			"an imprint without a master cannot make a mold");
		ItemStack unsupported = imprint.copy();
		unsupported.set(MasterImprint.MASTER, Veldar.id("iron_heart"));
		helper.assertTrue(craft(helper, 2, 2, unsupported, ingot, ingot, ItemStack.EMPTY).isEmpty(), "other imprints stay intact");
		ItemStack mold = craft(helper, 2, 2, earnedImprint, ingot, ingot, ItemStack.EMPTY);
		helper.assertTrue(ItemStack.matches(mold, craft(helper, 2, 2, imprint, ingot, ingot, ItemStack.EMPTY)),
			"an old imprint yields the same mold as the earned one");
		helper.assertTrue(mold.is(VeldarItems.MASTER_MOLD) && MASTER.equals(mold.get(MasterImprint.MASTER)), "mold copies the imprint ID");

		helper.setBlock(FOUNDRY, VeldarBlocks.SMALL_FOUNDRY);
		var foundry = helper.getBlockEntity(FOUNDRY, FoundryBlockEntity.class);
		var creativeMold = creativeItems(helper).stream().filter(stack -> stack.is(VeldarItems.MASTER_MOLD)).findFirst().orElseThrow();
		helper.assertTrue(ItemStack.matches(mold, creativeMold), "the creative mold has exactly the crafted components");
		foundry.setItem(2, mold);
		foundry.setItem(0, new ItemStack(VeldarItems.VELADIUM_INGOT, 2));
		foundry.setItem(FUEL, new ItemStack(Items.COAL));
		foundry.setItem(OUTPUT, new ItemStack(Items.STONE));

		helper.setBlock(CHARGER, VeldarBlocks.CRYSTAL_CHARGER);
		ItemStack opal = makeOpal(helper, player);
		Component name = Component.literal("Trial opal");
		opal.set(DataComponents.CUSTOM_NAME, name);
		player.setItemInHand(InteractionHand.MAIN_HAND, opal);
		helper.assertTrue(CrucibleTestUtil.click(helper, player, CHARGER).consumesAction(), "ordinary charger accepts the crafted opal");
		helper.assertTrue(player.getMainHandItem().isEmpty(), "charger took one opal");
		ItemStack hilt = craft(helper, 2, 2, new ItemStack(Items.LEATHER), new ItemStack(Items.STICK), new ItemStack(Items.IRON_INGOT), ItemStack.EMPTY);
		helper.assertTrue(hilt.is(VeldarItems.SWORD_HILT), "ordinary table makes the hilt");
		helper.runAfterDelay(25, () -> {
			helper.assertTrue(foundry.getItem(FUEL).is(Items.COAL) && foundry.getItem(0).getCount() == 2,
				"blocked output preserves fuel and both ingredients");
			foundry.removeItem(OUTPUT, 1);
		});
		helper.runAfterDelay(440, () -> {
			helper.assertTrue(ItemStack.matches(mold, foundry.getItem(2)), "the same mold survived two casts");
			helper.assertTrue(foundry.getItem(0).isEmpty() && foundry.getItem(FUEL).isEmpty(), "two ingots and one coal supplied both casts");
			ItemStack blanks = foundry.removeItem(OUTPUT, 2);
			helper.assertTrue(blanks.is(VeldarItems.MASTER_BLANK) && MASTER.equals(blanks.get(MasterImprint.MASTER))
				&& blanks.getCount() == 2, "both blanks retain the master ID");
			CrucibleTestUtil.click(helper, player, CHARGER);
			ItemStack charged = player.getInventory().getNonEquipmentItems().stream().filter(stack -> stack.is(VeldarItems.OPAL)).findFirst().orElseThrow();
			var core = OpalData.fromItem(charged);
			helper.assertTrue(core.charge() == OpalData.FULL && core.name().orElseThrow().equals(name), "charger preserves the Opal name");
			runRites(helper, owner, other, blanks, hilt, charged);
		});
	}

	private static ItemStack makeOpal(GameTestHelper helper, ServerPlayer player) {
		var table = new BlockPos(3, 1, 4);
		var workbench = new BlockPos(3, 1, 3);
		helper.setBlock(table, Izbornik.TABLE);
		helper.setBlock(workbench, VeldarBlocks.MAGICAL_WORKBENCH);
		player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_PICKAXE));
		var samples = new EnumMap<CrystalKind, ItemStack>(CrystalKind.class);
		for (CrystalKind crystal : CrystalKind.values()) {
			ItemStack mined = new ItemStack(crystal.shard(), 0);
			while (mined.getCount() < 6) mined.grow(CraftingStationsGameTest.mineDruse(helper, player, crystal).getCount());
			samples.put(crystal, mined);
		}
		player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
		helper.assertTrue(CrucibleTestUtil.click(helper, player, table).consumesAction(), "open the research table");
		var research = (ResearchTableMenu) player.containerMenu;
		research.getSlot(ResearchTableMenu.BOOK_SLOT).set(new ItemStack(Izbornik.BOOK));
		int slot = ResearchTableMenu.FIRST_SAMPLE;
		for (ItemStack mined : samples.values()) research.getSlot(slot++).set(mined.split(1));
		helper.assertTrue(research.clickMenuButton(player, ResearchTableMenu.STUDY_BUTTON), "study the five mined crystal types");
		player.closeContainer();

		player.openMenu((MenuProvider) helper.getLevel().getBlockEntity(helper.absolutePos(workbench))).orElseThrow();
		var menu = (WorkbenchMenu) player.containerMenu;
		ManaService.set(player, 500);
		List<ItemStack> cut = new ArrayList<>();
		for (ItemStack mined : samples.values()) {
			int studySample = player.getInventory().findSlotMatchingItem(mined);
			ItemStack grid = player.getInventory().removeItem(studySample, 1);
			menu.getSlot(WorkbenchMenu.CRAFTING_START).set(grid);
			menu.getSlot(WorkbenchMenu.CRYSTAL_START).set(mined.split(5));
			menu.broadcastChanges();
			helper.assertValueEqual(menu.priceCenti(), 100, "one Ether per cut");
			ItemStack stone = menu.quickMoveStack(player, WorkbenchMenu.MAGIC_RESULT);
			helper.assertTrue(!stone.isEmpty() && !menu.getSlot(WorkbenchMenu.CRAFTING_START).hasItem()
				&& !menu.getSlot(WorkbenchMenu.CRYSTAL_START).hasItem(), "the cut consumes six shards");
			int cutSlot = player.getInventory().findSlotMatchingItem(stone);
			cut.add(player.getInventory().removeItem(cutSlot, 1));
		}
		helper.assertValueEqual(ManaService.centi(player), 0, "the five cuts cost exactly five Ether");
		player.closeContainer();
		cut.add(ItemStack.EMPTY);
		return craft(helper, 3, 2, cut.toArray(ItemStack[]::new));
	}

	private static void runRites(GameTestHelper helper, TestUtil.Connected owner, TestUtil.Connected other,
			ItemStack blanks, ItemStack hilt, ItemStack core) {
		var player = owner.player();
		helper.setBlock(CENTER, VeldarBlocks.CRUCIBLE);
		for (BlockPos offset : CrucibleLayout.SMALL.pedestals()) helper.setBlock(CENTER.offset(offset), VeldarBlocks.PEDESTAL);
		var crucible = CrucibleTestUtil.crucible(helper, CENTER);
		var north = CrucibleTestUtil.pedestal(helper, CENTER.north(2));
		var south = CrucibleTestUtil.pedestal(helper, CENTER.south(2));
		helper.assertTrue(crucible.placeOrdinaryItem(blanks), "blank takes the center slot");
		helper.assertTrue(north.placeItem(hilt.copy()), "hilt takes a pedestal");
		helper.assertFalse(SmallCrucibleRites.start(player, crucible), "missing Opal refuses the rite");
		ItemStack uncharged = new ItemStack(VeldarItems.OPAL);
		helper.assertTrue(south.placeItem(uncharged), "uncharged Opal can sit on a pedestal");
		helper.assertFalse(SmallCrucibleRites.start(player, crucible), "uncharged Opal refuses the rite");
		helper.assertTrue(south.takeItem().is(VeldarItems.OPAL) && north.getItem().is(VeldarItems.SWORD_HILT)
			&& crucible.getItem().is(VeldarItems.MASTER_BLANK), "refusals preserve every item");
		var registry = TestUtil.registry(helper);
		var prior = registry.entry(MASTER);
		var initialCount = registry.instances(MASTER).size();
		var charged = OpalData.fromItem(core);
		helper.assertTrue(south.placeItem(core), "charged Opal takes a pedestal");
		player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
		player.setShiftKeyDown(true);
		helper.assertTrue(CrucibleTestUtil.click(helper, player, CENTER).consumesAction(), "sneak-use starts the rite");
		player.setShiftKeyDown(false);
		helper.assertFalse(SmallCrucibleRites.start(other.player(), crucible), "another owner cannot start a second rite on the same inputs");
		helper.assertTrue(north.takeItem().isEmpty(), "the active rite locks its offerings");
		helper.assertTrue(registry.instances(MASTER).size() == initialCount, "no instance is issued before completion");
		helper.runAfterDelay(205, () -> {
			var sword = crucible.getItem();
			var data = Artifacts.data(sword);
			helper.assertTrue(sword.is(VeldarItems.DRY_WIND) && data != null && data.master().orElseThrow().equals(MASTER)
				&& data.stage() == 1, "the ritual creates the master item at stage I");
			var entry = AccessService.originalMasterEntry(sword, data, registry);
			helper.assertTrue(entry != null && entry.isOwner(player.getUUID()) && entry.opal().orElseThrow().equals(charged),
				"registry agrees on the original instance, owner and slotted Opal");
			helper.assertTrue(north.getItem().isEmpty() && south.getItem().isEmpty(), "both offerings were spent exactly once");
			helper.assertFalse(crucible.placeOrdinaryItem(blanks), "occupied output preserves the next blank");
			helper.assertTrue(crucible.takeItem(other.player().getUUID(), false).isEmpty(), "result is private to the assembling owner");
			var ops = TestUtil.regs(helper).createSerializationContext(NbtOps.INSTANCE);
			var saved = MasterRegistry.CODEC.parse(ops, MasterRegistry.CODEC.encodeStart(ops, registry).getOrThrow()).getOrThrow();
			var blockTag = crucible.saveWithFullMetadata(TestUtil.regs(helper));
			var reloaded = (CrucibleBlockEntity) BlockEntity.loadStatic(crucible.getBlockPos(),
				crucible.getBlockState(), blockTag, TestUtil.regs(helper));
			helper.assertTrue(reloaded != null && entry.equals(AccessService.originalMasterEntry(reloaded.getItem(), data, saved)),
				"block and registry serialization preserve the same original");
			for (int slot = 0; slot < Inventory.INVENTORY_SIZE; slot++) {
				player.getInventory().setItem(slot, new ItemStack(Items.STICK, 64));
			}
			CrucibleTestUtil.click(helper, player, CENTER);
			helper.assertTrue(ItemStack.matches(crucible.getItem(), sword)
				&& player.getInventory().countItem(VeldarItems.DRY_WIND) == 0, "the full inventory leaves the original in the center");
			player.getInventory().clearContent();
			player.setItemInHand(InteractionHand.MAIN_HAND, crucible.takeItem(player.getUUID(), false).orElseThrow());
			ManaService.fill(player);
			var target = helper.spawn(EntityTypes.ZOMBIE, CENTER.east(2));
			target.setNoAi(true);
			target.setPersistenceRequired();
			target.getAttribute(Attributes.MAX_HEALTH).setBaseValue(100);
			target.setHealth(100);
			helper.runAfterDelay(30, () -> {
				prepare(helper, player);
				DroughtGameTest.set(player, 100);
				float attackCharge = player.getAttackStrengthScale(.5F);
				player.attack(target);
				helper.assertTrue(Drought.stacks(target) == 1 && Drought.paidBy(target, player),
					"stage I Drought takes effect. Charge=" + attackCharge + ", target health=" + target.getHealth()
						+ ", stacks=" + Drought.stacks(target) + ", ether=" + ManaService.centi(player));
				target.discard();
				var held = player.getMainHandItem();
				helper.assertTrue(crucible.placeItem(helper.getLevel(), player.getUUID(), held), "the forged sword enters the growth rite");
				grow(helper, player, data.instance(), () -> {
					if (registry.entry(MASTER) != null && registry.entry(MASTER).instance().equals(entry.instance())) registry.restore(MASTER, prior);
					else registry.discardAdditional(MASTER, entry.instance());
					owner.leave();
					other.leave();
				});
			});
		});
	}

	@GameTest(maxTicks = 245, environment = "veldar-test:master_forge")
	public void forgingAnExistingMasterKeepsTheEarlierOriginal(GameTestHelper helper) {
		var player = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		prepare(helper, player);
		var registry = TestUtil.registry(helper);
		var prior = registry.entry(MASTER);
		var legacy = prior == null ? dev.veldar.master.MasterService.issue(helper.getLevel().getServer(),
			TestUtil.def("dry_wind"), TestUtil.player()).orElseThrow().entry() : prior;
		var creative = creativeItems(helper);
		var blank = creative.stream().filter(stack -> stack.is(VeldarItems.MASTER_BLANK)).findFirst().orElseThrow();
		helper.setBlock(CENTER, VeldarBlocks.CRUCIBLE);
		for (BlockPos offset : CrucibleLayout.SMALL.pedestals()) helper.setBlock(CENTER.offset(offset), VeldarBlocks.PEDESTAL);
		var crucible = CrucibleTestUtil.crucible(helper, CENTER);
		helper.assertTrue(crucible.placeOrdinaryItem(blank), "second blank is in the cup");
		var north = CrucibleTestUtil.pedestal(helper, CENTER.north(2));
		var south = CrucibleTestUtil.pedestal(helper, CENTER.south(2));
		north.placeItem(creative.stream().filter(stack -> stack.is(VeldarItems.SWORD_HILT)).findFirst().orElseThrow());
		var wrongType = OpalData.CLEAN.charged().withTuning(Veldar.id("axe"), Veldar.id("test"));
		south.placeItem(wrongType.toItem());
		helper.assertFalse(SmallCrucibleRites.start(player, crucible), "an Opal tuned for another item type cannot be inserted");
		helper.assertTrue(OpalData.fromItem(south.takeItem()).equals(wrongType), "refusal leaves the incompatible Opal intact");
		south.placeItem(creative.stream().filter(stack -> stack.is(VeldarItems.OPAL)
			&& OpalData.fromItem(stack).charge() == OpalData.FULL).findFirst().orElseThrow());
		helper.assertTrue(SmallCrucibleRites.start(player, crucible), "creative inputs forge without replacing an earlier original");
		helper.runAfterDelay(205, () -> {
			var sword = crucible.getItem();
			var data = Artifacts.data(sword);
			try {
				helper.assertTrue(data != null && !data.instance().equals(legacy.instance()), "new sword has an independent UUID");
				helper.assertTrue(legacy.equals(registry.entry(MASTER, legacy.instance())), "original registry entry remains identical");
				helper.assertTrue(registry.entry(MASTER, data.instance()).isOwner(player.getUUID()), "the new sword has its own owner");
				helper.succeed();
			} finally {
				if (data != null) registry.discardAdditional(MASTER, data.instance());
				if (prior == null && legacy.equals(registry.entry(MASTER))) registry.restore(MASTER, null);
			}
		});
	}

	private static void grow(GameTestHelper helper, ServerPlayer player, UUID instance, Runnable cleanup) {
		var crucible = CrucibleTestUtil.crucible(helper, CENTER);
		var offsets = CrucibleLayout.LARGE.pedestals();
		for (BlockPos offset : offsets) helper.setBlock(CENTER.offset(offset), VeldarBlocks.PEDESTAL);
		for (BlockPos offset : CrucibleLayout.LARGE.corners()) helper.setBlock(CENTER.offset(offset), VeldarBlocks.CRUCIBLE_STABILIZER);
		var rite = Rituals.stage2(MASTER).orElseThrow();
		int slot = 0;
		for (var requirement : rite.requirements()) {
			ItemStack offering = CrucibleIntegrationGameTest.shippedStack(requirement, player);
			while (!offering.isEmpty()) {
				int oppositePairs = offsets.size() / 2;
				int position = slot / 2 + slot % 2 * oppositePairs;
				var pedestal = CrucibleTestUtil.pedestal(helper, CENTER.offset(offsets.get(position)));
				slot++;
				helper.assertTrue(pedestal.placeItem(offering), "place one authentic growth offering");
			}
		}
		player.setAttached(VeldarAttachments.MANA_GROWTH, CrucibleIntegrationGameTest.reserve30Growth());
		ManaService.fill(player);
		helper.assertTrue(CrucibleRiteService.start(player, crucible), "the forged sword starts its existing promotion");
		helper.runAfterDelay(330, () -> {
			try {
				var data = Artifacts.data(crucible.getItem());
				helper.assertTrue(data != null && data.instance().equals(instance) && data.stage() == 2,
					"the same forged artifact reaches stage II");
				helper.succeed();
			} finally {
				cleanup.run();
			}
		});
	}

	private static List<ItemStack> creativeItems(GameTestHelper helper) {
		var tab = BuiltInRegistries.CREATIVE_MODE_TAB.getValueOrThrow(VeldarCreativeTab.KEY);
		tab.buildContents(new CreativeModeTab.ItemDisplayParameters(helper.getLevel().enabledFeatures(), true, TestUtil.regs(helper)));
		return tab.getDisplayItems().stream().map(ItemStack::copy).toList();
	}

	private static ItemStack craft(GameTestHelper helper, int width, int height, ItemStack... items) {
		var level = helper.getLevel();
		var input = CraftingInput.of(width, height, List.of(items));
		return level.getServer().getRecipeManager().getRecipeFor(RecipeType.CRAFTING, input, level)
			.map(holder -> holder.value().assemble(input)).orElse(ItemStack.EMPTY);
	}

	private static void prepare(GameTestHelper helper, ServerPlayer player) {
		player.setGameMode(GameType.SURVIVAL);
		player.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
		var stand = helper.absoluteVec(Vec3.atBottomCenterOf(CENTER.east()));
		player.snapTo(stand.x(), stand.y(), stand.z());
	}
}
