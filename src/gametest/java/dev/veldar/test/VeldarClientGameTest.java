package dev.veldar.test;

import java.lang.reflect.Field;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

import org.jspecify.annotations.Nullable;

import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.player.FirstPersonHandsAndItems;
import net.minecraft.client.renderer.item.TrackingItemStackRenderState;
import net.minecraft.client.renderer.state.gui.ColoredRectangleRenderState;
import net.minecraft.client.renderer.state.gui.GuiRenderState;
import net.minecraft.client.renderer.state.level.FirstPersonHandsAndItemsRenderState.HandRenderSelection;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.NameAndId;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemCooldowns;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemUseAnimation;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.LodestoneTracker;
import net.minecraft.world.item.equipment.EquipmentAssets;
import net.minecraft.world.item.equipment.Equippable;
import net.minecraft.world.level.Level;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.client.gametest.v1.world.TestWorldSave;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.fabric.api.permission.v1.PermissionContext;
import net.fabricmc.fabric.api.permission.v1.PermissionEvents;
import net.fabricmc.fabric.api.permission.v1.PermissionNode;

import dev.veldar.Veldar;
import dev.veldar.VeldarPermissions;
import dev.veldar.access.AccessResult;
import dev.veldar.access.AccessService;
import dev.veldar.access.Reconciler;
import dev.veldar.artifact.ArtifactData;
import dev.veldar.artifact.ArtifactFactory;
import dev.veldar.artifact.ArtifactMemory;
import dev.veldar.artifact.Artifacts;
import dev.veldar.artifact.Grant;
import dev.veldar.artifact.Notch;
import dev.veldar.artifact.Notches;
import dev.veldar.client.ClientMasterView;
import dev.veldar.client.CooldownProbes;
import dev.veldar.cooldown.CooldownService;
import dev.veldar.data.MasterEntry;
import dev.veldar.data.MasterRegistry;
import dev.veldar.item.VeldarBlocks;
import dev.veldar.item.VeldarComponents;
import dev.veldar.item.VeldarItems;
import dev.veldar.master.MasterDef;
import dev.veldar.master.MasterService;
import dev.veldar.master.Masters;
import dev.veldar.memory.MemoryCounter;
import dev.veldar.power.PowerContext;
import dev.veldar.power.Powers;
import dev.veldar.text.Texts;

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
	// 0.1.8: the reissued Полоз next to its twin, and two players known only by name
	private static final int FRESH_SERPENT_SLOT = 14;
	// The first free slot once the armor masters are worn: where a helmet that stopped answering lands
	private static final int HELMET_OFF_SLOT = 9;
	// 0.1.9: the fresh Полоз takes the Hearth's hotbar slot (the Hearth goes where it was), a plain netherite pickaxe the
	// plain sword's (the sword goes to a free slot)
	private static final int SERPENT_HOTBAR_SLOT = HEARTH_SLOT;
	private static final int PLAIN_PICKAXE_SLOT = PLAIN_SLOT;
	private static final int PLAIN_SWORD_STASH_SLOT = 15;
	// The last slot of the main inventory in the inventory menu, empty all along
	private static final int EMPTY_MENU_SLOT = 35;
	private static final Identifier FRENZY = Veldar.id("frenzy");
	// The color vanilla's itemCooldown fills the swept part of a slot with
	private static final int COOLDOWN_FILL = 0x7FFFFFFF;
	// Where the 0.1.9 frenzy cooldown ends in game time, checked against the reopened world
	private static long frenzyEnd;
	private static final NameAndId ANYA = new NameAndId(UUID.fromString("6f1d3c52-0b7e-4b8e-9a51-2a4c1e7d9b01"), "Аня");
	private static final NameAndId MISHA = new NameAndId(UUID.fromString("0c9e4a7b-58d2-4f63-8b1e-7d2f5a6c3e02"), "Миша");
	private static final Map<String, EquipmentSlot> ARMOR = Map.of("iron_heart", EquipmentSlot.CHEST, "night_hag", EquipmentSlot.HEAD,
		"storm_petrel", EquipmentSlot.LEGS, "starfall", EquipmentSlot.FEET);

	// What the client received, as plain text: chat lines and action bar lines
	private static final List<String> CHAT = new CopyOnWriteArrayList<>();
	private static final List<String> OVERLAY = new CopyOnWriteArrayList<>();
	// From registry() on, the host holds veldar:admin through the permission API, as LuckPerms would grant it
	private static volatile @Nullable UUID adminHost;

	static {
		ClientReceiveMessageEvents.GAME.register((message, overlay) -> (overlay ? OVERLAY : CHAT).add(message.getString()));
		PermissionEvents.ON_REQUEST.register(new PermissionEvents.OnRequest() {
			@Override
			public <T> @Nullable T handlePermissionRequest(PermissionContext context, PermissionNode<T> permission) {
				if (!permission.key().equals(VeldarPermissions.ADMIN) || !context.uuid().equals(adminHost)) return null;
				@SuppressWarnings("unchecked")
				T granted = (T) Boolean.TRUE;
				return granted;
			}
		});
	}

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
			registry(context, singleplayer);
			cooldowns(context, singleplayer);
			check(singleplayer.getServer().computeOnServer(server -> CooldownService.snapshot().containsKey(
				singleplayer.getConnection().getServerPlayer().getUUID())), "frenzy still in the store when the world closes");
		}
		// A57: the server stopped with the world and its stop hook emptied the store (the server thread is done by now)
		check(CooldownService.snapshot().isEmpty(), "cooldowns kept past the server stop: " + CooldownService.snapshot());
		// The registry view goes with the connection: a stale one would satisfy the wait after the reopen
		context.waitFor(mc -> !ClientMasterView.received(), 20);

		try (TestSingleplayerContext singleplayer = save.open()) {
			singleplayer.getConnection().waitForChunksRender();
			// The framed sword is the same instance after the world is saved and opened again
			Components after = singleplayer.getServer().computeOnServer(server ->
				Components.of(singleplayer.getConnection().getServerPlayer().getInventory().getItem(SWORD_SLOT)));
			check(before.equals(after), "framed sword changed across reopen: " + before + " -> " + after);
			reopenedRegistry(context, singleplayer);
			reopenedCooldowns(context, singleplayer);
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
			// Issued through the registry: genuine masters of this player (a master unknown to the registry is a silent
			// twin, which would not draw, raise or stay worn)
			for (MasterDef def : Masters.all()) {
				inventory.setItem(MASTER_SLOTS.get(def.path()), MasterService.issue(server, def, player.nameAndId()).orElseThrow().stack());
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

	/**
	 * 0.1.8: master tooltips read the registry view; an owner change by id reaches the stack in the hotbar through the
	 * sweep and the slot sync; a stranger's bow does not draw (A45), also for an admin (D15); a reissue leaves a silent
	 * twin, reported to the admin. The chat and action bar lines are checked as the client received them.
	 */
	private static void registry(ClientGameTestContext context, TestSingleplayerContext singleplayer) {
		context.waitFor(mc -> ClientMasterView.received());
		String name = playerName(context);
		int swordSlot = MASTER_SLOTS.get("dry_wind");
		Identifier dryWind = Veldar.id("dry_wind");
		adminHost = context.computeOnClient(mc -> mc.player.getUUID());
		check(singleplayer.getServer().computeOnServer(server -> VeldarPermissions.isAdmin(singleplayer.getConnection().getServerPlayer())),
			"the host is an admin through veldar:admin");

		// Only the registry changes; the broadcast view brings it to the tooltip at once
		singleplayer.getServer().runOnServer(server -> MasterService.allow(server, dryWind, ANYA));
		context.waitFor(mc -> tooltipLines(mc, swordSlot).contains("Допуск: Аня"));
		expectLines(tooltip(context, swordSlot), "Вещь мастера · узнала руку", "Владелец: " + name, "Допуск: Аня");
		context.getInput().pressKey(options -> options.keyInventory);
		context.waitForScreen(InventoryScreen.class);
		hover(context, HOTBAR_MENU_START + swordSlot);
		context.takeScreenshot("tooltip_master_owner");
		context.setScreen(() -> null);

		// The owner changes by id while Суховей sits in the hotbar: within 30 ticks the sweep rewrites the stack's own
		// snapshot and the slot sync brings it to the client
		singleplayer.getServer().runOnServer(server ->
			check(MasterService.setOwner(server, dryWind, MISHA) == MasterRegistry.Change.CHANGED, "owner changed"));
		context.waitFor(mc -> {
			ArtifactData d = mc.player.getInventory().getItem(swordSlot).get(VeldarComponents.ARTIFACT);
			return d != null && d.owner().map(Grant::name).equals(Optional.of("Миша")) && d.stage() == 1;
		}, 30);
		ArtifactData synced = context.computeOnClient(mc -> mc.player.getInventory().getItem(swordSlot).get(VeldarComponents.ARTIFACT));
		check(synced.allowed().equals(List.of(Grant.of(ANYA))), "allowed kept in the snapshot: " + synced);
		// The old owner is told in chat
		context.waitFor(mc -> CHAT.contains("[Наследие] Вещь мастера Суховей больше не ваша."), 20);
		expectLines(tooltip(context, swordSlot), "Вещь мастера · очнулась", "Владелец: Миша", "Допуск: Аня");
		context.getInput().pressKey(options -> options.keyInventory);
		context.waitForScreen(InventoryScreen.class);
		hover(context, HOTBAR_MENU_START + swordSlot);
		context.takeScreenshot("tooltip_owner_changed");
		context.setScreen(() -> null);

		// Змееуст now belongs to Миша: in this player's hands the bow does not draw, and the server says why
		singleplayer.getServer().runOnServer(server -> MasterService.setOwner(server, Veldar.id("snake_tongue"), MISHA));
		selectHotbar(context, MASTER_SLOTS.get("snake_tongue"));
		context.waitFor(mc -> ClientMasterView.refuses(mc.player.getUUID(), mc.player.getMainHandItem()));
		context.getInput().holdKey(options -> options.keyUse);
		context.waitTicks(10);
		check(!context.computeOnClient(mc -> mc.player.isUsingItem()), "the stranger's bow does not draw on the client");
		check(!singleplayer.getServer().computeOnServer(server -> singleplayer.getConnection().getServerPlayer().isUsingItem()),
			"nor on the server");
		AccessService.Notice notice = singleplayer.getServer().computeOnServer(server ->
			AccessService.lastNotice(singleplayer.getConnection().getServerPlayer().getUUID()));
		check(notice != null && notice.key().equals(Texts.DENY), "deny notice sent: " + notice);
		context.waitFor(mc -> OVERLAY.contains("[Наследие] Змееуст не признаёт вас: нужен допуск."), 20);
		context.takeScreenshot("stranger_bow_refused");
		context.getInput().releaseKey(options -> options.keyUse);

		// Ночница now belongs to Миша: the worn helmet slips off into the first free slot at the start of the next tick
		singleplayer.getServer().runOnServer(server -> MasterService.setOwner(server, Veldar.id("night_hag"), MISHA));
		context.waitFor(mc -> mc.player.getItemBySlot(EquipmentSlot.HEAD).isEmpty()
			&& mc.player.getInventory().getItem(HELMET_OFF_SLOT).is(VeldarItems.NIGHT_HAG), 40);
		AccessService.Notice slipped = singleplayer.getServer().computeOnServer(server ->
			AccessService.lastNotice(singleplayer.getConnection().getServerPlayer().getUUID()));
		check(slipped != null && slipped.key().equals(Texts.ARMOR_OFF_DENY), "slip notice sent: " + slipped);
		context.waitFor(mc -> OVERLAY.contains("[Наследие] Ночница не признаёт вас и соскальзывает в сумку."), 20);
		context.runOnClient(mc -> mc.options.setCameraType(CameraType.THIRD_PERSON_FRONT));
		context.waitTicks(5);
		context.takeScreenshot("armor_slipped_off");
		context.runOnClient(mc -> mc.options.setCameraType(CameraType.FIRST_PERSON));

		// Полоз reissued to this player: the old stack in the hotbar is a twin, the new one goes to the inventory
		singleplayer.getServer().runOnServer(server -> {
			ServerPlayer player = singleplayer.getConnection().getServerPlayer();
			player.getInventory().setItem(FRESH_SERPENT_SLOT,
				MasterService.reissue(server, Masters.byId(Veldar.id("great_serpent")).orElseThrow(), player.nameAndId()).stack());
		});
		int twinSlot = MASTER_SLOTS.get("great_serpent");
		context.waitFor(mc -> mc.player.getInventory().getItem(FRESH_SERPENT_SLOT).is(VeldarItems.GREAT_SERPENT)
			&& tooltipLines(mc, twinSlot).contains("Двойник: молчит"));
		List<String> twin = tooltip(context, twinSlot);
		expectLines(twin, "Вещь мастера · узнала руку", "Двойник: молчит");
		check(twin.stream().noneMatch(l -> l.startsWith("Владелец") || l.startsWith("Допуск")), "a twin shows no access: " + twin);
		expectLines(tooltip(context, FRESH_SERPENT_SLOT), "Владелец: " + name, "Допуск: никто");
		check(context.computeOnClient(mc -> ClientMasterView.refuses(mc.player.getUUID(), mc.player.getInventory().getItem(twinSlot))),
			"the client counts the twin as silent");
		// The sweep reports the twin to the admin once: a later sweep within the window stays quiet
		String twinReport = "[Наследие] У " + name + " двойник вещи мастера Полоз: он молчит.";
		context.waitFor(mc -> CHAT.contains(twinReport), 2 * Reconciler.SWEEP_PERIOD + 10);
		context.getInput().pressKey(options -> options.keyInventory);
		context.waitForScreen(InventoryScreen.class);
		hover(context, HOTBAR_MENU_START + twinSlot);
		context.takeScreenshot("tooltip_twin");
		context.setScreen(() -> null);
		context.waitTicks(Reconciler.SWEEP_PERIOD + 1);
		long reports = CHAT.stream().filter(twinReport::equals).count();
		check(reports == 1, "one twin report within the window, got " + reports + ": " + CHAT);
	}

	// After the reopen: the registry entries and which stacks are genuine survived the save
	private static void reopenedRegistry(ClientGameTestContext context, TestSingleplayerContext singleplayer) {
		String problems = singleplayer.getServer().computeOnServer(server -> {
			ServerPlayer player = singleplayer.getConnection().getServerPlayer();
			MasterRegistry registry = MasterRegistry.get(server);
			StringBuilder out = new StringBuilder();
			MasterEntry sword = registry.entry(Veldar.id("dry_wind"));
			ItemStack swordStack = player.getInventory().getItem(MASTER_SLOTS.get("dry_wind"));
			if (sword == null || !sword.owner().equals(Optional.of(Grant.of(MISHA))) || sword.stage() != 1
					|| !sword.allowed().equals(List.of(Grant.of(ANYA)))) {
				out.append("dry_wind entry ").append(sword).append("; ");
			}
			if (sword != null && !sword.instance().equals(swordStack.get(VeldarComponents.ARTIFACT).instance())) out.append("dry_wind instance; ");
			expectAccess(out, registry, player, swordStack, AccessResult.DENIED, "dry_wind");
			expectAccess(out, registry, player, player.getInventory().getItem(MASTER_SLOTS.get("snake_tongue")), AccessResult.DENIED, "snake_tongue");
			expectAccess(out, registry, player, player.getInventory().getItem(MASTER_SLOTS.get("great_serpent")), AccessResult.TWIN, "old great_serpent");
			expectAccess(out, registry, player, player.getInventory().getItem(SERPENT_HOTBAR_SLOT), AccessResult.GRANTED, "new great_serpent");
			expectAccess(out, registry, player, player.getItemBySlot(EquipmentSlot.CHEST), AccessResult.GRANTED, "worn iron_heart");
			expectAccess(out, registry, player, player.getInventory().getItem(HELMET_OFF_SLOT), AccessResult.DENIED, "night_hag taken off");
			if (!player.getItemBySlot(EquipmentSlot.HEAD).isEmpty()) out.append("head not empty; ");
			return out.toString();
		});
		check(problems.isEmpty(), "registry after reopen: " + problems);
		context.waitFor(mc -> ClientMasterView.received());
		expectLines(tooltip(context, MASTER_SLOTS.get("dry_wind")), "Вещь мастера · очнулась", "Владелец: Миша", "Допуск: Аня");
		expectLines(tooltip(context, MASTER_SLOTS.get("great_serpent")), "Двойник: молчит");
	}

	/**
	 * 0.1.9: «Раж» started through CooldownService (the X key comes in 0.1.10) sweeps the master pickaxe in the hotbar and
	 * in the inventory screen; a plain netherite pickaxe and the twin of the same master stay clean, and the master itself
	 * is not on cooldown (drawing, digging, use are never blocked). A trip to the nether starts a new client player with
	 * empty cooldowns: the level-change resync brings the sweep back.
	 */
	private static void cooldowns(ClientGameTestContext context, TestSingleplayerContext singleplayer) {
		int twinSlot = MASTER_SLOTS.get("great_serpent");
		int rumbleSlot = MASTER_SLOTS.get("earth_rumble");
		singleplayer.getServer().runOnServer(server -> {
			Inventory inventory = singleplayer.getConnection().getServerPlayer().getInventory();
			ItemStack fresh = inventory.getItem(FRESH_SERPENT_SLOT);
			inventory.setItem(FRESH_SERPENT_SLOT, inventory.getItem(HEARTH_SLOT));
			inventory.setItem(SERPENT_HOTBAR_SLOT, fresh);
			inventory.setItem(PLAIN_SWORD_STASH_SLOT, inventory.getItem(PLAIN_SLOT));
			inventory.setItem(PLAIN_PICKAXE_SLOT, new ItemStack(Items.NETHERITE_PICKAXE));
		});
		context.waitFor(mc -> mc.player.getInventory().getItem(SERPENT_HOTBAR_SLOT).is(VeldarItems.GREAT_SERPENT)
			&& mc.player.getInventory().getItem(PLAIN_PICKAXE_SLOT).is(Items.NETHERITE_PICKAXE));
		check(context.computeOnClient(mc -> ClientMasterView.status(mc.player.getInventory().getItem(twinSlot).get(VeldarComponents.ARTIFACT)))
			instanceof ClientMasterView.Twin, "the old Полоз is a twin in the client's view");

		int ticks = singleplayer.getServer().computeOnServer(server -> {
			ServerPlayer player = singleplayer.getConnection().getServerPlayer();
			ItemStack fresh = player.getInventory().getItem(SERPENT_HOTBAR_SLOT);
			check(AccessService.check(player, fresh) == AccessResult.GRANTED, "the fresh Полоз answers");
			int started = CooldownService.start(PowerContext.of(player, fresh, Powers.grant(fresh, FRENZY).orElseThrow()));
			frenzyEnd = CooldownService.state(player.getUUID()).endGameTime().get(FRENZY);
			// Гул (5 s) on Гул Земли, so the shot also shows a sweep half way down
			ItemStack shovel = player.getInventory().getItem(rumbleSlot);
			check(CooldownService.start(PowerContext.of(player, shovel, Powers.grant(shovel, Veldar.id("rumble")).orElseThrow())) == 100, "rumble");
			return started;
		});
		check(ticks == 2400, "frenzy cooldown of a fresh Полоз: " + ticks);
		context.waitFor(mc -> overlay(mc, SERPENT_HOTBAR_SLOT) > 0F, 20);
		context.waitFor(mc -> overlay(mc, rumbleSlot) > 0F && overlay(mc, rumbleSlot) < 0.55F, 100);
		float rumble = context.computeOnClient(mc -> overlay(mc, rumbleSlot));
		check(rumble > 0.35F, "Гул Земли half way: " + rumble);
		float master = context.computeOnClient(mc -> overlay(mc, SERPENT_HOTBAR_SLOT));
		float twin = context.computeOnClient(mc -> overlay(mc, twinSlot));
		float plain = context.computeOnClient(mc -> overlay(mc, PLAIN_PICKAXE_SLOT));
		check(master > 0.95F, "the master is swept: " + master);
		check(twin == 0F, "the twin is not swept: " + twin);
		check(plain == 0F, "the plain pickaxe is not swept: " + plain);
		// What the GUI actually draws over each slot, through vanilla itemDecorations and so through the mixin
		List<Integer> drawn = context.computeOnClient(mc -> List.of(drawn(mc, SERPENT_HOTBAR_SLOT), drawn(mc, twinSlot),
			drawn(mc, PLAIN_PICKAXE_SLOT), drawn(mc, rumbleSlot)));
		check(drawn.subList(0, 3).equals(List.of(16, 0, 0)), "drawn sweep of the master, the twin and the plain pickaxe: " + drawn);
		check(drawn.get(3) > 0 && drawn.get(3) < 16, "Гул Земли drawn part way: " + drawn);
		check(context.computeOnClient(mc -> mc.player.getCooldowns().getCooldownPercent(CooldownProbes.of(FRENZY), 0F)) > 0.95F,
			"the frenzy group cools down on the client");
		check(!context.computeOnClient(mc -> mc.player.getCooldowns().isOnCooldown(mc.player.getInventory().getItem(SERPENT_HOTBAR_SLOT))),
			"the master's own group is free: nothing blocks its use");
		context.takeScreenshot("hotbar_cooldown");
		context.getInput().pressKey(options -> options.keyInventory);
		context.waitForScreen(InventoryScreen.class);
		// An empty slot of the main inventory: no tooltip over the hotbar row
		hover(context, EMPTY_MENU_SLOT);
		context.takeScreenshot("inventory_cooldown");
		context.setScreen(() -> null);

		// To the nether roof and back: each level change builds a new client player with empty cooldowns
		BlockPos home = context.computeOnClient(mc -> mc.player.blockPosition());
		singleplayer.getServer().runCommand("execute in minecraft:the_nether run tp @a 0.5 128 0.5");
		context.waitFor(mc -> mc.level != null && mc.level.dimension() == Level.NETHER && mc.player != null, 200);
		singleplayer.getConnection().waitForChunksRender();
		context.waitFor(mc -> drawn(mc, SERPENT_HOTBAR_SLOT) > 0, 40);
		check(context.computeOnClient(mc -> drawn(mc, twinSlot) == 0 && drawn(mc, PLAIN_PICKAXE_SLOT) == 0),
			"still only the master in the nether");
		int remaining = singleplayer.getServer().computeOnServer(server -> {
			ServerPlayer player = singleplayer.getConnection().getServerPlayer();
			check(player.level().dimension() == Level.NETHER, "the server player is in the nether");
			return CooldownService.remainingTicks(player, FRENZY);
		});
		check(remaining > 0 && remaining < 2400, "frenzy still runs on the server: " + remaining);
		context.waitTicks(10);
		context.takeScreenshot("cooldown_after_nether");
		singleplayer.getServer().runCommand("execute in minecraft:overworld run tp @a " + home.getX() + " " + home.getY() + " " + home.getZ());
		context.waitFor(mc -> mc.level != null && mc.level.dimension() == Level.OVERWORLD && mc.player != null, 200);
		singleplayer.getConnection().waitForChunksRender();
		context.waitFor(mc -> drawn(mc, SERPENT_HOTBAR_SLOT) > 0, 40);
	}

	// A57: the integrated server stopped with the world, and the cooldown went with it; the client shows nothing either
	private static void reopenedCooldowns(ClientGameTestContext context, TestSingleplayerContext singleplayer) {
		String problems = singleplayer.getServer().computeOnServer(server -> {
			ServerPlayer player = singleplayer.getConnection().getServerPlayer();
			StringBuilder out = new StringBuilder();
			// Still within the old cooldown: had it survived, it would be running now
			long now = server.overworld().getGameTime();
			if (now >= frenzyEnd) out.append("the reopened world is past the old end ").append(now).append(" >= ").append(frenzyEnd).append("; ");
			if (!CooldownService.ready(player, FRENZY)) {
				out.append("frenzy still cooling: ").append(CooldownService.remainingTicks(player, FRENZY)).append("; ");
			}
			if (!CooldownService.state(player.getUUID()).isEmpty()) out.append("store not empty: ").append(CooldownService.state(player.getUUID())).append("; ");
			return out.toString();
		});
		check(problems.isEmpty(), "cooldowns after reopen: " + problems);
		context.waitTicks(10);
		float probe = context.computeOnClient(mc -> mc.player.getCooldowns().getCooldownPercent(CooldownProbes.of(FRENZY), 0F));
		check(probe == 0F, "no frenzy on the client after reopen: " + probe);
		check(context.computeOnClient(mc -> overlay(mc, SERPENT_HOTBAR_SLOT)) == 0F, "the master is not swept after reopen");
		check(context.computeOnClient(mc -> drawn(mc, SERPENT_HOTBAR_SLOT)) == 0, "no sweep drawn after reopen");
		context.takeScreenshot("hotbar_after_reopen");
	}

	// The percent CooldownProbes gives an inventory stack, asked directly; drawn checks that the GUI asks it too
	private static float overlay(Minecraft mc, int inventorySlot) {
		ItemStack stack = mc.player.getInventory().getItem(inventorySlot);
		ItemCooldowns cooldowns = mc.player.getCooldowns();
		return CooldownProbes.percent(cooldowns, stack, 0F, cooldowns.getCooldownPercent(stack, 0F));
	}

	/**
	 * Rows of the cooldown sweep the GUI draws over an inventory stack (0 to 16), from vanilla itemDecorations into a
	 * fresh render state: the private itemCooldown and the GuiGraphicsExtractorMixin hook in it run as in the hotbar.
	 */
	private static int drawn(Minecraft mc, int inventorySlot) {
		GuiRenderState state = new GuiRenderState();
		new GuiGraphicsExtractor(mc, state, 0, 0).itemDecorations(mc.font, mc.player.getInventory().getItem(inventorySlot), 0, 0);
		int[] rows = {0};
		state.forEachElement(element -> {
			if (element instanceof ColoredRectangleRenderState rect && rect.col1() == COOLDOWN_FILL) rows[0] += Math.abs(rect.y1() - rect.y0());
		}, GuiRenderState.TraverseRange.ALL);
		return rows[0];
	}

	private static void expectAccess(StringBuilder out, MasterRegistry registry, ServerPlayer player, ItemStack stack, AccessResult expected,
			String what) {
		AccessResult actual = AccessService.check(player.getUUID(), stack, registry);
		if (actual != expected) out.append(what).append(" ").append(actual).append(" instead of ").append(expected).append("; ");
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
		return context.computeOnClient(mc -> tooltipLines(mc, inventorySlot));
	}

	private static List<String> tooltipLines(Minecraft mc, int inventorySlot) {
		ItemStack stack = mc.player.getInventory().getItem(inventorySlot);
		List<String> lines = stack.getTooltipLines(Item.TooltipContext.of(mc.level), mc.player, TooltipFlag.NORMAL)
			.stream().map(Component::getString).toList();
		check(lines.stream().noneMatch(l -> l.contains("veldar.")), "untranslated key in " + lines);
		return lines;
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
