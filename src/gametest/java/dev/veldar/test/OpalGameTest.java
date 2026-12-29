package dev.veldar.test;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import net.fabricmc.fabric.api.gametest.v1.GameTest;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.Container;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.block.Blocks;

import dev.veldar.Veldar;
import dev.veldar.artifact.Artifacts;
import dev.veldar.artifact.OpalData;
import dev.veldar.crafting.WorkbenchMenu;
import dev.veldar.item.VeldarBlocks;
import dev.veldar.item.VeldarComponents;
import dev.veldar.item.VeldarItems;
import dev.veldar.mana.ManaService;
import dev.veldar.master.MasterService;
import dev.veldar.power.LoadoutService;
import dev.veldar.rumble.Radunitsa;
import dev.veldar.rumble.WideDig;

public final class OpalGameTest {
	private static final BlockPos STATION = new BlockPos(3, 1, 3);
	private static final int GRID = WorkbenchMenu.CRAFTING_START;
	private static final int RESULT = WorkbenchMenu.MAGIC_RESULT;

	@GameTest
	public void ordinaryRecipes(GameTestHelper helper) {
		var level = helper.getLevel();
		var recipes = level.recipeAccess();
		var crystals = new ArrayList<>(List.of(new ItemStack(VeldarItems.CUT_AMBER), new ItemStack(VeldarItems.CUT_SERPENTINE),
			new ItemStack(VeldarItems.CUT_ROCK_CRYSTAL), new ItemStack(VeldarItems.CUT_JACINTH), new ItemStack(VeldarItems.CUT_MORION),
			ItemStack.EMPTY));
		var cleanInput = CraftingInput.of(3, 2, crystals);
		var opal = recipes.getRecipeFor(RecipeType.CRAFTING, cleanInput, level).orElseThrow().value().assemble(cleanInput);
		helper.assertTrue(opal.is(VeldarItems.OPAL) && opal.getCount() == 1, "five cut kinds give one Opal");
		helper.assertValueEqual(OpalData.fromItem(opal), OpalData.CLEAN, "the crafted Opal is clean and discharged");
		var drained = OpalData.CLEAN.toItem();
		var charged = OpalData.CLEAN.charged().toItem();
		helper.assertValueEqual(opal.getMaxStackSize(), 16, "discharged Opals stack to sixteen");
		helper.assertValueEqual(charged.getMaxStackSize(), 16, "charged Opals stack to sixteen");
		helper.assertTrue(ItemStack.isSameItemSameComponents(opal, drained), "blank spent and crafted cores can stack");
		helper.assertFalse(ItemStack.isSameItemSameComponents(opal, charged), "different charges cannot stack");
		crystals.set(4, crystals.getFirst().copy());
		var opalRecipe = recipes.byKey(ResourceKey.create(Registries.RECIPE, Veldar.id("opal"))).orElseThrow();
		var shapeless = (net.minecraft.world.item.crafting.CraftingRecipe) opalRecipe.value();
		helper.assertFalse(shapeless.matches(CraftingInput.of(3, 2, crystals), level), "duplicate colors do not count");

		var ingot = new ItemStack(Items.IRON_INGOT);
		var stick = new ItemStack(Items.STICK);
		var tongsInput = CraftingInput.of(3, 3, List.of(ingot, ItemStack.EMPTY, ingot.copy(), ItemStack.EMPTY,
			new ItemStack(Items.IRON_NUGGET), ItemStack.EMPTY, stick, ItemStack.EMPTY, stick.copy()));
		var tongs = recipes.getRecipeFor(RecipeType.CRAFTING, tongsInput, level).orElseThrow().value().assemble(tongsInput);
		helper.assertTrue(tongs.is(VeldarItems.OPAL_TONGS) && tongs.getMaxDamage() == 32, "specified shape produces 32-use tongs");
		helper.succeed();
	}

