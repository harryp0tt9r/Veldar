package dev.veldar.test;

import java.lang.reflect.Field;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.player.FirstPersonHandsAndItems;
import net.minecraft.client.renderer.item.TrackingItemStackRenderState;
import net.minecraft.client.renderer.state.level.FirstPersonHandsAndItemsRenderState.HandRenderSelection;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemUseAnimation;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.LodestoneTracker;
import net.minecraft.world.item.equipment.EquipmentAssets;
import net.minecraft.world.item.equipment.Equippable;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.client.gametest.v1.world.TestWorldSave;

import dev.veldar.Veldar;
import dev.veldar.artifact.ArtifactData;
import dev.veldar.artifact.ArtifactFactory;
import dev.veldar.artifact.ArtifactMemory;
import dev.veldar.artifact.ArtifactSchema;
import dev.veldar.artifact.Artifacts;
import dev.veldar.artifact.Grant;
import dev.veldar.artifact.Notch;
import dev.veldar.artifact.Notches;
import dev.veldar.artifact.VeldarSeason;
import dev.veldar.item.VeldarBlocks;
import dev.veldar.item.VeldarComponents;
import dev.veldar.item.VeldarItems;
import dev.veldar.master.MasterDef;
import dev.veldar.master.MasterItems;
import dev.veldar.master.Masters;
import dev.veldar.memory.MemoryCounter;

// Client game tests: `./gradlew runClientGameTest` (locally, and in CI under xvfb-run, see
// .github/workflows/build.yml). Screenshots: build/run/clientGameTest/screenshots/
@SuppressWarnings("UnstableApiUsage")
public class VeldarClientGameTest implements FabricClientGameTest {
	private static final int SWORD_SLOT = 0;
	private static final int PLAIN_SLOT = 1;
	private static final int HOTBAR_MENU_START = 36;
	private static final List<String> KEEPERS = List.of("Аня", "Миша", "Олег", "Катя");

	// 0.1.7 inventory layout: held masters in the hotbar, armor masters in the first row, then arrows for the bow
	private static final Map<String, Integer> MASTER_SLOTS = Map.of("dry_wind", 2, "snake_tongue", 3, "great_serpent", 4,
		"windfall", 5, "earth_rumble", 6, "lodestar", 7, "iron_heart", 9, "night_hag", 10, "storm_petrel", 11, "starfall", 12);
	private static final int HEARTH_SLOT = 8;
	private static final int ARROW_SLOT = 13;
	private static final Map<String, EquipmentSlot> ARMOR = Map.of("iron_heart", EquipmentSlot.CHEST, "night_hag", EquipmentSlot.HEAD,
		"storm_petrel", EquipmentSlot.LEGS, "starfall", EquipmentSlot.FEET);

	@Override
	public void runTest(ClientGameTestContext context) {
		TestWorldSave save;
		Components before;
		try (TestSingleplayerContext singleplayer = context.worldBuilder().create()) {
			save = singleplayer.getWorldSave();
			singleplayer.getConnection().waitForChunksRender();
			context.takeScreenshot("veldar-world");
			before = framedSword(context, singleplayer);
			masters(context, singleplayer);
		}

		// The framed sword is the same instance after the world is saved and opened again
		try (TestSingleplayerContext singleplayer = save.open()) {
			singleplayer.getConnection().waitForChunksRender();
			Components after = singleplayer.getServer().computeOnServer(server ->
				Components.of(singleplayer.getConnection().getServerPlayer().getInventory().getItem(SWORD_SLOT)));
			check(before.equals(after), "framed sword changed across reopen: " + before + " -> " + after);
		}
	}

