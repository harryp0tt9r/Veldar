package dev.veldar.test;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.StringTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.phys.AABB;

import net.fabricmc.api.EnvType;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.ModContainer;

import eu.pb4.graves.grave.Grave;
import eu.pb4.graves.grave.GraveManager;
import eu.pb4.graves.grave.GraveState;
import eu.pb4.graves.grave.PositionedItemStack;
import eu.pb4.graves.registry.GraveAppearance;
import eu.pb4.graves.registry.GraveBlock;
import eu.pb4.graves.registry.GravesRegistry;

/**
 * The nested module (0.2.7 run 1): it is loaded as its own mod with the licence files in its root, and its record format
 * survives a save and a load, a corrupt record is kept and not served. (The nested jar of the release build is checked
 * by the Gradle task verifyNestedGraves.)
 */
public class ObeliskModuleGameTest {
	@GameTest
	public void moduleIsLoadedWithItsLicenseFiles(GameTestHelper helper) {
		ModContainer module = FabricLoader.getInstance().getModContainer("veldar-graves").orElse(null);
		helper.assertTrue(module != null, "the module is a mod of its own");
		helper.assertTrue(module.getMetadata().getLicense().contains("LGPL-3.0-only"), "licence in the metadata: " + module.getMetadata().getLicense());
		helper.assertTrue(module.getMetadata().getVersion().getFriendlyString().startsWith("3.13.0"), "the upstream tag is the base of its version");
		for (String file : new String[] {"LICENSE", "COPYING-GPL-3.0.txt", "NOTICE", "CHANGES.md"}) {
			helper.assertTrue(module.findPath(file).isPresent(), "the module root holds " + file);
		}
		helper.assertTrue(module.getMetadata().getEnvironment().matches(EnvType.SERVER) && module.getMetadata().getEnvironment().matches(EnvType.CLIENT), "environment *");
		helper.succeed();
	}

	@GameTest
	public void sixDeathFormsAndEightOriginalAppearancesRoundTrip(GameTestHelper helper) {
		var random = RandomSource.create(20261216L);
		var selected = java.util.EnumSet.noneOf(GraveAppearance.class);
		for (int i = 0; i < 128; i++) selected.add(GraveAppearance.random(random));
		helper.assertTrue(selected.equals(java.util.EnumSet.of(GraveAppearance.ROOT_CAGE, GraveAppearance.SPLIT_CROWN,
			GraveAppearance.BOUNDARY, GraveAppearance.FRAGMENTS, GraveAppearance.WINDOW, GraveAppearance.SLABS)),
			"only the six dark forms are selected for new deaths");
		helper.assertTrue(GraveAppearance.values().length == 14, "all fourteen looks remain available");
		for (var form : GraveAppearance.values()) {
			helper.assertTrue(GraveAppearance.read(form.getSerializedName()) == form, "record keeps " + form);
			for (var half : DoubleBlockHalf.values()) {
				for (boolean wet : new boolean[] {false, true}) {
					var state = GravesRegistry.GRAVE_BLOCK.defaultBlockState().setValue(GraveBlock.APPEARANCE, form)
						.setValue(GraveBlock.HALF, half).setValue(GraveBlock.WATERLOGGED, wet);
					helper.assertTrue(NbtUtils.readBlockState(BuiltInRegistries.BLOCK, NbtUtils.writeBlockState(state)) == state,
						"palette keeps " + state);
				}
			}
		}
		helper.succeed();
	}

	@GameTest
	public void allObelisksFillExactlyTwoCellsForHitsAndCollision(GameTestHelper helper) {
		var lower = helper.absolutePos(new BlockPos(1, 1, 1));
		var unit = new AABB(0, 0, 0, 1, 1, 1);
		for (var state : GravesRegistry.GRAVE_BLOCK.getStateDefinition().getPossibleStates()) {
			var pos = state.getValue(GraveBlock.HALF) == DoubleBlockHalf.UPPER ? lower.above() : lower;
			helper.assertTrue(GraveBlock.lowerPos(state, pos).equals(lower), "same target for both halves of " + state);
			for (var shape : java.util.List.of(state.getShape(helper.getLevel(), pos), state.getCollisionShape(helper.getLevel(), pos))) {
				helper.assertTrue(shape.toAabbs().equals(java.util.List.of(unit)), "one solid cell without steps or holes for " + state);
			}
		}
		helper.succeed();
	}

	@GameTest
	public void legacyBlockStatesKeepTheirHalfAndWater(GameTestHelper helper) {
		var base = GravesRegistry.GRAVE_BLOCK.defaultBlockState();
		for (DoubleBlockHalf half : DoubleBlockHalf.values()) {
			for (boolean water : new boolean[] { false, true }) {
				var expected = base.setValue(GraveBlock.HALF, half).setValue(GraveBlock.WATERLOGGED, water);
				var oldState = NbtUtils.writeBlockState(expected);
				oldState.getCompoundOrEmpty("Properties").remove("appearance");
				helper.assertValueEqual(NbtUtils.readBlockState(BuiltInRegistries.BLOCK, oldState), expected,
					Component.literal("a pre-appearance block decodes to the base model with its original half and water"));
			}
		}
		helper.succeed();
	}