	@GameTest
	public void chestPickupReconcilesLegacyCoreOnInventoryTick(GameTestHelper helper) {
		helper.setBlock(STATION, Blocks.CHEST);
		var chest = helper.getLevel().getBlockEntity(helper.absolutePos(STATION));
		TestUtil.withMasters(helper, () -> {
			var connection = TestUtil.connect(helper);
			try {
				var player = connection.player();
				var gear = TestUtil.master(helper, "earth_rumble", player.nameAndId(), 2);
				var identity = Artifacts.data(gear).instance();
				var notch = Artifacts.notches(gear);
				var registry = TestUtil.registry(helper);
				registry.addTuning(Veldar.id("earth_rumble"), identity, WideDig.POWER);
				gear.remove(VeldarComponents.OPAL);
				((Container) chest).setItem(0, TestUtil.roundTripNbt(helper, gear));
				player.openMenu((MenuProvider) chest).orElseThrow();
				helper.assertTrue(player.containerMenu.quickMoveStack(player, 0).is(gear.getItem()), "the legacy item is taken from a regular chest");
				var picked = player.getInventory().getNonEquipmentItems().stream().filter(stack -> stack.is(gear.getItem())).findFirst().orElseThrow();
				helper.assertFalse(picked.has(VeldarComponents.OPAL), "chest saves carry no migrated snapshot");
				player.getInventory().tick();
				var opal = picked.get(VeldarComponents.OPAL);
				helper.assertTrue(opal != null && opal.charge() == OpalData.FULL && opal.tuning().equals(List.of(WideDig.POWER)),
					"normal inventory ticking projects the installed, charged Opal");
				helper.assertValueEqual(Artifacts.data(picked).instance(), identity, "inventory migration keeps the instance");
				helper.assertValueEqual(Artifacts.notches(picked), notch, "inventory migration keeps notches");
				player.getInventory().tick();
				helper.assertValueEqual(picked.get(VeldarComponents.OPAL), opal, "a second tick leaves the same core");
			} finally {
				connection.leave();
			}
		}, "earth_rumble");
		helper.succeed();
	}