	// 0.1.6: a held diamond sword framed in place, its tooltip with and without Shift, notches on a plain sword
	private static Components framedSword(ClientGameTestContext context, TestSingleplayerContext singleplayer) {
		singleplayer.getServer().runOnServer(server -> {
			ServerPlayer player = singleplayer.getConnection().getServerPlayer();
			player.getInventory().setItem(SWORD_SLOT, new ItemStack(Items.DIAMOND_SWORD));
			ItemStack plain = new ItemStack(Items.IRON_SWORD);
			plain.set(VeldarComponents.NOTCHES, Notches.EMPTY.add(new Notch(Notch.ISSUED, List.of("Олег"), 2, Optional.empty(), false)));
			player.getInventory().setItem(PLAIN_SLOT, plain);
			player.getInventory().setSelectedSlot(SWORD_SLOT);
		});
		context.waitFor(mc -> mc.player.getMainHandItem().is(Items.DIAMOND_SWORD)
			&& mc.player.getInventory().getItem(PLAIN_SLOT).has(VeldarComponents.NOTCHES));

		// Framed in place on the server: only the slot sync brings the components to the client
		singleplayer.getServer().runOnServer(server -> {
			ServerPlayer player = singleplayer.getConnection().getServerPlayer();
			ItemStack held = player.getMainHandItem();
			ArtifactFactory.Result result = ArtifactFactory.frame(held, player.nameAndId(), Notch.day(server));
			check(result == ArtifactFactory.Result.FRAMED, "frame: " + result);
			held.set(VeldarComponents.MEMORY, ArtifactMemory.EMPTY.bump(MemoryCounter.KILLS, 51));
			for (int i = 0; i < KEEPERS.size(); i++) {
				Artifacts.addNotch(held, new Notch(Notch.ISSUED, List.of(KEEPERS.get(i)), i + 1, Optional.empty(), false));
			}
		});
		context.waitFor(mc -> Artifacts.notches(mc.player.getMainHandItem()).size() == 1 + KEEPERS.size()
			&& Artifacts.memory(mc.player.getMainHandItem()).get(MemoryCounter.KILLS) == 51);

		String name = playerName(context);
		List<String> lines = tooltip(context, SWORD_SLOT);
		expectLines(lines, "Артефакт", "Владелец: " + name, "Допуск: никто", "Гнёзда: пусто, пусто", "Память: 51 побеждённых",
			"Помнит первую победу.", "Зарубки:", " Вручена: Миша (день 2)", " Вручена: Катя (день 4)", "ещё 2: держите Shift");
		check(lines.stream().noneMatch(l -> l.contains("Оправлена")), "the oldest notches stay hidden without Shift: " + lines);
		List<String> plain = tooltip(context, PLAIN_SLOT);
		expectLines(plain, "Зарубки:", " Вручена: Олег (день 2)");
		check(!plain.contains("Артефакт"), "notches alone do not make an artifact: " + plain);

		context.getInput().pressKey(options -> options.keyInventory);
		context.waitForScreen(InventoryScreen.class);
		hover(context, HOTBAR_MENU_START + SWORD_SLOT);
		context.takeScreenshot("tooltip_framed_sword");
		context.getInput().holdShift();
		context.waitTicks(2);
		List<String> shifted = tooltip(context, SWORD_SLOT);
		expectLines(shifted, " Оправлена для " + name + " (день 0)", " Вручена: Аня (день 1)");
		check(!shifted.contains("ещё 2: держите Shift"), "Shift shows every notch: " + shifted);
		context.takeScreenshot("tooltip_notches_shift");
		context.getInput().releaseShift();
		hover(context, HOTBAR_MENU_START + PLAIN_SLOT);
		context.takeScreenshot("tooltip_notches_plain");
		context.setScreen(() -> null);

		Components snapshot = singleplayer.getServer().computeOnServer(server ->
			Components.of(singleplayer.getConnection().getServerPlayer().getInventory().getItem(SWORD_SLOT)));
		check(snapshot.artifact() != null && snapshot.memory() != null && snapshot.notches() != null, "server stack is framed: " + snapshot);
		return snapshot;
	}