	/** A record keeps every field through a save and a load: the stacks (a master item's components too), the cause, the state fields. */
	@GameTest
	public void recordRoundTrips(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			TestUtil.Connected c = ObeliskTestUtil.survivor(helper, 3.5, 1, 3.5);
			try {
				ServerPlayer p = c.player();
				MinecraftServer server = helper.getLevel().getServer();
				ItemStack master = TestUtil.master(helper, "iron_heart", p.nameAndId());
				p.getInventory().setItem(4, master.copy());
				ObeliskTestUtil.load(p);
				p.experienceLevel = 3;
				ObeliskTestUtil.die(p);
				Grave grave = ObeliskTestUtil.only(helper, p);

				CompoundTag saved = GraveManager.INSTANCE.writeNbt(new CompoundTag(), server.registryAccess());
				GraveManager loaded = GraveManager.fromNbt(saved, server.registryAccess(), server.getFixerUpper());
				Grave back = loaded.getId(grave.getId());
				helper.assertTrue(back != null, "the record loads");
				helper.assertValueEqual(back.getOwnerId(), grave.getOwnerId(), Component.literal("owner id"));
				helper.assertValueEqual(back.getOwnerName(), grave.getOwnerName(), Component.literal("owner name"));
				helper.assertValueEqual(back.getXp(), 21, Component.literal("xp"));
				helper.assertValueEqual(back.getDeathCause().getString(), grave.getDeathCause().getString(), Component.literal("death cause"));
				helper.assertFalse(back.getDeathCause().getString().isEmpty(), "the cause is there");
				helper.assertValueEqual(back.getLocation(), grave.getLocation(), Component.literal("location"));
				helper.assertValueEqual(back.getState(), GraveState.FRESH, Component.literal("state"));
				helper.assertValueEqual(back.getPower(), 100, Component.literal("power"));
				helper.assertTrue(GraveAppearance.VOID_FORMS.contains(grave.getAppearance()), "ordinary deaths choose one of the six Void forms");
				helper.assertValueEqual(back.getAppearance(), grave.getAppearance(), Component.literal("the exact silhouette survives the record round-trip"));
				var lower = grave.getLocation().blockPos();
				for (var half : java.util.List.of(lower, lower.above())) {
					helper.assertValueEqual(p.level().getBlockState(half).getValue(GraveBlock.APPEARANCE), back.getAppearance(),
						Component.literal("both chunk palette entries match the record"));
				}
				helper.assertTrue(back.isEngine(), "a newly created obelisk keeps its engine flag");
				helper.assertFalse(back.isKillerPlayer(), "killer flag");
				helper.assertValueEqual(back.getGameCreationTime(), grave.getGameCreationTime(), Component.literal("creation game time"));
				helper.assertValueEqual(ObeliskTestUtil.counts(back), ObeliskTestUtil.counts(grave), Component.literal("stacks"));
				boolean masterBack = false;
				for (PositionedItemStack entry : back.getItems()) {
					if (ItemStack.isSameItemSameComponents(entry.stack(), master)) masterBack = true;
				}
				helper.assertTrue(masterBack, "the master stack keeps its components");
				for (int i = 0; i < grave.getItems().size(); i++) {
					helper.assertValueEqual(back.getItems().get(i).slot(), grave.getItems().get(i).slot(), Component.literal("slot of entry " + i));
				}
				CompoundTag oldSave = saved.copy();
				for (var tag : oldSave.getListOrEmpty("Graves")) {
					CompoundTag record = (CompoundTag) tag;
					if (record.getLongOr("Id", -1) == grave.getId()) {
						record.remove("Engine");
						record.remove("Appearance");
					}
				}
				Grave legacy = GraveManager.fromNbt(oldSave, server.registryAccess(), server.getFixerUpper()).getId(grave.getId());
				helper.assertTrue(legacy != null && !legacy.isEngine(), "an older record with no engine flag loads as before");
				helper.assertValueEqual(legacy.getAppearance(), GraveAppearance.BASE, Component.literal("a pre-Void record keeps its legacy appearance"));

				// A record that cannot be decoded is kept verbatim, logged, and never served half-loaded
				ListTag list = saved.getListOrEmpty("Graves");
				for (var tag : list) {
					CompoundTag record = (CompoundTag) tag;
					if (record.getLongOr("Id", -1) != grave.getId()) continue;
					CompoundTag first = record.getListOrEmpty("Items").getCompoundOrEmpty(0).getCompoundOrEmpty("Item");
					first.put("id", StringTag.valueOf("veldar:no_such_item"));
				}
				GraveManager damaged = GraveManager.fromNbt(saved, server.registryAccess(), server.getFixerUpper());
				helper.assertTrue(damaged.getId(grave.getId()) == null, "the damaged record is not served");
				helper.assertTrue(damaged.corruptCount() >= 1, "it is kept");
				CompoundTag again = damaged.writeNbt(new CompoundTag(), server.registryAccess());
				boolean kept = false;
				for (var tag : again.getListOrEmpty("Graves")) {
					if (((CompoundTag) tag).getLongOr("Id", -1) == grave.getId()) kept = true;
				}
				helper.assertTrue(kept, "and written back unchanged");
			} finally {
				c.leave();
			}
		}, "iron_heart");
		helper.succeed();
	}
}