	@GameTest
	public void socketTransactionsAndEffects(GameTestHelper helper) {
		helper.setBlock(STATION, VeldarBlocks.MAGICAL_WORKBENCH);
		var master = Veldar.id("earth_rumble");
		var registry = TestUtil.registry(helper);
		var saved = registry.instances(master);
		TestUtil.withMasters(helper, () -> {
			var connection = TestUtil.connect(helper);
			try {
				var player = connection.player();
				var server = helper.getLevel().getServer();
				var gear = TestUtil.master(helper, master.getPath(), player.nameAndId(), 3);
				var identity = Artifacts.data(gear).instance();
				var notches = Artifacts.notches(gear);
				MasterService.promote(server, master, WideDig.POWER, MasterService.PromoteSource.ADMIN, false);
				MasterService.promote(server, master, Radunitsa.POWER, MasterService.PromoteSource.ADMIN, false);
				MasterService.promote(server, master, Veldar.id("radunitsa_absorb"), MasterService.PromoteSource.ADMIN, false);
				var tuned = registry.entry(master, identity);
				var named = new OpalData(tuned.opal().orElseThrow().type(), tuned.opal().orElseThrow().tuning(), 0,
					Optional.of(Component.literal("Family Opal")));
				helper.assertTrue(registry.changeOpal(master, tuned, Optional.of(named)), "the fixture starts with a discharged tuned core");
				player.setItemSlot(EquipmentSlot.MAINHAND, gear.copy());
				helper.assertTrue(LoadoutService.sounding(player, WideDig.POWER) != null, "discharged core enables a tuning");
				player.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);

				var station = (MenuProvider) helper.getLevel().getBlockEntity(helper.absolutePos(STATION));
				player.openMenu(station).orElseThrow();
				var menu = (WorkbenchMenu) player.containerMenu;
				var tongs = new ItemStack(VeldarItems.OPAL_TONGS);
				tongs.setDamageValue(31);
				int gearSlot = GRID + 7;
				int tongsSlot = GRID + 2;
				helper.assertTrue(menu.getSlot(gearSlot).mayPlace(gear), "the working grid accepts the master");
				menu.getSlot(gearSlot).set(gear);
				menu.getSlot(tongsSlot).set(tongs);
				menu.broadcastChanges();
				helper.assertValueEqual(OpalData.fromItem(menu.getSlot(RESULT).getItem()), named, "removal previews the actual Opal");
				player.closeContainer();
				player.openMenu(station).orElseThrow();
				menu = (WorkbenchMenu) player.containerMenu;
				helper.assertTrue(ItemStack.matches(menu.getSlot(tongsSlot).getItem(), tongs), "closing leaves inputs as placed");
				helper.assertTrue(registry.entry(master, identity).opal().isPresent(), "closing does not remove a core");

				ManaService.set(player, 400);
				for (int slot = 0; slot < 36; slot++) player.getInventory().setItem(slot, new ItemStack(Items.COBBLESTONE, 64));
				helper.assertTrue(menu.quickMoveStack(player, RESULT).isEmpty(), "shift-click into full inventory is refused");
				helper.assertValueEqual(tongs.getDamageValue(), 31, "failed take leaves the last use intact");
				helper.assertTrue(registry.entry(master, identity).opal().isPresent(), "failed take leaves the core installed");
				player.getInventory().clearContent();
				menu.broadcastChanges();
				int published = menu.getStateId();
				var spare = new ItemStack(VeldarItems.OPAL_TONGS);
				menu.getSlot(tongsSlot).set(spare);
				helper.assertFalse(menu.acceptsResultPacket(player, published), "changing only tongs invalidates the same result");
				menu.getSlot(tongsSlot).set(tongs);
				menu.broadcastChanges();
				var taken = menu.quickMoveStack(player, RESULT);
				helper.assertValueEqual(OpalData.fromItem(taken), named, "shift takes the named core exactly once");
				helper.assertTrue(menu.getSlot(tongsSlot).getItem().isEmpty(), "the last use breaks the tongs");
				var bare = menu.getSlot(gearSlot).getItem();
				helper.assertValueEqual(Artifacts.data(bare).instance(), identity, "the gear remains in the same slot");
				helper.assertValueEqual(Artifacts.data(bare).stage(), 3, "removal preserves stage");
				helper.assertValueEqual(Artifacts.notches(bare), notches, "removal preserves notches");
				helper.assertFalse(bare.has(VeldarComponents.OPAL), "removal clears the stack snapshot");
				helper.assertTrue(menu.quickMoveStack(player, RESULT).isEmpty(), "repeat cannot deliver another Opal");
				player.setItemSlot(EquipmentSlot.MAINHAND, bare.copy());
				helper.assertTrue(LoadoutService.rebuild(player).sounding().isEmpty(), "no active or passive master powers without a core");
				helper.assertTrue(LoadoutService.get(player).entries().stream().noneMatch(entry ->
					LoadoutService.tuningAvailable(bare, entry.grant(), registry)),
					"the live dispatcher gate also rejects the empty socket");
				player.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);

				var recipient = MasterService.issueAdditional(server, TestUtil.def(master.getPath()), player.nameAndId(), 2);
				var recipientId = recipient.entry().instance();
				helper.assertTrue(registry.changeOpal(master, recipient.entry(), Optional.empty()),
					"the receiving item starts with an empty socket");
				var recipientNotches = Artifacts.notches(recipient.stack());
				menu.getSlot(gearSlot).set(recipient.stack());
				int looseSlot = GRID + 5;
				menu.getSlot(tongsSlot).set(spare);
				var wrong = new OpalData(Optional.of(Veldar.id("sword")), named.tuning(), 0, named.name());
				menu.getSlot(looseSlot).set(wrong.toItem());
				menu.broadcastChanges();
				helper.assertTrue(menu.getSlot(RESULT).getItem().isEmpty(), "an incompatible core cannot be installed");
				int takenSlot = -1;
				for (int slot = 0; slot < 36; slot++) {
					if (player.getInventory().getItem(slot).is(VeldarItems.OPAL)) takenSlot = slot;
				}
				helper.assertTrue(takenSlot >= 0, "shift delivered the core to inventory");
				var twoCores = player.getInventory().removeItem(takenSlot, 1).copyWithCount(2);
				menu.getSlot(looseSlot).set(twoCores);
				menu.broadcastChanges();
				menu.setCarried(new ItemStack(Items.STICK));
				menu.clicked(RESULT, 0, ContainerInput.PICKUP, player);
				helper.assertTrue(menu.getCarried().is(Items.STICK) && !menu.getSlot(looseSlot).getItem().isEmpty(),
					"an incompatible cursor prevents installation");
				menu.setCarried(ItemStack.EMPTY);
				menu.clicked(RESULT, 0, ContainerInput.PICKUP, player);
				var assembled = menu.getCarried();
				var remainingCore = menu.getSlot(looseSlot).getItem();
				helper.assertTrue(remainingCore.getCount() == 1 && OpalData.fromItem(remainingCore).equals(named),
					"socketing takes just one Opal from the stack");
				helper.assertValueEqual(assembled.get(VeldarComponents.OPAL), named, "the second item receives the exact core");
				helper.assertValueEqual(Artifacts.data(assembled).instance(), recipientId, "transfer preserves recipient identity");
				helper.assertValueEqual(Artifacts.notches(assembled), recipientNotches, "transfer preserves recipient notches");
				helper.assertTrue(registry.entry(master, identity).opal().isEmpty(), "the original remains empty");
				player.setItemSlot(EquipmentSlot.MAINHAND, assembled.copy());
				var stageTwo = LoadoutService.rebuild(player);
				helper.assertValueEqual(Artifacts.data(assembled).stage(), 2, "socketing a tuned Opal does not promote the recipient");
				helper.assertTrue(LoadoutService.sounding(player, WideDig.POWER) != null, "eligible tuning works on II");
				helper.assertFalse(stageTwo.entries().stream().anyMatch(entry -> entry.grant().power().equals(Radunitsa.POWER)),
					"stage III power sleeps on II while retained in the core");
				helper.assertTrue(MasterService.promote(server, master, recipientId, new MasterService.Promotion.Stage(3),
					MasterService.PromoteSource.ADMIN, false).changed(), "the receiving item reaches III");
				var awakened = LoadoutService.sounding(player, Radunitsa.POWER);
				helper.assertTrue(awakened != null, "raising the recipient immediately wakes the same III node");
				helper.assertValueEqual(awakened.power().param("max_absorb", 0), 8.0f,
					"both the stage III power and its compatible absorption node apply after promotion");
				helper.assertValueEqual(registry.entry(master, recipientId).opal().orElseThrow(), named,
					"promotion does not alter the Opal contents, name or charge");
				helper.assertTrue(menu.getSlot(gearSlot).getItem().isEmpty(),
					"installation delivers the assembled gear and clears its input slot");
				helper.assertValueEqual(menu.getSlot(tongsSlot).getItem().getDamageValue(), 1, "one use for successful installation");
				helper.assertValueEqual(ManaService.centi(player), 400, "insertion and removal cost no ether");
			} finally {
				for (var added : registry.additionalEntries().getOrDefault(master, List.of())) {
					if (saved.stream().noneMatch(entry -> entry.instance().equals(added.instance()))) {
						registry.discardAdditional(master, added.instance());
					}
				}
				connection.leave();
			}
		}, "earth_rumble");
		helper.assertValueEqual(registry.instances(master), saved, "testing a transfer restores all original master instances");
		helper.succeed();
	}
}