	// 0.1.7: the 10 masters built with MasterItems.create, in the inventory, worn, held, drawn and raised; the Hearth placed
	private static void masters(ClientGameTestContext context, TestSingleplayerContext singleplayer) {
		singleplayer.getServer().runOnServer(server -> {
			ServerPlayer player = singleplayer.getConnection().getServerPlayer();
			Inventory inventory = player.getInventory();
			for (MasterDef def : Masters.all()) {
				ArtifactData data = new ArtifactData(ArtifactSchema.CURRENT, UUID.randomUUID(), Optional.of(def.id()), 2, List.of(),
					Optional.of(Grant.of(player)), List.of(), 1, VeldarSeason.CURRENT);
				inventory.setItem(MASTER_SLOTS.get(def.path()), MasterItems.create(def, server.registryAccess(), data));
			}
			inventory.setItem(HEARTH_SLOT, new ItemStack(VeldarItems.LAST_HEARTH));
			inventory.setItem(ARROW_SLOT, new ItemStack(Items.ARROW, 16));
		});
		context.waitFor(mc -> MASTER_SLOTS.entrySet().stream().allMatch(e ->
				mc.player.getInventory().getItem(e.getValue()).is(Masters.byId(Veldar.id(e.getKey())).orElseThrow().item()))
			&& mc.player.getInventory().getItem(HEARTH_SLOT).is(VeldarItems.LAST_HEARTH));

		String name = playerName(context);
		List<String> heart = tooltip(context, MASTER_SLOTS.get("iron_heart"));
		check("Железное Сердце".equals(heart.getFirst()), "master name first: " + heart);
		expectLines(heart, "Вещь мастера · узнала руку", "Владелец: " + name, "Допуск: никто", "При здоровье ниже половины",
			"дарует Регенерацию I.", "Сопротивление II на 5 секунд.", "Память: 0 ударов принято");
		// Until VeldarKeys (0.1.10) registers the mappings, the keybind argument shows the mapping's Russian name
		expectLines(heart, "Способность брони: каменная кожа -");
		check(heart.stream().noneMatch(l -> l.startsWith("Помнит")), "no tier line at 0: " + heart);
		List<String> sword = tooltip(context, MASTER_SLOTS.get("dry_wind"));
		check("Суховей".equals(sword.getFirst()), "master name first: " + sword);
		expectLines(sword, "Вещь мастера · узнала руку", "Каждый 3-й удар", "давят толпу перед владельцем.", "Память: 0 побеждённых");
		List<String> hearth = tooltip(context, HEARTH_SLOT);
		expectLines(hearth, "Последний Очаг", "Устанавливается как точка", "возврата для Путеводной Звезды.");
		for (String path : MASTER_SLOTS.keySet()) {
			List<String> lines = tooltip(context, MASTER_SLOTS.get(path));
			check(lines.contains("Вещь мастера · узнала руку"), path + " header: " + lines);
		}

		context.getInput().pressKey(options -> options.keyInventory);
		context.waitForScreen(InventoryScreen.class);
		hover(context, MASTER_SLOTS.get("iron_heart"));
		context.takeScreenshot("inventory_masters");
		hover(context, HOTBAR_MENU_START + HEARTH_SLOT);
		context.takeScreenshot("tooltip_hearth_item");
		context.setScreen(() -> null);

		// Worn: the vanilla equipment path renders the item's equipment asset
		singleplayer.getServer().runOnServer(server -> {
			ServerPlayer player = singleplayer.getConnection().getServerPlayer();
			ARMOR.forEach((path, slot) -> {
				int from = MASTER_SLOTS.get(path);
				player.setItemSlot(slot, player.getInventory().getItem(from).copy());
				player.getInventory().setItem(from, ItemStack.EMPTY);
			});
		});
		context.waitFor(mc -> ARMOR.entrySet().stream().allMatch(e -> hasAsset(mc.player.getItemBySlot(e.getValue()), e.getKey())));
		selectHotbar(context, MASTER_SLOTS.get("dry_wind"));
		context.runOnClient(mc -> mc.options.setCameraType(CameraType.THIRD_PERSON_FRONT));
		context.waitTicks(5);
		context.takeScreenshot("armor_worn_front");
		context.runOnClient(mc -> mc.options.setCameraType(CameraType.FIRST_PERSON));

		// Held: the item model in first person
		context.waitTicks(10);
		check(context.computeOnClient(mc -> mc.player.getMainHandItem().is(VeldarItems.DRY_WIND)
				&& Veldar.id("dry_wind").equals(mc.player.getMainHandItem().get(DataComponents.ITEM_MODEL))),
			"Суховей in the main hand");
		context.takeScreenshot("hand_dry_wind");

		// Змееуст draws as a bow through the two client mixins: the FOV pull (AbstractClientPlayerMixin) and only the
		// drawing hand shown (FirstPersonHandsAndItemsMixin; the torch in the other hand disappears). Without them the
		// modifier stays 1 and both hands render.
		singleplayer.getServer().runOnServer(server ->
			singleplayer.getConnection().getServerPlayer().setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.TORCH)));
		selectHotbar(context, MASTER_SLOTS.get("snake_tongue"));
		context.waitFor(mc -> mc.player.getOffhandItem().is(Items.TORCH));
		check(context.computeOnClient(mc -> FirstPersonHandsAndItems.evaluateWhichHandsToRender(mc.player)) == HandRenderSelection.RENDER_BOTH_HANDS,
			"both hands before drawing");
		context.getInput().holdKey(options -> options.keyUse);
		context.waitFor(mc -> mc.player.isUsingItem());
		context.waitTicks(25);
		float fov = context.computeOnClient(mc -> mc.player.getFieldOfViewModifier(false, 1F));
		check(context.computeOnClient(mc -> mc.player.getUseItem().is(VeldarItems.SNAKE_TONGUE)), "drawing Змееуст");
		check(fov < 0.95F, "bow pull zooms the view: fov modifier " + fov);
		HandRenderSelection hands = context.computeOnClient(mc -> FirstPersonHandsAndItems.evaluateWhichHandsToRender(mc.player));
		check(hands == HandRenderSelection.RENDER_MAIN_HAND_ONLY, "drawing shows only the bow hand: " + hands);
		check(context.computeOnClient(mc -> heldSprite(mc, ItemDisplayContext.FIRST_PERSON_RIGHT_HAND)).equals("veldar:item/snake_tongue_pulling_2"),
			"fully drawn model");
		context.takeScreenshot("snake_tongue_pull");
		context.getInput().releaseKey(options -> options.keyUse);
		context.waitFor(mc -> !mc.player.isUsingItem());
		singleplayer.getServer().runOnServer(server ->
			singleplayer.getConnection().getServerPlayer().setItemSlot(EquipmentSlot.OFFHAND, ItemStack.EMPTY));
		// The released bow shoots once the server has the release; the burning arrow (Flame) would stand in the later
		// shots, so wait for it to exist before removing it
		context.waitFor(mc -> !mc.level.getEntitiesOfClass(AbstractArrow.class, mc.player.getBoundingBox().inflate(128)).isEmpty());
		singleplayer.getServer().runOnServer(server -> {
			ServerPlayer player = singleplayer.getConnection().getServerPlayer();
			player.level().getEntitiesOfClass(AbstractArrow.class, player.getBoundingBox().inflate(128)).forEach(Entity::discard);
		});
		context.waitFor(mc -> mc.level.getEntitiesOfClass(AbstractArrow.class, mc.player.getBoundingBox().inflate(128)).isEmpty());

		lodestar(context, singleplayer);

		// The Hearth as a block (no placement rules yet: placed by the server)
		BlockPos at = context.computeOnClient(mc -> mc.player.blockPosition().north(3).east());
		singleplayer.getServer().runOnServer(server ->
			singleplayer.getConnection().getServerPlayer().level().setBlockAndUpdate(at, VeldarBlocks.LAST_HEARTH.defaultBlockState()));
		context.waitFor(mc -> mc.level.getBlockState(at).is(VeldarBlocks.LAST_HEARTH));
		selectHotbar(context, HEARTH_SLOT);
		context.getInput().lookAt(at);
		singleplayer.getConnection().waitForChunksRender();
		context.waitTicks(10);
		context.takeScreenshot("hearth_placed");
	}

	/**
	 * Путеводная Звезда «звезда в оправе»: held up over the head while the use key is down, the flare frames by use
	 * duration; then the pointer: bright with the tracked point ahead, dim with it behind.
	 */
	private static void lodestar(ClientGameTestContext context, TestSingleplayerContext singleplayer) {
		selectHotbar(context, MASTER_SLOTS.get("lodestar"));
		context.getInput().lookAt(0F, 0F);
		context.waitTicks(5);
		check(context.computeOnClient(mc -> heldSprite(mc, ItemDisplayContext.FIRST_PERSON_RIGHT_HAND)).equals("veldar:item/lodestar_dim"),
			"no pointer yet: dim");
		context.getInput().holdKey(options -> options.keyUse);
		context.waitFor(mc -> mc.player.isUsingItem() && mc.player.getUseItem().is(VeldarItems.LODESTAR));
		check(context.computeOnClient(mc -> mc.player.getUseItem().getUseAnimation()) == ItemUseAnimation.TRIDENT, "raised like a trident");
		context.waitTicks(20);
		check(context.computeOnClient(mc -> heldSprite(mc, ItemDisplayContext.FIRST_PERSON_RIGHT_HAND)).equals("veldar:item/lodestar_flare_1"),
			"flare frame 1 after a second");
		context.takeScreenshot("lodestar_raised_hand");
		context.runOnClient(mc -> mc.options.setCameraType(CameraType.THIRD_PERSON_FRONT));
		context.waitFor(mc -> mc.player.getTicksUsingItem() >= 40);
		check(context.computeOnClient(mc -> mc.player.isUsingItem() && mc.player.getTicksUsingItem() >= 30), "held 30 ticks and more");
		check(context.computeOnClient(mc -> heldSprite(mc, ItemDisplayContext.THIRD_PERSON_RIGHT_HAND)).equals("veldar:item/lodestar_flare_2"),
			"flare frame 2 after two seconds");
		context.takeScreenshot("lodestar_raised");
		context.getInput().releaseKey(options -> options.keyUse);
		context.waitFor(mc -> !mc.player.isUsingItem());
		context.runOnClient(mc -> mc.options.setCameraType(CameraType.FIRST_PERSON));

		// The pointer: a lodestone tracker 20 blocks to the south (yaw 0), not tracked, as the Hearth writes it from 0.1.13
		BlockPos ahead = context.computeOnClient(mc -> mc.player.blockPosition().south(20));
		singleplayer.getServer().runOnServer(server -> {
			ServerPlayer player = singleplayer.getConnection().getServerPlayer();
			player.getMainHandItem().set(DataComponents.LODESTONE_TRACKER,
				new LodestoneTracker(Optional.of(GlobalPos.of(player.level().dimension(), ahead)), false));
		});
		context.waitFor(mc -> mc.player.getMainHandItem().has(DataComponents.LODESTONE_TRACKER));
		context.getInput().lookAt(0F, 10F);
		// The needle of a held compass swings in; wait for the frame instead of a fixed time
		context.waitFor(mc -> heldSprite(mc, ItemDisplayContext.FIRST_PERSON_RIGHT_HAND).equals("veldar:item/lodestar_bright"), 100);
		context.waitTicks(5);
		context.takeScreenshot("lodestar_facing");
		context.getInput().lookAt(180F, 10F);
		context.waitFor(mc -> heldSprite(mc, ItemDisplayContext.FIRST_PERSON_RIGHT_HAND).equals("veldar:item/lodestar_dim"), 100);
		context.waitTicks(5);
		context.takeScreenshot("lodestar_away");
		context.getInput().lookAt(90F, 10F);
		context.waitFor(mc -> heldSprite(mc, ItemDisplayContext.FIRST_PERSON_RIGHT_HAND).equals("veldar:item/lodestar_mid"), 100);
	}

	// The texture of the model the held stack resolves to, as the hand renderer would resolve it now
	private static String heldSprite(Minecraft mc, ItemDisplayContext displayContext) {
		TrackingItemStackRenderState state = new TrackingItemStackRenderState();
		mc.getItemModelResolver().updateForTopItem(state, mc.player.getMainHandItem(), displayContext, mc.level, mc.player, 0);
		return state.pickParticleMaterial(RandomSource.create(0)).sprite().contents().name().toString();
	}

	private static boolean hasAsset(ItemStack stack, String path) {
		Equippable equippable = stack.get(DataComponents.EQUIPPABLE);
		return equippable != null && equippable.assetId().equals(Optional.of(ResourceKey.create(EquipmentAssets.ROOT_ID, Veldar.id(path))));
	}

	private static void selectHotbar(ClientGameTestContext context, int hotbarSlot) {
		context.getInput().pressKey(options -> options.keyHotbarSlots[hotbarSlot]);
		context.waitFor(mc -> mc.player.getInventory().getSelectedSlot() == hotbarSlot);
	}

	private static String playerName(ClientGameTestContext context) {
		return context.computeOnClient(mc -> mc.player.getGameProfile().name());
	}

	// Tooltip text of an inventory stack, built on the client thread as the inventory screen builds it
	private static List<String> tooltip(ClientGameTestContext context, int inventorySlot) {
		return context.computeOnClient(mc -> {
			ItemStack stack = mc.player.getInventory().getItem(inventorySlot);
			List<String> lines = stack.getTooltipLines(Item.TooltipContext.of(mc.level), mc.player, TooltipFlag.NORMAL)
				.stream().map(Component::getString).toList();
			check(lines.stream().noneMatch(l -> l.contains("veldar.")), "untranslated key in " + lines);
			return lines;
		});
	}

	// Moves the cursor over a slot of the open inventory menu (0-8 crafting and armor, 9-35 main, 36-44 hotbar)
	private static void hover(ClientGameTestContext context, int menuSlot) {
		double[] at = context.computeOnClient(mc -> {
			AbstractContainerScreen<?> screen = (AbstractContainerScreen<?>) mc.gui.screen();
			Slot slot = screen.getMenu().getSlot(menuSlot);
			double scale = (double) mc.getWindow().getScreenWidth() / mc.getWindow().getGuiScaledWidth();
			return new double[] {
				(intField(screen, "leftPos") + slot.x + 8) * scale,
				(intField(screen, "topPos") + slot.y + 8) * scale};
		});
		context.getInput().setCursorPos(at[0], at[1]);
		context.waitTicks(2);
	}

	private static int intField(AbstractContainerScreen<?> screen, String name) {
		try {
			Field field = AbstractContainerScreen.class.getDeclaredField(name);
			field.setAccessible(true);
			return field.getInt(screen);
		} catch (ReflectiveOperationException e) {
			throw new AssertionError("no field " + name, e);
		}
	}

	private static void expectLines(List<String> lines, String... expected) {
		for (String line : expected) check(lines.contains(line), "tooltip lacks \"" + line + "\": " + lines);
	}

	private static void check(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}

	private record Components(ArtifactData artifact, ArtifactMemory memory, Notches notches) {
		static Components of(ItemStack stack) {
			return new Components(stack.get(VeldarComponents.ARTIFACT), stack.get(VeldarComponents.MEMORY), stack.get(VeldarComponents.NOTCHES));
		}
	}
}
