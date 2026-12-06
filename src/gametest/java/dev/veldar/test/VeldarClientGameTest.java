package dev.veldar.test;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

import org.jspecify.annotations.Nullable;
import org.lwjgl.sdl.SDLKeyboard;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.Window;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.ParseResults;
import com.mojang.brigadier.context.ParsedArgument;
import com.mojang.brigadier.suggestion.Suggestion;
import com.mojang.brigadier.tree.CommandNode;
import com.mojang.serialization.DynamicOps;

import net.minecraft.client.CameraType;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.Hud;
import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.DeathScreen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.gui.screens.inventory.ShulkerBoxScreen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.multiplayer.ClientSuggestionProvider;
import net.minecraft.client.particle.DustParticle;
import net.minecraft.client.particle.ParticleEngine;
import net.minecraft.client.particle.ParticleGroup;
import net.minecraft.client.player.FirstPersonHandsAndItems;
import net.minecraft.client.renderer.item.TrackingItemStackRenderState;
import net.minecraft.client.renderer.state.gui.ColoredRectangleRenderState;
import net.minecraft.client.renderer.state.gui.GuiRenderState;
import net.minecraft.client.renderer.state.level.FirstPersonHandsAndItemsRenderState.HandRenderSelection;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.component.DataComponentPatch;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.NameAndId;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.skeleton.Skeleton;
import net.minecraft.world.entity.monster.warden.Warden;
import net.minecraft.world.entity.monster.zombie.Zombie;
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
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.entity.ShulkerBoxBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.client.gametest.v1.screenshot.TestScreenshotOptions;
import net.fabricmc.fabric.api.client.gametest.v1.world.TestWorldSave;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.fabric.api.permission.v1.PermissionContext;
import net.fabricmc.fabric.api.permission.v1.PermissionEvents;
import net.fabricmc.fabric.api.permission.v1.PermissionNode;

import eu.pb4.graves.GravesApi;
import eu.pb4.graves.grave.Grave;
import eu.pb4.graves.grave.GraveManager;
import eu.pb4.graves.registry.GraveBlockEntity;
import eu.pb4.graves.registry.GravesRegistry;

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
import net.minecraft.world.entity.item.ItemEntity;
import dev.veldar.block.BlockBreaker;
import dev.veldar.client.ClientSigns;
import dev.veldar.client.SignRow;
import dev.veldar.hud.HudConfig;
import dev.veldar.client.ManaHud;
import dev.veldar.data.HearthData;
import dev.veldar.data.ManaGrowth;
import dev.veldar.net.SignsPayload;
import dev.veldar.power.ManaClass;
import dev.veldar.artifact.Notches;
import dev.veldar.channel.Channel;
import dev.veldar.channel.ChannelService;
import dev.veldar.chase.Chase;
import dev.veldar.client.ArmorCooldownHud;
import dev.veldar.client.ClientMana;
import dev.veldar.client.ClientMasterView;
import dev.veldar.client.ClientPatrol;
import dev.veldar.client.ClientPowerTable;
import dev.veldar.client.CooldownProbes;
import dev.veldar.client.VeldarKeys;
import dev.veldar.combat.CombatClock;
import dev.veldar.command.ArtifactTarget;
import dev.veldar.command.ParsedTarget;
import dev.veldar.command.VeldarCommands;
import dev.veldar.cooldown.CooldownService;
import dev.veldar.data.MasterEntry;
import dev.veldar.data.MasterRegistry;
import dev.veldar.data.VeldarAttachments;
import dev.veldar.drought.Drought;
import dev.veldar.grave.ObeliskDeath;
import dev.veldar.hearth.HearthService;
import dev.veldar.hearth.HearthStatus;
import dev.veldar.item.VeldarBlocks;
import dev.veldar.item.VeldarComponents;
import dev.veldar.item.VeldarItems;
import dev.veldar.mana.DripService;
import dev.veldar.mana.ManaHooks;
import dev.veldar.mana.ManaRules;
import dev.veldar.mana.ManaStats;
import dev.veldar.mana.ManaService;
import dev.veldar.master.MasterDef;
import dev.veldar.master.MasterService;
import dev.veldar.master.Masters;
import dev.veldar.memory.MemoryCounter;
import dev.veldar.patrol.Patrol;
import dev.veldar.patrol.Wicket;
import dev.veldar.net.PowerTablePayload;
import dev.veldar.net.PriceQuotePayload;
import dev.veldar.net.VersionCheck;
import dev.veldar.petrel.BeatenPath;
import dev.veldar.petrel.BeatenPathRules;
import dev.veldar.petrel.RouteData;
import dev.veldar.power.DispatchReport;
import dev.veldar.power.LoadoutEntry;
import dev.veldar.power.LoadoutService;
import dev.veldar.power.PowerContext;
import dev.veldar.power.PowerGrant;
import dev.veldar.power.PowerKey;
import dev.veldar.power.PowerEffects;
import dev.veldar.power.Powers;
import dev.veldar.power.Toggles;
import dev.veldar.power.table.PowerTable;
import dev.veldar.power.table.PowerTables;
import dev.veldar.rescue.LodgeDebt;
import dev.veldar.rescue.Tocsin;
import dev.veldar.sign.Sign;
import dev.veldar.sign.SignIds;
import dev.veldar.sign.SignService;
import dev.veldar.starfall.CatchFall;
import dev.veldar.text.Cues.Cue;
import dev.veldar.text.Texts;
import dev.veldar.trail.Mark;
import dev.veldar.trail.TrailMemory;
import dev.veldar.windfall.Berserk;
import dev.veldar.windfall.Undercut;

// Client game tests: `./gradlew runClientGameTest` (locally, and in CI under xvfb-run, see
// .github/workflows/build.yml). Screenshots: build/run/clientGameTest/screenshots/
@SuppressWarnings("UnstableApiUsage")
public class VeldarClientGameTest implements FabricClientGameTest {
	private static final int SWORD_SLOT = 0;
	private static final int PLAIN_SLOT = 1;
	private static final int HOTBAR_MENU_START = 36;
	// 0.1.12: the shulker box screen has the box's 27 slots, then the main inventory, then the hotbar
	private static final int SHULKER_HOTBAR_START = 54;
	private static final int SHULKER_TEST_SLOT = 7;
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
	// 0.2.1 powers: the pickaxe's X (stage 2), the shovel's X (stage 1), the helmet's X with an empty hand (stage 1), the Z of
	// the helmet, the chest and the leggings (stage 2)
	private static final Identifier BINDWEED = SignIds.BINDWEED;
	private static final Identifier TRENCH = Veldar.id("trench");
	private static final Identifier PATROL = Veldar.id("patrol");
	private static final Identifier WICKET = Veldar.id("wicket");
	private static final Identifier OTSVET = Veldar.id("otsvet");
	private static final Identifier BULWARK = Veldar.id("bulwark");
	private static final Identifier WAYMARKS = Veldar.id("waymarks");
	private static final Identifier LEAP = Veldar.id("leap");
	// 0.2.6: the Набат of the Железное Сердце (stage 1)
	private static final Identifier TOCSIN = Veldar.id("tocsin");
	// 0.2.4: Подруб, the toggle of Бурелом on H (stage 1)
	private static final Identifier UNDERCUT = Veldar.id("undercut");
	private static final Identifier CATCH_FALL = Veldar.id("catch_fall");
	// 0.2.8: an id that is no player on any list, so only the stop and start hooks can take a fall of it away
	private static final UUID LIFECYCLE_ID = UUID.fromString("3b2a7c10-6d4e-4f58-9a13-5c0e8b7d2f04");
	// The color vanilla's itemCooldown fills the swept part of a slot with
	private static final int COOLDOWN_FILL = 0x7FFFFFFF;
	// Where the 0.1.9 bindweed cooldown ends in game time, checked against the reopened world
	private static long bindweedEnd;
	// The length the cooldown test starts Вьюн with: the real one (160 ticks) would end during the trip to the nether
	private static final int LONG_COOLDOWN = 2400;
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
		// The recorder of the cues, before the first of them can sound
		CueLog.global();
		TestWorldSave save;
		Components before;
		try (TestSingleplayerContext singleplayer = context.worldBuilder().create()) {
			save = singleplayer.getWorldSave();
			singleplayer.getConnection().waitForChunksRender();
			context.takeScreenshot("veldar-world");
			powerTableSync(context, singleplayer);
			before = framedSword(context, singleplayer);
			masters(context, singleplayer);
			registry(context, singleplayer);
			cooldowns(context, singleplayer);
			check(singleplayer.getServer().computeOnServer(server -> CooldownService.snapshot().containsKey(
				singleplayer.getConnection().getServerPlayer().getUUID())), "bindweed still in the store when the world closes");
			// 0.2.8: a Падучая and a fall measured that must not outlive this run
			check(singleplayer.getServer().computeOnServer(server -> {
				TrailMemory.place(server.overworld(), LIFECYCLE_ID, CATCH_FALL, "small", Vec3.ZERO, 2400);
				CatchFall.remember(LIFECYCLE_ID, Level.OVERWORLD, 64.0);
				return !TrailMemory.isEmpty() && CatchFall.known(LIFECYCLE_ID);
			}), "a Падучая and a fall are there while the world is open");
		}
		// A57: the server stopped with the world and its stop hook emptied the store (the server thread is done by now)
		check(CooldownService.snapshot().isEmpty(), "cooldowns kept past the server stop: " + CooldownService.snapshot());
		// 0.2.8: the stop emptied the short marks and forgot the falls measured; then a stale mark and fall are planted for the
		// next start to find (the server thread is done, so the test thread may touch the stores)
		check(TrailMemory.isEmpty(), "marks kept past the server stop: " + TrailMemory.snapshot());
		check(!CatchFall.known(LIFECYCLE_ID), "a fall measured kept past the server stop");
		TrailMemory.restore(List.of(new Mark(1_000_000L, LIFECYCLE_ID, CATCH_FALL, "small", Level.OVERWORLD, Vec3.ZERO, 0L, Long.MAX_VALUE / 4)));
		CatchFall.remember(LIFECYCLE_ID, Level.OVERWORLD, 64.0);
		// 0.2.1: the stop also cleared the server's power table (the next world loads its own); the client's copy goes with
		// the disconnect
		check(PowerTables.server() == PowerTable.EMPTY, "the server's power table kept past the server stop: revision " + PowerTables.server().revision());
		context.waitFor(mc -> ClientPowerTable.get() == PowerTable.EMPTY, 20);
		// The registry view goes with the connection: a stale one would satisfy the wait after the reopen
		context.waitFor(mc -> !ClientMasterView.received(), 20);
		// 0.2.2: and the Ether view
		context.waitFor(mc -> !ClientMana.received(), 20);

		UUID reopenedPlayer;
		try (TestSingleplayerContext singleplayer = save.open()) {
			// 0.2.8: a server starts with no marks and no falls of a run before (its start hook)
			check(TrailMemory.isEmpty(), "marks kept past the server start: " + TrailMemory.snapshot());
			check(!CatchFall.known(LIFECYCLE_ID), "a fall measured kept past the server start");
			singleplayer.getConnection().waitForChunksRender();
			reopenedPlayer = singleplayer.getServer().computeOnServer(server -> singleplayer.getConnection().getServerPlayer().getUUID());
			// The second server loaded its own table and the new connection got it again
			powerTableSync(context, singleplayer);
			// The framed sword is the same instance after the world is saved and opened again
			Components after = singleplayer.getServer().computeOnServer(server ->
				Components.of(singleplayer.getConnection().getServerPlayer().getInventory().getItem(SWORD_SLOT)));
			check(before.equals(after), "framed sword changed across reopen: " + before + " -> " + after);
			reopenedRegistry(context, singleplayer);
			reopenedCooldowns(context, singleplayer);
			keys(context, singleplayer);
			mana(context, singleplayer);
			manaGauge(context, singleplayer);
			wicketSigns(context, singleplayer);
			commands(context, singleplayer);
			shulkerAccepts(context, singleplayer);
			commandReplies(context, singleplayer);
			tocsinEdge(context, singleplayer);
			combatSilence(context, singleplayer);
			keyH(context, singleplayer);
			catchFall(context, singleplayer);
			beatenPath(context, singleplayer);
			trenchPress(context, singleplayer);
			windfall(context, singleplayer);
			berserk(context, singleplayer);
			drought(context, singleplayer);
			patrol(context, singleplayer);
			chase(context, singleplayer);
			obelisk(context, singleplayer);
			// 0.2.2: the accounting of the Ether is there while the server runs
			check(ManaStats.spentCenti(reopenedPlayer, BINDWEED) > 0, "the press of Вьюн was counted: " + ManaStats.spentBy(reopenedPlayer));
		}
		// ...and gone with the server, like the cooldowns: nothing of a run survives into the next
		check(ManaStats.spentBy(reopenedPlayer).isEmpty(), "the Ether accounting kept past the server stop: " + ManaStats.spentBy(reopenedPlayer));
		// 0.2.3: the combat clock that still ran when the world closed (combatSilence) went with the stop hook, not with the leave
		check(CombatClock.snapshot().isEmpty(), "the combat clock kept past the server stop: " + CombatClock.snapshot());
		// 0.2.11: the trees on their way down, the memory of laid logs and the stacks of Сухота are gone with the server
		check(Undercut.pending() == 0 && Undercut.rememberedOwners() == 0, "trees or laid logs kept past the server stop: " + Undercut.pending() + ", " + Undercut.rememberedOwners());
		check(Drought.carriers() == 0, "stacks kept past the server stop: " + Drought.carriers());
		// 0.2.12: the След left on a living mob and the sessions of the Обход are gone with the server
		check(Chase.size() == 0, "a След kept past the server stop: " + Chase.size());
		check(Patrol.sessions() == 0, "a session of the Обход kept past the server stop: " + Patrol.sessions());
		check(Wicket.states() == 0, "a Wicket state kept past the server stop: " + Wicket.states());
		// 0.2.7: the obelisks of a world are in its saved data; the registry of the module is dropped with the server
		check(GraveManager.INSTANCE == null, "the obelisk registry kept past the server stop");
	}

	// 0.3.7: the two signs use the ordinary payload, sprite and lang lookup; advancing the client clock expires both rings
	private static void wicketSigns(ClientGameTestContext context, TestSingleplayerContext singleplayer) {
		singleplayer.getServer().runOnServer(server -> {
			ServerPlayer player = singleplayer.getConnection().getServerPlayer();
			SignService.set(player, WICKET, 160, 160, Sign.NO_NUMBER);
			SignService.set(player, OTSVET, 400, 400, Sign.NO_NUMBER);
		});
		context.waitFor(mc -> ClientSigns.get().size() == 2, 20);
		check(context.computeOnClient(mc -> {
			for (ClientSigns.Shown shown : ClientSigns.get()) {
				Sign sign = shown.sign();
				int duration = sign.id().equals(WICKET) ? 160 : sign.id().equals(OTSVET) ? 400 : 0;
				if (duration == 0 || sign.total() != duration || sign.hasNumber()) return false;
				Identifier texture = Identifier.fromNamespaceAndPath(sign.id().getNamespace(), "textures/gui/sprites/" + sign.sprite().getPath() + ".png");
				if (mc.getResourceManager().getResource(texture).isEmpty()) return false;
				String name = sign.id().equals(WICKET) ? "В потёмках" : "Отсвет";
				if (!Component.translatable(sign.nameKey()).getString().equals(name)) return false;
			}
			return true;
		}), "wicket and otsvet have their durations, sprites, names and no number");
		context.takeScreenshot("wicket_signs");
		context.runOnClient(mc -> {
			for (int i = 0; i < 160; i++) ClientSigns.advance(false);
		});
		check(context.computeOnClient(mc -> ClientSigns.get().stream().allMatch(shown -> shown.sign().id().equals(WICKET)
			? ClientSigns.remaining(shown, 0F) == 0 : ClientSigns.remaining(shown, 0F) <= 240)), "wicket expires before otsvet");
		context.runOnClient(mc -> {
			for (int i = 0; i < 240; i++) ClientSigns.advance(false);
		});
		check(context.computeOnClient(mc -> ClientSigns.get().stream().allMatch(shown -> ClientSigns.remaining(shown, 0F) == 0)), "both rings expire");
		singleplayer.getServer().runOnServer(server -> SignService.clear(singleplayer.getConnection().getServerPlayer()));
		context.waitFor(mc -> ClientSigns.get().isEmpty(), 20);
	}

	/**
	 * 0.2.6: the Набат edge as the player sees it. The Железное Сердце is worn at stage 1; a lethal hit (a generic one of 150)
	 * is struck through the server, as a mob's would be: the player stays alive on 1 health with the debt, the server tells him
	 * by the bell sign with the debt, the client's own copy of the player has the health and the
	 * slowdown, and the cooling chest piece shows beside the hotbar. The red dust ring of the bell lies round him in the
	 * screenshot. Put back after: the edge, the debt of the Lodge and the cooldown are taken off.
	 */
	private static void tocsinEdge(ClientGameTestContext context, TestSingleplayerContext singleplayer) {
		singleplayer.getServer().runOnServer(server -> {
			ServerPlayer player = singleplayer.getConnection().getServerPlayer();
			check(player.getItemBySlot(EquipmentSlot.CHEST).is(VeldarItems.IRON_HEART), "Железное Сердце on the chest: " + player.getItemBySlot(EquipmentSlot.CHEST));
			CooldownService.resetAll(player);
			CombatClock.clear(player);
			ManaService.fill(player);
			player.setHealth(player.getMaxHealth());
		});
		context.waitFor(mc -> mc.player.getItemBySlot(EquipmentSlot.CHEST).is(VeldarItems.IRON_HEART) && mc.player.getHealth() >= mc.player.getMaxHealth(), 20);
		context.runOnClient(mc -> {
			mc.gui.hud.getChat().clearMessages(false);
			mc.gui.hud.setOverlayMessage(Component.empty(), false);
		});
		OVERLAY.clear();
		int ether = singleplayer.getServer().computeOnServer(server -> ManaService.centi(singleplayer.getConnection().getServerPlayer()));
		singleplayer.getServer().runOnServer(server -> {
			ServerPlayer player = singleplayer.getConnection().getServerPlayer();
			player.hurtServer(player.level(), player.level().damageSources().generic(), 150.0F);
		});
		context.waitFor(mc -> ClientSigns.get().stream().anyMatch(shown -> shown.sign().id().equals(SignIds.TOCSIN)), 20);
		context.waitFor(mc -> mc.player.getHealth() <= 1.0F && mc.player.getAttribute(Attributes.MOVEMENT_SPEED).hasModifier(Veldar.id("tocsin_edge")), 20);
		// The heart bar flashes its old health for a second after a hit, and the ring of the entry bell has faded: the shot is
		// taken just after the second bell (40 ticks after the first), when the hearts have settled and the ring is fresh
		context.waitTicks(43);
		String particles = context.computeOnClient(mc -> mc.particleEngine.countParticles());
		Veldar.LOGGER.info("[Veldar] частиц у клиента после второго колокола: {}", particles);
		// «SQ 96 T 96»: the ring is 48 points of 2 dust particles, a fresh one after the second bell
		check(Integer.parseInt(particles.substring(particles.indexOf("T ") + 2).trim()) >= 90, "the ring of the bell is in the air: " + particles);
		context.takeScreenshot("tocsin_edge");
		check(singleplayer.getServer().computeOnServer(server -> {
			ServerPlayer player = singleplayer.getConnection().getServerPlayer();
			// Natural regeneration pays the debt on the edge: the health stays at 1 while the debt of 19 goes down
			float debt = Tocsin.edge(player) == null ? -1.0F : Tocsin.edge(player).debt();
			Veldar.LOGGER.info("[Veldar] долг на краю после 43 тиков естественного лечения: {}", debt);
			return player.isAlive() && player.getHealth() == 1.0F && Tocsin.onEdge(player) && debt > 0.0F && debt < 19.0F && !CooldownService.ready(player, TOCSIN)
				&& ManaService.centi(player) == ether && player.getActiveEffects().isEmpty();
		}), "alive on the edge on 1 health (healing goes to the debt), the cooldown running, the Ether untouched, no vanilla effect");
		check(context.computeOnClient(mc -> mc.player.getActiveEffects().isEmpty() && ArmorCooldownHud.cooling(mc.player, 0F).size() == 1
			&& ArmorCooldownHud.cooling(mc.player, 0F).getFirst().is(VeldarItems.IRON_HEART)), "the client has no effect and shows the cooling chest piece");

		singleplayer.getServer().runOnServer(server -> {
			ServerPlayer player = singleplayer.getConnection().getServerPlayer();
			Tocsin.release(player);
			LodgeDebt.clear(player);
			CooldownService.resetAll(player);
			player.setHealth(player.getMaxHealth());
		});
		context.waitFor(mc -> mc.player.getHealth() >= mc.player.getMaxHealth() && !mc.player.getAttribute(Attributes.MOVEMENT_SPEED).hasModifier(Veldar.id("tocsin_edge")), 20);
		// The dust of the last bell would hang in the next shots
		context.runOnClient(mc -> {
			mc.particleEngine.clearParticles();
			mc.gui.hud.setOverlayMessage(Component.empty(), false);
		});
	}

	/**
	 * 0.2.8: the Подхват as the player sees it. In survival, in the Звездопад boots only (genuine, with access) and with a full
	 * flask, the player is put 12 blocks over the ground and falls in the real physics of the integrated server: his health does
	 * not change, the server takes the big drop (0.90 of the flask), the action bar reads «Падучих: 1» and a gold Падучая stands
	 * where he landed (the screenshot shows the ring and the star). Put 12 blocks over the same spot again he is thrown up before
	 * the ground: the client's own y rises well over the ground again, the health is still full, nothing more is taken and no
	 * second Падучая or line comes (the screenshot at the top of the throw). Put back after: armor, marks, flask, place.
	 */
	private static void catchFall(ClientGameTestContext context, TestSingleplayerContext singleplayer) {
		// The numbers below are exact: regeneration stands still for the scene
		ManaHooks.RegenPause realPause = ManaHooks.setRegenPause(player -> true);
		try {
			catchFallSteps(context, singleplayer);
		} finally {
			ManaHooks.setRegenPause(realPause);
		}
	}

	private static void catchFallSteps(ClientGameTestContext context, TestSingleplayerContext singleplayer) {
		record Start(double x, double y, double z, List<ItemStack> worn) {
		}
		Start start = singleplayer.getServer().computeOnServer(server -> {
			ServerPlayer player = singleplayer.getConnection().getServerPlayer();
			check(player.getItemBySlot(EquipmentSlot.FEET).is(VeldarItems.STARFALL), "Звездопад on the feet: " + player.getItemBySlot(EquipmentSlot.FEET));
			List<ItemStack> saved = List.of(player.getItemBySlot(EquipmentSlot.HEAD).copy(), player.getItemBySlot(EquipmentSlot.CHEST).copy(),
				player.getItemBySlot(EquipmentSlot.LEGS).copy());
			player.setItemSlot(EquipmentSlot.HEAD, ItemStack.EMPTY);
			player.setItemSlot(EquipmentSlot.CHEST, ItemStack.EMPTY);
			player.setItemSlot(EquipmentSlot.LEGS, ItemStack.EMPTY);
			CooldownService.resetAll(player);
			CombatClock.clear(player);
			TrailMemory.clear();
			CatchFall.forget(player);
			ManaService.fill(player);
			player.setHealth(player.getMaxHealth());
			check(LoadoutService.sounding(player, CATCH_FALL) != null, "the boots sound");
			return new Start(player.getX(), player.getY(), player.getZ(), saved);
		});
		context.waitFor(mc -> mc.player.getItemBySlot(EquipmentSlot.HEAD).isEmpty() && mc.player.getItemBySlot(EquipmentSlot.CHEST).isEmpty()
			&& mc.player.getItemBySlot(EquipmentSlot.LEGS).isEmpty() && mc.player.getItemBySlot(EquipmentSlot.FEET).is(VeldarItems.STARFALL), 20);
		context.runOnClient(mc -> {
			mc.gui.hud.getChat().clearMessages(false);
			mc.gui.hud.setOverlayMessage(Component.empty(), false);
			mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
			mc.player.setXRot(28F);
		});
		OVERLAY.clear();
		int full = singleplayer.getServer().computeOnServer(server -> ManaService.centi(singleplayer.getConnection().getServerPlayer()));

		// The first fall: 12 blocks, a big landing
		singleplayer.getServer().runOnServer(server -> singleplayer.getConnection().getServerPlayer().teleportTo(start.x(), start.y() + 12.0, start.z()));
		context.waitFor(mc -> ClientSigns.get().stream().anyMatch(shown -> shown.sign().id().equals(SignIds.CATCH_FALL) && shown.sign().number() == 1), 200);
		context.waitFor(mc -> mc.player.onGround() && mc.player.getY() < start.y() + 0.5, 40);
		context.waitTicks(4);
		long landed = singleplayer.getServer().computeOnServer(server -> {
			ServerPlayer player = singleplayer.getConnection().getServerPlayer();
			check(player.getHealth() >= player.getMaxHealth(), "the fall of 12 blocks hurt nothing: " + player.getHealth());
			check(ManaService.centi(player) == full - 90, "the big drop was paid: " + ManaService.centi(player) + " of " + full);
			check(player.getActiveEffects().isEmpty(), "no vanilla effect");
			List<Mark> marks = CatchFall.marksOf(player);
			check(marks.size() == 1 && marks.getFirst().kind().equals("big"), "one big Падучая: " + marks);
			check(Math.abs(marks.getFirst().pos().x - start.x()) < 0.7 && Math.abs(marks.getFirst().pos().y - start.y()) < 0.1,
				"where he landed: " + marks.getFirst().pos() + ", he stood at " + start.x() + " " + start.y() + " " + start.z() + ", he is at " + player.position());
			return marks.getFirst().id();
		});
		check(context.computeOnClient(mc -> mc.player.getHealth() >= mc.player.getMaxHealth()), "the client agrees: not hurt");
		String particles = context.computeOnClient(mc -> mc.particleEngine.countParticles());
		Veldar.LOGGER.info("[Veldar] частиц у клиента после посадки Подхвата: {}", particles);
		check(Integer.parseInt(particles.substring(particles.indexOf("T ") + 2).trim()) >= 30, "the ring and the star are in the air: " + particles);
		context.takeScreenshot("catch_fall_landing");

		// The second fall onto the star: thrown before the ground
		context.runOnClient(mc -> mc.particleEngine.clearParticles());
		singleplayer.getServer().runOnServer(server -> singleplayer.getConnection().getServerPlayer().teleportTo(start.x(), start.y() + 12.0, start.z()));
		boolean thrown = false;
		for (int i = 0; i < 80 && !thrown; i++) {
			context.waitTicks(1);
			thrown = singleplayer.getServer().computeOnServer(server -> CatchFall.tossed(singleplayer.getConnection().getServerPlayer()));
		}
		check(thrown, "the server threw him up off the Падучая");
		context.waitFor(mc -> mc.player.getY() > start.y() + 3.0, 80);
		context.runOnClient(mc -> mc.player.setXRot(55F));
		context.waitTicks(1);
		context.takeScreenshot("catch_fall_bounce");
		String after = singleplayer.getServer().computeOnServer(server -> {
			ServerPlayer player = singleplayer.getConnection().getServerPlayer();
			List<Mark> marks = CatchFall.marksOf(player);
			boolean fine = player.getHealth() >= player.getMaxHealth() && ManaService.centi(player) == full - 90 && marks.size() == 1 && marks.getFirst().id() == landed
				&& player.getActiveEffects().isEmpty();
			return fine ? "" : "health " + player.getHealth() + ", Ether " + ManaService.centi(player) + " of " + full + ", marks " + marks + ", effects " + player.getActiveEffects();
		});
		check(after.isEmpty(), "the throw cost nothing, made no second Падучая, and hurt nothing: " + after);
		check(ClientSigns.get().stream().noneMatch(shown -> shown.sign().id().equals(SignIds.CATCH_FALL) && shown.sign().number() != 1), "no second Падучая in the sign: " + ClientSigns.get());
		// Let the chain settle on the star
		context.waitTicks(100);
		check(singleplayer.getServer().computeOnServer(server -> {
			ServerPlayer player = singleplayer.getConnection().getServerPlayer();
			return player.getHealth() >= player.getMaxHealth() && ManaService.centi(player) == full - 90 && CatchFall.marksOf(player).size() == 1;
		}), "unharmed and unpaid to the end of the chain");

		singleplayer.getServer().runOnServer(server -> {
			ServerPlayer player = singleplayer.getConnection().getServerPlayer();
			player.setItemSlot(EquipmentSlot.HEAD, start.worn().get(0));
			player.setItemSlot(EquipmentSlot.CHEST, start.worn().get(1));
			player.setItemSlot(EquipmentSlot.LEGS, start.worn().get(2));
			TrailMemory.clear();
			CatchFall.forget(player);
			CooldownService.resetAll(player);
			ManaService.fill(player);
			player.setHealth(player.getMaxHealth());
			player.teleportTo(start.x(), start.y(), start.z());
		});
		context.waitFor(mc -> mc.player.getItemBySlot(EquipmentSlot.HEAD).is(VeldarItems.NIGHT_HAG), 20);
		context.runOnClient(mc -> {
			mc.options.setCameraType(CameraType.FIRST_PERSON);
			mc.particleEngine.clearParticles();
			mc.gui.hud.setOverlayMessage(Component.empty(), false);
		});
	}

	/**
	 * 0.2.11: the Подруб as the player sees it. In survival, with the genuine Бурелом at stage 1 in his hand, the toggle is
	 * switched on by a real press of H. A tree of five oak logs with a natural crown stands six blocks north of him; the server
	 * breaks its bottom log as his client's break would. The bottom log goes with no item, the action bar reads «Берегись!
	 * Бурелом валит дерево на север», and about a second later five logs lie in a row on the ground north of the stump while the
	 * crown stays in the air (the screenshot is taken from the side). The Ether is 2 less and the 8 s pause runs. Standing by the
	 * first log and looking at it, his own client reads the speed of breaking as 1.5, and 1.0 again when he looks at the sky.
	 * Put back after: the blocks, the toggle, the pause, the Ether, the place.
	 */
	private static void windfall(ClientGameTestContext context, TestSingleplayerContext singleplayer) {
		// The numbers below are exact: regeneration stands still for the scene
		ManaHooks.RegenPause realPause = ManaHooks.setRegenPause(player -> true);
		PowerTable shipped = axeUndercutOn(singleplayer);
		try {
			windfallSteps(context, singleplayer);
		} finally {
			ManaHooks.setRegenPause(realPause);
			axeUndercutOff(singleplayer, shipped);
		}
	}

	// The shipped axe has no Подруб since 0.2.13 (off for play): the scenes of the Подруб give it back for their time
	private static PowerTable axeUndercutOn(TestSingleplayerContext singleplayer) {
		return singleplayer.getServer().computeOnServer(server -> {
			PowerTable saved = PowerTables.server();
			PowerEffects.reconcile(PowerTables.publish(TestUtil.withAxeUndercut(saved)));
			LoadoutService.invalidateAll();
			return saved;
		});
	}

	private static void axeUndercutOff(TestSingleplayerContext singleplayer, PowerTable saved) {
		singleplayer.getServer().runOnServer(server -> {
			PowerTables.restore(saved);
			PowerEffects.reconcile(saved);
			LoadoutService.invalidateAll();
		});
	}

	private static void windfallSteps(ClientGameTestContext context, TestSingleplayerContext singleplayer) {
		record Start(double x, double y, double z, int baseX, int baseY, int baseZ) {
		}
		Start start = singleplayer.getServer().computeOnServer(server -> {
			ServerPlayer player = singleplayer.getConnection().getServerPlayer();
			player.setGameMode(GameType.SURVIVAL);
			ItemStack axe = MasterService.reissue(server, Masters.byId(Veldar.id("windfall")).orElseThrow(), player.nameAndId(), 1).stack();
			player.getInventory().setItem(MASTER_SLOTS.get("windfall"), axe);
			player.setAttached(VeldarAttachments.TOGGLES, null);
			CooldownService.resetAll(player);
			CombatClock.clear(player);
			Undercut.forget(player.getUUID());
			ManaService.fill(player);
			player.setHealth(player.getMaxHealth());
			check(!Toggles.state(player, UNDERCUT), "Подруб reads off before the first flip");
			return new Start(player.getX(), player.getY(), player.getZ(), player.blockPosition().getX(), player.blockPosition().getY(), player.blockPosition().getZ() - 6);
		});
		selectHotbar(context, MASTER_SLOTS.get("windfall"));
		context.waitFor(mc -> mc.player.getMainHandItem().is(VeldarItems.WINDFALL), 20);
		context.runOnClient(mc -> {
			mc.gui.hud.getChat().clearMessages(false);
			mc.gui.hud.setOverlayMessage(Component.empty(), false);
			mc.options.setCameraType(CameraType.FIRST_PERSON);
			mc.player.setYRot(180F);
			mc.player.setXRot(10F);
		});
		OVERLAY.clear();
		// The real H switches the toggle on (no line, a cue)
		context.getInput().pressKey(VeldarKeys.THIRD);
		context.waitTicks(10);
		int ether = singleplayer.getServer().computeOnServer(server -> {
			ServerPlayer player = singleplayer.getConnection().getServerPlayer();
			check(Toggles.state(player, UNDERCUT), "Подруб is on on the server");
			return ManaService.centi(player);
		});

		// The tree: a floor of grass and room over it, five oak logs, a crown of natural leaves
		singleplayer.getServer().runOnServer(server -> {
			var level = server.overworld();
			for (int dx = -4; dx <= 4; dx++) {
				for (int dz = -13; dz <= 3; dz++) {
					level.setBlock(new BlockPos(start.baseX() + dx, start.baseY() - 1, start.baseZ() + dz), Blocks.GRASS_BLOCK.defaultBlockState(), 3);
					for (int dy = 0; dy <= 9; dy++) level.setBlock(new BlockPos(start.baseX() + dx, start.baseY() + dy, start.baseZ() + dz), Blocks.AIR.defaultBlockState(), 2);
				}
			}
			for (int dy = 0; dy < 5; dy++) level.setBlock(new BlockPos(start.baseX(), start.baseY() + dy, start.baseZ()), Blocks.OAK_LOG.defaultBlockState(), 3);
			for (int dy = 3; dy <= 5; dy++) {
				for (int dx = -2; dx <= 2; dx++) {
					for (int dz = -2; dz <= 2; dz++) {
						boolean corner = Math.abs(dx) == 2 && Math.abs(dz) == 2;
						boolean column = dx == 0 && dz == 0 && dy < 5;
						if (corner || column || (dy == 5 && (Math.abs(dx) == 2 || Math.abs(dz) == 2))) continue;
						level.setBlock(new BlockPos(start.baseX() + dx, start.baseY() + dy, start.baseZ() + dz), Blocks.OAK_LEAVES.defaultBlockState(), 3);
					}
				}
			}
		});
		context.waitTicks(10);
		context.runOnClient(mc -> mc.gui.hud.setOverlayMessage(Component.empty(), false));
		OVERLAY.clear();

		// The break, as the game mode of the server sees it from the client's packet
		singleplayer.getServer().runOnServer(server -> {
			ServerPlayer player = singleplayer.getConnection().getServerPlayer();
			BlockPos base = new BlockPos(start.baseX(), start.baseY(), start.baseZ());
			check(!player.gameMode.destroyBlock(base), "the Подруб took the break over");
			check(server.overworld().getBlockState(base).isAir(), "the bottom log is gone");
			check(server.overworld().getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class, new net.minecraft.world.phys.AABB(base).inflate(8)).isEmpty(), "and left no item");
			check(ManaService.centi(player) == ether - 200, "2 Ether paid: " + ManaService.centi(player) + " of " + ether);
			check(!CooldownService.ready(player, UNDERCUT), "the pause runs");
			check(Undercut.pending(player.getUUID()) == 1, "a tree is on its way down");
		});
		context.waitFor(mc -> OVERLAY.contains("[Наследие] Берегись! Бурелом валит дерево на север"), 20);
		check(context.computeOnClient(mc -> mc.player.getCooldowns().getCooldownPercent(
			CooldownService.probe(UNDERCUT), 0F) > 0F), "the axe shows the sweep of its pause on the client");
		// About a second later the trunk lies north of the stump, a log on each of the five cells
		boolean down = false;
		for (int i = 0; i < 60 && !down; i++) {
			context.waitTicks(2);
			down = singleplayer.getServer().computeOnServer(server -> Undercut.pending(singleplayer.getConnection().getServerPlayer().getUUID()) == 0);
		}
		check(down, "the tree came down within 120 ticks");
		singleplayer.getServer().runOnServer(server -> {
			var level = server.overworld();
			for (int i = 1; i <= 5; i++) {
				var log = level.getBlockState(new BlockPos(start.baseX(), start.baseY(), start.baseZ() - i));
				check(log.is(Blocks.OAK_LOG) && log.getValue(net.minecraft.world.level.block.RotatedPillarBlock.AXIS) == net.minecraft.core.Direction.Axis.Z, "a log along z on cell " + i + ": " + log);
			}
			for (int dy = 0; dy < 5; dy++) check(!level.getBlockState(new BlockPos(start.baseX(), start.baseY() + dy, start.baseZ())).is(Blocks.OAK_LOG), "the column is gone at " + dy);
			check(level.getBlockState(new BlockPos(start.baseX(), start.baseY() + 4, start.baseZ())).isAir() && level.getBlockState(new BlockPos(start.baseX(), start.baseY() + 4, start.baseZ() + 1)).is(Blocks.OAK_LEAVES),
				"the crown stays in the air");
		});
		// The view from the side: five blocks west of the trunk, level with its middle
		singleplayer.getServer().runOnServer(server -> singleplayer.getConnection().getServerPlayer().teleportTo(start.baseX() - 4.5, start.baseY(), start.baseZ() - 2.5));
		context.waitFor(mc -> Math.abs(mc.player.getX() - (start.baseX() - 4.5)) < 0.5, 20);
		context.runOnClient(mc -> {
			mc.player.setYRot(-80F);
			mc.player.setXRot(9F);
		});
		context.waitTicks(6);
		check(OVERLAY.contains("[Наследие] Берегись! Бурелом валит дерево на север"), "the warning is still on the action bar");
		context.takeScreenshot("windfall_trunk_lying");

		// His own log: looked at with the axe in his hand, it breaks half as fast again, as his own client reads it
		singleplayer.getServer().runOnServer(server -> singleplayer.getConnection().getServerPlayer().teleportTo(start.baseX() + 2.5, start.baseY(), start.baseZ() - 0.5));
		context.waitFor(mc -> Math.abs(mc.player.getX() - (start.baseX() + 2.5)) < 0.5, 20);
		context.runOnClient(mc -> mc.player.lookAt(EntityAnchorArgument.Anchor.EYES, Vec3.atCenterOf(new BlockPos(start.baseX(), start.baseY(), start.baseZ() - 1))));
		context.waitFor(mc -> Math.abs(mc.player.getAttributeValue(Attributes.BLOCK_BREAK_SPEED) - 1.5) < 1.0E-6, 40);
		check(singleplayer.getServer().computeOnServer(server -> singleplayer.getConnection().getServerPlayer().getAttribute(Attributes.BLOCK_BREAK_SPEED).hasModifier(Undercut.CHOP)),
			"the server has the modifier too");
		context.runOnClient(mc -> mc.player.setXRot(-80F));
		context.waitFor(mc -> Math.abs(mc.player.getAttributeValue(Attributes.BLOCK_BREAK_SPEED) - 1.0) < 1.0E-6, 40);

		// Put back
		singleplayer.getServer().runOnServer(server -> {
			ServerPlayer player = singleplayer.getConnection().getServerPlayer();
			var level = server.overworld();
			for (int dx = -4; dx <= 4; dx++) {
				for (int dz = -13; dz <= 3; dz++) {
					for (int dy = 0; dy <= 9; dy++) level.setBlock(new BlockPos(start.baseX() + dx, start.baseY() + dy, start.baseZ() + dz), Blocks.AIR.defaultBlockState(), 2);
				}
			}
			for (var item : level.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class, new net.minecraft.world.phys.AABB(player.blockPosition()).inflate(20))) item.discard();
			player.setAttached(VeldarAttachments.TOGGLES, null);
			CooldownService.resetAll(player);
			ManaService.fill(player);
			player.teleportTo(start.x(), start.y(), start.z());
		});
		context.waitFor(mc -> Math.abs(mc.player.getX() - start.x()) < 0.5 && Math.abs(mc.player.getZ() - start.z()) < 0.5, 20);
		context.runOnClient(mc -> {
			mc.player.setXRot(0F);
			mc.particleEngine.clearParticles();
			mc.gui.hud.setOverlayMessage(Component.empty(), false);
		});
	}

	/**
	 * 0.2.13: the Берсерк as the player sees it. In survival, with the genuine Бурелом at stage 1 in the hand, a real press of X
	 * starts the rage: the action bar reads «Берсерк: ярость на 10 с.», the sign «Ярость» hangs in the row with its ring, the
	 * client's own attack speed carries the modifier, the Ether is 3 less and the 20 s lock runs. The picture is taken with the
	 * angry puff over the head. Put back after: the rage, the lock, the Ether.
	 */
	private static void berserk(ClientGameTestContext context, TestSingleplayerContext singleplayer) {
		// The numbers below are exact: regeneration stands still for the scene
		ManaHooks.RegenPause realPause = ManaHooks.setRegenPause(player -> true);
		try {
			berserkSteps(context, singleplayer);
		} finally {
			ManaHooks.setRegenPause(realPause);
		}
	}

	private static void berserkSteps(ClientGameTestContext context, TestSingleplayerContext singleplayer) {
		singleplayer.getServer().runOnServer(server -> {
			ServerPlayer player = singleplayer.getConnection().getServerPlayer();
			player.setGameMode(GameType.SURVIVAL);
			ItemStack axe = MasterService.reissue(server, Masters.byId(Veldar.id("windfall")).orElseThrow(), player.nameAndId(), 1).stack();
			player.getInventory().setItem(MASTER_SLOTS.get("windfall"), axe);
			CooldownService.resetAll(player);
			CombatClock.clear(player);
			ManaService.fill(player);
			player.setHealth(player.getMaxHealth());
		});
		selectHotbar(context, MASTER_SLOTS.get("windfall"));
		context.waitFor(mc -> mc.player.getMainHandItem().is(VeldarItems.WINDFALL), 20);
		context.runOnClient(mc -> {
			mc.gui.hud.getChat().clearMessages(false);
			mc.gui.hud.setOverlayMessage(Component.empty(), false);
			mc.options.setCameraType(CameraType.FIRST_PERSON);
			mc.player.setXRot(10F);
		});
		check(!context.computeOnClient(mc -> mc.player.getAttribute(Attributes.ATTACK_SPEED).hasModifier(Berserk.SPEED)), "no rage before the press");
		OVERLAY.clear();
		int accepted = pressesAccepted(singleplayer);
		context.getInput().pressKey(VeldarKeys.ABILITY);
		for (int i = 0; i < 20 && pressesAccepted(singleplayer) != accepted + 1; i++) context.waitTicks(1);
		check(OVERLAY.isEmpty(), "the rage writes no line, the roar and the sign tell it: " + OVERLAY);
		check(pressesAccepted(singleplayer) == accepted + 1, "the press reached the server");
		check(lastReport(singleplayer).fired().equals(List.of(Berserk.POWER)), "X fired the Берсерк: " + lastReport(singleplayer));
		context.waitFor(mc -> ClientSigns.get().stream().anyMatch(shown -> shown.sign().id().equals(SignIds.BERSERK) && shown.sign().total() == 200), 20);
		context.waitFor(mc -> mc.player.getAttribute(Attributes.ATTACK_SPEED).hasModifier(Berserk.SPEED), 20);
		check(singleplayer.getServer().computeOnServer(server -> {
			ServerPlayer player = singleplayer.getConnection().getServerPlayer();
			return Berserk.raging(player) && ManaService.centi(player) == ManaService.maxCenti(player) - 300 && CooldownService.remainingTicks(player, Berserk.POWER) > 300;
		}), "the rage runs, 3 Ether and the lock");
		context.waitTicks(12);
		context.takeScreenshot("berserk_rage");

		// Put back
		singleplayer.getServer().runOnServer(server -> {
			ServerPlayer player = singleplayer.getConnection().getServerPlayer();
			Berserk.end(player);
			CooldownService.resetAll(player);
			ManaService.fill(player);
		});
		context.waitFor(mc -> !mc.player.getAttribute(Attributes.ATTACK_SPEED).hasModifier(Berserk.SPEED)
			&& ClientSigns.get().stream().noneMatch(shown -> shown.sign().id().equals(SignIds.BERSERK)), 20);
		context.runOnClient(mc -> mc.gui.hud.setOverlayMessage(Component.empty(), false));
	}

	/**
	 * 0.2.11: the Сухота as the player sees it. In survival, with the genuine Суховей at stage 1 in his hand, two zombies that
	 * stand still four blocks north of him: five full hits on the left one (the server swings the sword each time the real
	 * attack charge is full). The zombie is dried: its scale is 0.8 on the server and on the client, so it stands visibly smaller
	 * than the other, ash dust falls from it, and the drop was paid once (0.40 of the 10). Put back after: the zombies, the
	 * Ether, the place.
	 */
	private static void drought(ClientGameTestContext context, TestSingleplayerContext singleplayer) {
		ManaHooks.RegenPause realPause = ManaHooks.setRegenPause(player -> true);
		try {
			droughtSteps(context, singleplayer);
		} finally {
			ManaHooks.setRegenPause(realPause);
		}
	}

	private static void droughtSteps(ClientGameTestContext context, TestSingleplayerContext singleplayer) {
		record Start(double x, double y, double z, List<ItemStack> worn) {
		}
		Start start = singleplayer.getServer().computeOnServer(server -> {
			ServerPlayer player = singleplayer.getConnection().getServerPlayer();
			player.setGameMode(GameType.SURVIVAL);
			// The worn masters have events that the Ether must keep for (the remainder rule lifts the line of the drops to the whole
			// flask): taken off for the scene, so that the drop of 0.40 is paid and not refused
			List<ItemStack> saved = List.of(player.getItemBySlot(EquipmentSlot.HEAD).copy(), player.getItemBySlot(EquipmentSlot.CHEST).copy(),
				player.getItemBySlot(EquipmentSlot.LEGS).copy(), player.getItemBySlot(EquipmentSlot.FEET).copy());
			for (EquipmentSlot slot : List.of(EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET)) player.setItemSlot(slot, ItemStack.EMPTY);
			ItemStack sword = MasterService.reissue(server, Masters.byId(Veldar.id("dry_wind")).orElseThrow(), player.nameAndId(), 1).stack();
			player.getInventory().setItem(MASTER_SLOTS.get("dry_wind"), sword);
			CooldownService.resetAll(player);
			CombatClock.clear(player);
			ManaService.fill(player);
			player.setHealth(player.getMaxHealth());
			return new Start(player.getX(), player.getY(), player.getZ(), saved);
		});
		selectHotbar(context, MASTER_SLOTS.get("dry_wind"));
		context.waitFor(mc -> mc.player.getMainHandItem().is(VeldarItems.DRY_WIND), 20);
		context.runOnClient(mc -> {
			mc.gui.hud.getChat().clearMessages(false);
			mc.gui.hud.setOverlayMessage(Component.empty(), false);
			mc.options.setCameraType(CameraType.FIRST_PERSON);
			mc.player.setYRot(180F);
			mc.player.setXRot(8F);
		});
		// Two zombies in the sun-proof head of a zombie, standing still: the left one is the player's target
		record Pair(int dried, int plain) {
		}
		Pair pair = singleplayer.getServer().computeOnServer(server -> {
			var level = server.overworld();
			Zombie[] zombies = new Zombie[2];
			for (int i = 0; i < 2; i++) {
				Zombie zombie = EntityTypes.ZOMBIE.create(level, EntitySpawnReason.COMMAND);
				zombie.snapTo(start.x() + (i == 0 ? -0.9 : 0.9), start.y(), start.z() - 2.6, 0F, 0F);
				zombie.setNoAi(true);
				zombie.setPersistenceRequired();
				zombie.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.ZOMBIE_HEAD));
				zombie.getAttribute(Attributes.MAX_HEALTH).setBaseValue(2000.0);
				zombie.setHealth(2000.0F);
				level.addFreshEntity(zombie);
				zombies[i] = zombie;
			}
			return new Pair(zombies[0].getId(), zombies[1].getId());
		});
		context.waitFor(mc -> mc.level.getEntity(pair.dried()) != null && mc.level.getEntity(pair.plain()) != null, 40);
		// Five hits at full charge, the sword's real delay of about 13 ticks between them
		for (int hit = 1; hit <= 5; hit++) {
			context.waitTicks(14);
			singleplayer.getServer().runOnServer(server -> {
				ServerPlayer player = singleplayer.getConnection().getServerPlayer();
				Zombie zombie = (Zombie) server.overworld().getEntity(pair.dried());
				check(player.getAttackStrengthScale(0.5F) >= 0.9F, "the swing is charged: " + player.getAttackStrengthScale(0.5F));
				zombie.damageCooldownTime = 0;
				player.attack(zombie);
				// The sword has Fire Aspect: the flames would hide the zombie in the shot
				zombie.clearFire();
			});
		}
		singleplayer.getServer().runOnServer(server -> {
			ServerPlayer player = singleplayer.getConnection().getServerPlayer();
			Zombie dried = (Zombie) server.overworld().getEntity(pair.dried());
			Zombie plain = (Zombie) server.overworld().getEntity(pair.plain());
			check(Drought.stacks(dried) == 5 && Drought.dried(dried), "five stacks, dried: " + Drought.stacks(dried));
			check(Drought.stacks(plain) == 0, "the other zombie is not touched");
			check(Math.abs(dried.getAttributeValue(Attributes.SCALE) - 0.8) < 1.0E-9, "scale 0.8 on the server");
			check(ManaService.centi(player) == 960, "the drop was paid once: " + ManaService.centi(player));
			check(player.getActiveEffects().isEmpty() && dried.getActiveEffects().isEmpty(), "no vanilla effect");
		});
		// The client has the smaller zombie too, and ash dust in the air
		context.waitFor(mc -> Math.abs(((net.minecraft.world.entity.LivingEntity) mc.level.getEntity(pair.dried())).getAttributeValue(Attributes.SCALE) - 0.8) < 1.0E-6, 40);
		// The box follows the scale on the client's next tick of the entity
		context.waitFor(mc -> {
			Entity dried = mc.level.getEntity(pair.dried());
			Entity plain = mc.level.getEntity(pair.plain());
			return dried.getBbWidth() < plain.getBbWidth() * 0.85F && dried.getBbHeight() < plain.getBbHeight() * 0.85F;
		}, 40);
		singleplayer.getServer().runOnServer(server -> {
			((Zombie) server.overworld().getEntity(pair.dried())).clearFire();
			((Zombie) server.overworld().getEntity(pair.plain())).clearFire();
		});
		context.waitTicks(4);
		context.runOnClient(mc -> {
			mc.player.setXRot(6F);
			mc.gui.hud.getChat().clearMessages(false);
		});
		// An ash pass sends its dust every ten ticks: take the shot when the particles are in the air
		context.waitFor(mc -> Integer.parseInt(mc.particleEngine.countParticles().substring(mc.particleEngine.countParticles().indexOf("T ") + 2).trim()) >= 6, 60);
		context.takeScreenshot("dried_zombie_ash");

		// Put back
		singleplayer.getServer().runOnServer(server -> {
			ServerPlayer player = singleplayer.getConnection().getServerPlayer();
			for (int id : new int[] {pair.dried(), pair.plain()}) {
				Entity zombie = server.overworld().getEntity(id);
				if (zombie instanceof Zombie z) {
					Drought.clear(z);
					z.discard();
				}
			}
			player.setItemSlot(EquipmentSlot.HEAD, start.worn().get(0));
			player.setItemSlot(EquipmentSlot.CHEST, start.worn().get(1));
			player.setItemSlot(EquipmentSlot.LEGS, start.worn().get(2));
			player.setItemSlot(EquipmentSlot.FEET, start.worn().get(3));
			CooldownService.resetAll(player);
			ManaService.fill(player);
			player.teleportTo(start.x(), start.y(), start.z());
		});
		context.waitFor(mc -> mc.player.getItemBySlot(EquipmentSlot.HEAD).is(VeldarItems.NIGHT_HAG), 20);
		context.runOnClient(mc -> {
			mc.player.setXRot(0F);
			mc.particleEngine.clearParticles();
			mc.gui.hud.setOverlayMessage(Component.empty(), false);
		});
	}

	// The side of the player, south (+1, yaw 0) or north (-1, yaw 180), where 14 blocks of 9 across and 4 high are air: the scenes of
	// 0.2.8-0.2.11 left a tree and logs lying about, and a mob put into one of them would suffocate
	private static int clearSide(net.minecraft.server.level.ServerLevel level, double x, double y, double z) {
		for (int side : new int[] {-1, 1}) {
			boolean clear = true;
			for (int d = 1; d <= 14 && clear; d++) {
				for (int dx = -4; dx <= 4 && clear; dx++) {
					for (int dy = 0; dy <= 3; dy++) {
						if (!level.getBlockState(BlockPos.containing(x + dx, y + dy, z + side * d)).isAir()) clear = false;
					}
				}
			}
			if (clear) return side;
		}
		throw new AssertionError("no clear side for the scene");
	}

	/**
	 * 0.2.12: the Обход through a wall. The helmet is worn at stage 1, the hand is empty, a zombie that stands still waits behind a
	 * solid wall of stone; a real X press makes the server show it: the client keeps its id and draws it with the moon outline
	 * (0xB9C6F2) through the wall, for itself alone (no glowing on the server), and forgets it when the 6 s are over. A Warden (a boss
	 * no power touches) stands behind the same wall and is outlined in the dark colour (0x2A2F4A), only seen.
	 */
	private static void patrol(ClientGameTestContext context, TestSingleplayerContext singleplayer) {
		ManaHooks.RegenPause realPause = ManaHooks.setRegenPause(player -> true);
		try {
			patrolSteps(context, singleplayer);
		} finally {
			ManaHooks.setRegenPause(realPause);
		}
	}

	private static void patrolSteps(ClientGameTestContext context, TestSingleplayerContext singleplayer) {
		record Start(double x, double y, double z, int side, int stage, List<BlockPos> wall, List<net.minecraft.world.level.block.state.BlockState> before) {
		}
		Start start = singleplayer.getServer().computeOnServer(server -> {
			ServerPlayer player = singleplayer.getConnection().getServerPlayer();
			player.setGameMode(GameType.SURVIVAL);
			check(player.getItemBySlot(EquipmentSlot.HEAD).is(VeldarItems.NIGHT_HAG), "the helmet is worn: " + player.getItemBySlot(EquipmentSlot.HEAD));
			int stage = MasterRegistry.get(server).entry(Veldar.id("night_hag")).stage();
			MasterService.setStage(server, Veldar.id("night_hag"), 1);
			player.getInventory().setItem(PLAIN_PICKAXE_SLOT, ItemStack.EMPTY);
			CooldownService.resetAll(player);
			CombatClock.clear(player);
			ManaService.fill(player);
			// A wall of stone 7 wide and 4 high, 4 blocks ahead on the clear side (the player looks that way)
			int side = clearSide(server.overworld(), player.getX(), player.getY(), player.getZ());
			List<BlockPos> wall = new ArrayList<>();
			List<net.minecraft.world.level.block.state.BlockState> before = new ArrayList<>();
			for (int dx = -3; dx <= 3; dx++) {
				for (int dy = 0; dy <= 3; dy++) {
					BlockPos pos = BlockPos.containing(player.getX() + dx, player.getY() + dy, player.getZ() + side * 4);
					wall.add(pos);
					before.add(server.overworld().getBlockState(pos));
					server.overworld().setBlock(pos, Blocks.STONE.defaultBlockState(), 3);
				}
			}
			return new Start(player.getX(), player.getY(), player.getZ(), side, stage, wall, before);
		});
		selectHotbar(context, PLAIN_PICKAXE_SLOT);
		context.waitFor(mc -> mc.player.getMainHandItem().isEmpty() && mc.player.getItemBySlot(EquipmentSlot.HEAD).is(VeldarItems.NIGHT_HAG), 20);
		int zombieId = singleplayer.getServer().computeOnServer(server -> {
			Zombie zombie = EntityTypes.ZOMBIE.create(server.overworld(), EntitySpawnReason.COMMAND);
			zombie.snapTo(start.x(), start.y(), start.z() + start.side() * 8.0, 0F, 0F);
			zombie.setNoAi(true);
			zombie.setPersistenceRequired();
			// A zombie's head keeps the sun from burning it
			zombie.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.ZOMBIE_HEAD));
			server.overworld().addFreshEntity(zombie);
			return zombie.getId();
		});
		// The Warden, 10 blocks ahead and 2 to the side, behind the same wall: no power touches it, the Обход only shows it
		int wardenId = singleplayer.getServer().computeOnServer(server -> {
			Warden warden = EntityTypes.WARDEN.create(server.overworld(), EntitySpawnReason.COMMAND);
			warden.snapTo(start.x() + 2.0, start.y(), start.z() + start.side() * 10.0, 0F, 0F);
			warden.setNoAi(true);
			warden.setPersistenceRequired();
			server.overworld().addFreshEntity(warden);
			return warden.getId();
		});
		context.waitFor(mc -> mc.level.getEntity(zombieId) != null && mc.level.getEntity(wardenId) != null, 40);
		context.runOnClient(mc -> {
			mc.gui.hud.getChat().clearMessages(false);
			mc.gui.hud.setOverlayMessage(Component.empty(), false);
			mc.options.setCameraType(CameraType.FIRST_PERSON);
			mc.player.setYRot(start.side() > 0 ? 0F : 180F);
			mc.player.setXRot(0F);
		});
		check(context.computeOnClient(mc -> ClientPatrol.kind(mc.level.getEntity(zombieId))) == ClientPatrol.NONE, "not marked before the press");
		check(context.computeOnClient(mc -> ClientPatrol.kind(mc.level.getEntity(wardenId))) == ClientPatrol.NONE, "the Warden is not marked before the press either");
		OVERLAY.clear();
		int accepted = pressesAccepted(singleplayer);
		context.getInput().pressKey(VeldarKeys.ABILITY);
		waitForAccepted(context, singleplayer, accepted + 1);
		check(OVERLAY.stream().noneMatch(l -> l.contains("Обход")), "no Обход line: " + OVERLAY);
		check(lastReport(singleplayer).fired().equals(List.of(PATROL)), "X fired Обход: " + lastReport(singleplayer));
		// The payload reaches the client, which outlines the zombie behind the wall
		context.waitFor(mc -> ClientPatrol.kind(mc.level.getEntity(zombieId)) == ClientPatrol.ENEMY, 20);
		check(context.computeOnClient(mc -> mc.shouldEntityAppearGlowing(mc.level.getEntity(zombieId))), "the client draws it with an outline");
		// The colours are the card's own, written out here again
		check(context.computeOnClient(mc -> mc.level.getEntity(zombieId).getTeamColor()) == 0xB9C6F2, "in the moon colour");
		check(context.computeOnClient(mc -> !mc.level.getEntity(zombieId).isCurrentlyGlowing()), "and the entity itself does not glow");
		context.waitFor(mc -> ClientPatrol.kind(mc.level.getEntity(wardenId)) == ClientPatrol.WARDEN, 20);
		check(context.computeOnClient(mc -> mc.shouldEntityAppearGlowing(mc.level.getEntity(wardenId))), "the Warden is outlined too");
		check(context.computeOnClient(mc -> mc.level.getEntity(wardenId).getTeamColor()) == 0x2A2F4A, "in the dark colour");
		check(context.computeOnClient(mc -> !mc.level.getEntity(wardenId).isCurrentlyGlowing()), "and it does not glow itself");
		check(context.computeOnClient(mc -> mc.player.getTeamColor() != 0xB9C6F2 && mc.player.getTeamColor() != 0x2A2F4A), "nobody else is coloured");
		check(singleplayer.getServer().computeOnServer(server -> {
			Zombie zombie = (Zombie) server.overworld().getEntity(zombieId);
			return !zombie.isCurrentlyGlowing() && zombie.getActiveEffects().isEmpty() && Patrol.active(singleplayer.getConnection().getServerPlayer().getUUID());
		}), "no glowing on the server, and the session runs");
		check(singleplayer.getServer().computeOnServer(server -> {
			ServerPlayer player = singleplayer.getConnection().getServerPlayer();
			return ManaService.centi(player) == ManaService.maxCenti(player) - 200 && CooldownService.remainingTicks(player, PATROL) > 300;
		}), "2 Ether and the lock");
		context.waitTicks(4);
		context.takeScreenshot("patrol_outline_through_wall");
		// The 6 s are over: the client forgets the zombie by itself, the server has no session
		context.waitFor(mc -> ClientPatrol.kind(mc.level.getEntity(zombieId)) == ClientPatrol.NONE, 200);
		check(!context.computeOnClient(mc -> mc.shouldEntityAppearGlowing(mc.level.getEntity(zombieId))), "the outline is gone");
		check(!context.computeOnClient(mc -> mc.shouldEntityAppearGlowing(mc.level.getEntity(wardenId))), "also the Warden's");
		check(singleplayer.getServer().computeOnServer(server -> !Patrol.active(singleplayer.getConnection().getServerPlayer().getUUID())), "and the session");

		// Put back
		singleplayer.getServer().runOnServer(server -> {
			ServerPlayer player = singleplayer.getConnection().getServerPlayer();
			Entity zombie = server.overworld().getEntity(zombieId);
			if (zombie != null) zombie.discard();
			Entity warden = server.overworld().getEntity(wardenId);
			if (warden != null) warden.discard();
			player.removeEffect(net.minecraft.world.effect.MobEffects.DARKNESS);
			for (int i = 0; i < start.wall().size(); i++) server.overworld().setBlock(start.wall().get(i), start.before().get(i), 3);
			MasterService.setStage(server, Veldar.id("night_hag"), start.stage());
			player.getInventory().setItem(PLAIN_PICKAXE_SLOT, new ItemStack(Items.NETHERITE_PICKAXE));
			CooldownService.resetAll(player);
			ManaService.fill(player);
		});
		context.runOnClient(mc -> mc.gui.hud.setOverlayMessage(Component.empty(), false));
	}

	/**
	 * 0.2.12: the Гон. A skeleton (white, so that the green dust shows on it) that stands still and carries a След is 6 blocks ahead
	 * and 0.4 to the side, which an aimed arrow passes (it must cross the mob's own box), but the middle of the skeleton is 3.9 degrees
	 * off the aim (the player looks 5 degrees down; level it would be 7, outside the cone of 6). The bow is drawn for the shot and the
	 * picture is taken when the client has the dust of a pass of the След on screen; then the bow is let go: the server turns the arrow
	 * once, takes one drop of 0.20, the arrow hits the skeleton, and the След is still there. A След left on a living mob must not
	 * outlive the server.
	 */
	private static void chase(ClientGameTestContext context, TestSingleplayerContext singleplayer) {
		ManaHooks.RegenPause realPause = ManaHooks.setRegenPause(player -> true);
		try {
			chaseSteps(context, singleplayer);
		} finally {
			ManaHooks.setRegenPause(realPause);
		}
	}

	private static void chaseSteps(ClientGameTestContext context, TestSingleplayerContext singleplayer) {
		record Start(double x, double y, double z, int side, List<ItemStack> worn) {
		}
		Start start = singleplayer.getServer().computeOnServer(server -> {
			ServerPlayer player = singleplayer.getConnection().getServerPlayer();
			player.setGameMode(GameType.SURVIVAL);
			// The worn masters have events that the Ether must keep for (the remainder rule lifts the line of the drops to the whole
			// flask): taken off for the scene, so that the drop is paid and not refused
			List<ItemStack> saved = List.of(player.getItemBySlot(EquipmentSlot.HEAD).copy(), player.getItemBySlot(EquipmentSlot.CHEST).copy(),
				player.getItemBySlot(EquipmentSlot.LEGS).copy(), player.getItemBySlot(EquipmentSlot.FEET).copy());
			for (EquipmentSlot slot : List.of(EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET)) player.setItemSlot(slot, ItemStack.EMPTY);
			ItemStack bow = MasterService.reissue(server, Masters.byId(Veldar.id("snake_tongue")).orElseThrow(), player.nameAndId(), 1).stack();
			player.getInventory().setItem(MASTER_SLOTS.get("snake_tongue"), bow);
			player.getInventory().setItem(ARROW_SLOT, new ItemStack(Items.ARROW, 16));
			CooldownService.resetAll(player);
			CombatClock.clear(player);
			ManaService.fill(player);
			player.setHealth(player.getMaxHealth());
			return new Start(player.getX(), player.getY(), player.getZ(), clearSide(server.overworld(), player.getX(), player.getY(), player.getZ()), saved);
		});
		selectHotbar(context, MASTER_SLOTS.get("snake_tongue"));
		context.waitFor(mc -> mc.player.getMainHandItem().is(VeldarItems.SNAKE_TONGUE), 20);
		context.runOnClient(mc -> {
			mc.gui.hud.getChat().clearMessages(false);
			mc.gui.hud.setOverlayMessage(Component.empty(), false);
			mc.options.setCameraType(CameraType.FIRST_PERSON);
			mc.player.setYRot(start.side() > 0 ? 0F : 180F);
			mc.player.setXRot(5F);
		});
		// The skeleton, 6 blocks ahead and 0.4 to the side, marked by a След of the player
		int mobId = singleplayer.getServer().computeOnServer(server -> {
			ServerPlayer player = singleplayer.getConnection().getServerPlayer();
			Skeleton skeleton = EntityTypes.SKELETON.create(server.overworld(), EntitySpawnReason.COMMAND);
			skeleton.snapTo(start.x() - 0.4, start.y(), start.z() + start.side() * 6.0, 0F, 0F);
			skeleton.setNoAi(true);
			skeleton.setPersistenceRequired();
			// A skeleton's head keeps the sun from burning it
			skeleton.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.SKELETON_SKULL));
			skeleton.getAttribute(Attributes.MAX_HEALTH).setBaseValue(1000.0);
			skeleton.setHealth(1000.0F);
			server.overworld().addFreshEntity(skeleton);
			check(Chase.lay(player, skeleton), "a След laid");
			return skeleton.getId();
		});
		context.waitFor(mc -> mc.level.getEntity(mobId) != null, 40);
		context.runOnClient(mc -> mc.particleEngine.clearParticles());
		// The dust of the След falls every ten ticks
		context.waitFor(mc -> Integer.parseInt(mc.particleEngine.countParticles().substring(mc.particleEngine.countParticles().indexOf("T ") + 2).trim()) >= 1, 60);
		// (an attribute is capped at 1024, so the skeleton has 1000 and the arrows of the scene cannot kill it)
		check(singleplayer.getServer().computeOnServer(server -> ((Mob) server.overworld().getEntity(mobId)).getHealth() == 1000.0F), "the skeleton is unhurt before the shot");
		// A full draw of the real bow
		context.getInput().holdKey(options -> options.keyUse);
		context.waitFor(mc -> mc.player.isUsingItem() && mc.player.getTicksUsingItem() >= 22, 40);
		// A След lasts 12 s: laid again, so that the draw and the shot are well inside it
		singleplayer.getServer().runOnServer(server -> Chase.lay(singleplayer.getConnection().getServerPlayer(), (Mob) server.overworld().getEntity(mobId)));
		// A pass of the След sends its dust at every tenth server tick: the picture is taken when the client has some of it on screen
		context.runOnClient(mc -> mc.particleEngine.clearParticles());
		context.waitFor(mc -> Integer.parseInt(mc.particleEngine.countParticles().substring(mc.particleEngine.countParticles().indexOf("T ") + 2).trim()) >= 1, 20);
		context.takeScreenshot("chase_bow_drawn_at_marked_mob");
		context.getInput().releaseKey(options -> options.keyUse);
		// The arrow was turned at the shot and hits the skeleton 6 blocks off (an aimed one passes it by 0.4); the drop paid shows the turn
		// The skeleton's health is read on the server: the client's copy is cut to its own maximum of 20 until the attributes arrive
		boolean struck = false;
		for (int tick = 0; tick < 80 && !struck; tick++) {
			context.waitTick();
			struck = singleplayer.getServer().computeOnServer(server -> ((Mob) server.overworld().getEntity(mobId)).getHealth() < 1000.0F);
		}
		check(struck, "the arrow struck the skeleton: " + singleplayer.getServer().computeOnServer(server -> {
			ServerPlayer player = singleplayer.getConnection().getServerPlayer();
			Mob mob = (Mob) server.overworld().getEntity(mobId);
			return "mob " + (mob == null ? "gone" : mob.position() + " health " + mob.getHealth() + " alive " + mob.isAlive()) + ", player " + player.position() + " yaw "
				+ player.getYRot() + " pitch " + player.getXRot() + ", arrows " + server.overworld().getEntitiesOfClass(AbstractArrow.class, player.getBoundingBox().inflate(60)).stream()
					.map(a -> a.position() + " " + a.getDeltaMovement()).toList() + ", Ether " + ManaService.centi(player);
		}));
		singleplayer.getServer().runOnServer(server -> {
			ServerPlayer player = singleplayer.getConnection().getServerPlayer();
			Mob mob = (Mob) server.overworld().getEntity(mobId);
			check(ManaService.centi(player) == 980, "one drop of 0.20 for the turn: " + ManaService.centi(player));
			check(Chase.marked(mob), "and the След is still there");
			check(player.getActiveEffects().isEmpty() && mob.getActiveEffects().isEmpty(), "no vanilla effect");
			// A След left on a living mob: the server's stop must clear it
			mob.clearFire();
		});

		// Put back: arrows out of the air, the След left on the skeleton (it must not outlive the server), the armor on again
		singleplayer.getServer().runOnServer(server -> {
			ServerPlayer player = singleplayer.getConnection().getServerPlayer();
			for (AbstractArrow arrow : server.overworld().getEntitiesOfClass(AbstractArrow.class, player.getBoundingBox().inflate(40))) arrow.discard();
			player.setItemSlot(EquipmentSlot.HEAD, start.worn().get(0));
			player.setItemSlot(EquipmentSlot.CHEST, start.worn().get(1));
			player.setItemSlot(EquipmentSlot.LEGS, start.worn().get(2));
			player.setItemSlot(EquipmentSlot.FEET, start.worn().get(3));
			CooldownService.resetAll(player);
			ManaService.fill(player);
			check(Chase.size() == 1, "one След is left for the stop to clear: " + Chase.size());
		});
		context.waitFor(mc -> mc.player.getItemBySlot(EquipmentSlot.HEAD).is(VeldarItems.NIGHT_HAG), 20);
		context.runOnClient(mc -> {
			mc.player.setXRot(0F);
			mc.particleEngine.clearParticles();
			mc.gui.hud.setOverlayMessage(Component.empty(), false);
		});
	}

	/**
	 * 0.2.9: the Торная дорога of the Буревестник leggings as played, with the real keys and the real passes of the server. A road of
	 * cells at count 6 is laid on the server ahead of the player (the leggings' memory) and he sprints along it. First with the
	 * road given away (the seam of the Вешки), to measure a plain sprint over 40 ticks; then with the road his: the bonus climbs to
	 * +30% while he stands on it and his client has the modifier too (the attribute packet), he covers over 20% more ground than the
	 * plain sprint, the road is paid by the second above +10% (a drop of the flask, counted), every cell entered at count 6 sparks
	 * in the colour of the leggings (the particles are in the air; the screenshot is taken in the run) and no vanilla effect appears.
	 * Put back after: the route, the walker, the flask, the place and the camera.
	 */
	private static void beatenPath(ClientGameTestContext context, TestSingleplayerContext singleplayer) {
		// The numbers below are exact: regeneration stands still for the scene
		ManaHooks.RegenPause realPause = ManaHooks.setRegenPause(player -> true);
		try {
			beatenPathSteps(context, singleplayer);
		} finally {
			ManaHooks.setRegenPause(realPause);
			context.getInput().releaseKey(options -> options.keyUp);
			context.getInput().releaseKey(options -> options.keySprint);
		}
	}

	private static void beatenPathSteps(ClientGameTestContext context, TestSingleplayerContext singleplayer) {
		record Start(double x, double y, double z, float yaw, UUID leggings, int full, int price, List<ItemStack> worn, int stage) {
		}
		Identifier petrel = Veldar.id("storm_petrel");
		Start start = singleplayer.getServer().computeOnServer(server -> {
			ServerPlayer player = singleplayer.getConnection().getServerPlayer();
			ServerLevel level = player.level();
			// The other masters worn raise the line of the drops (the Калитка of the Ночница costs the whole flask): only the leggings stay on
			List<ItemStack> saved = List.of(player.getItemBySlot(EquipmentSlot.HEAD).copy(), player.getItemBySlot(EquipmentSlot.CHEST).copy(),
				player.getItemBySlot(EquipmentSlot.FEET).copy(), player.getItemBySlot(EquipmentSlot.MAINHAND).copy());
			player.setItemSlot(EquipmentSlot.HEAD, ItemStack.EMPTY);
			player.setItemSlot(EquipmentSlot.CHEST, ItemStack.EMPTY);
			player.setItemSlot(EquipmentSlot.FEET, ItemStack.EMPTY);
			player.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
			// At stage 2 or more the Вешки of the leggings are a ready event worth the whole flask of 10, which lifts the line of the
			// drops to the top (the remainder rule): the road scene runs at stage 1, as the reserve of a first game has it
			int stage = MasterRegistry.get(server).entry(petrel).stage();
			if (stage != 1) check(MasterService.setStage(server, petrel, 1) == MasterRegistry.Change.CHANGED, "the leggings at stage 1");
			LoadoutEntry entry = LoadoutService.sounding(player, BeatenPath.POWER);
			check(entry != null, "the Буревестник leggings sound");
			CombatClock.clear(player);
			CooldownService.resetAll(player);
			ManaService.fill(player);
			BeatenPath.forget(player);
			BlockPos base = player.getOnPos();
			// A straight of 30 clear blocks: ground to stand on, two blocks of air over it
			int[][] directions = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
			float[] yaws = {-90F, 90F, 0F, 180F};
			int pick = -1;
			for (int d = 0; d < directions.length && pick < 0; d++) {
				boolean clear = true;
				for (int k = 1; k <= 30 && clear; k++) {
					BlockPos ground = base.offset(directions[d][0] * k, 0, directions[d][1] * k);
					clear = !level.getBlockState(ground).isAir() && level.getBlockState(ground.above()).isAir() && level.getBlockState(ground.above(2)).isAir();
				}
				if (clear) pick = d;
			}
			check(pick >= 0, "a clear straight of 30 blocks near the start");
			BeatenPathRules rules = BeatenPathRules.current();
			long now = server.overworld().getGameTime();
			Optional<UUID> owner = Artifacts.data(player.getItemBySlot(EquipmentSlot.LEGS)).owner().map(Grant::id);
			RouteData.Route route = RouteData.get(server).route(entry.instance(), owner, now, rules.decayTicks());
			for (int k = -1; k <= 30; k++) {
				long cell = base.offset(directions[pick][0] * k, 0, directions[pick][1] * k).asLong();
				for (int i = 0; i < 6; i++) route.pass(level.dimension(), cell, now - 1 - 200L * (5 - i), rules);
			}
			int reserve = ManaRules.fullReserve(player);
			return new Start(player.getX(), player.getY(), player.getZ(), yaws[pick], entry.instance(), ManaService.centi(player),
				(int) Math.round(0.007 * reserve * 100), saved, stage);
		});
		context.waitFor(mc -> mc.player.getItemBySlot(EquipmentSlot.HEAD).isEmpty() && mc.player.getItemBySlot(EquipmentSlot.CHEST).isEmpty()
			&& mc.player.getItemBySlot(EquipmentSlot.FEET).isEmpty() && mc.player.getItemBySlot(EquipmentSlot.MAINHAND).isEmpty()
			&& mc.player.getItemBySlot(EquipmentSlot.LEGS).is(VeldarItems.STORM_PETREL), 20);
		context.runOnClient(mc -> {
			mc.gui.hud.getChat().clearMessages(false);
			mc.gui.hud.setOverlayMessage(Component.empty(), false);
			mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
		});
		context.getInput().lookAt(start.yaw(), 12F);

		// The plain sprint: the road is given away, the modifier is zero
		singleplayer.getServer().runOnServer(server -> BeatenPath.giveAway(singleplayer.getConnection().getServerPlayer(), server.getTickCount() + 100_000L));
		context.waitTicks(30);
		check(context.computeOnClient(mc -> clientBonus(mc) == 0.0), "no bonus while the road is given away");
		double plain = sprint(context, 40);
		stopAndReturn(context, singleplayer, start.x(), start.y(), start.z());

		// The road his again: the bonus climbs while he stands on it, the client's own copy of the speed gets it too
		singleplayer.getServer().runOnServer(server -> BeatenPath.giveAway(singleplayer.getConnection().getServerPlayer(), 0L));
		context.waitFor(mc -> Math.abs(clientBonus(mc) - 0.30) < 1.0E-6, 100);
		double ratio = context.computeOnClient(mc -> mc.player.getAttributeValue(Attributes.MOVEMENT_SPEED) / mc.player.getAttributeBaseValue(Attributes.MOVEMENT_SPEED));
		check(Math.abs(ratio - 1.30) < 1.0E-6, "the client's speed is +30%: " + ratio);
		String standing = singleplayer.getServer().computeOnServer(server -> {
			ServerPlayer player = singleplayer.getConnection().getServerPlayer();
			boolean fine = BeatenPath.signCount(player) == 6 && Math.abs(BeatenPath.applied(player) - 0.30) < 1.0E-9 && ManaService.centi(player) == start.full()
				&& player.getActiveEffects().isEmpty();
			return fine ? "" : "sign " + BeatenPath.signCount(player) + ", applied " + BeatenPath.applied(player) + ", Ether " + ManaService.centi(player) + " of " + start.full()
				+ ", effects " + player.getActiveEffects();
		});
		check(standing.isEmpty(), "standing on the road: the sign reads 6, +30%, nothing paid, no effect: " + standing);
		context.runOnClient(mc -> mc.particleEngine.clearParticles());
		double[] from = context.computeOnClient(mc -> new double[] {mc.player.getX(), mc.player.getZ()});
		context.getInput().holdKey(options -> options.keyUp);
		context.getInput().holdKey(options -> options.keySprint);
		context.waitTicks(20);
		String particles = context.computeOnClient(mc -> mc.particleEngine.countParticles());
		int dust = context.computeOnClient(VeldarClientGameTest::dustParticles);
		Veldar.LOGGER.info("[Veldar] частиц у клиента на торной дороге: {}, из них пыли {}", particles, dust);
		// Only dust counts: the sprint's own particles are block particles, so with no sparks there is none of it in the air (a burst is 6)
		check(dust >= 4, "the sparks of the cells entered are in the air: " + dust + " dust particles of " + particles);
		context.waitTicks(20);
		double[] to = context.computeOnClient(mc -> new double[] {mc.player.getX(), mc.player.getZ()});
		double road = Math.hypot(to[0] - from[0], to[1] - from[1]);
		context.takeScreenshot("beaten_path_run");
		context.getInput().releaseKey(options -> options.keyUp);
		context.getInput().releaseKey(options -> options.keySprint);
		Veldar.LOGGER.info("[Veldar] торная дорога: гладкий бег {} блока, по дороге {} блока за 40 тиков", plain, road);
		check(road > plain * 1.2, "more ground over the same 40 ticks on the road: " + road + " against " + plain);
		String paid = singleplayer.getServer().computeOnServer(server -> {
			ServerPlayer player = singleplayer.getConnection().getServerPlayer();
			long spent = ManaStats.spentCenti(player.getUUID(), BeatenPath.POWER);
			boolean fine = spent >= start.price() && spent <= 4L * start.price() && ManaService.centi(player) == start.full() - spent && player.getActiveEffects().isEmpty();
			return fine ? "" : "spent " + spent + " (a second costs " + start.price() + "), Ether " + ManaService.centi(player) + " of " + start.full() + ", effects "
				+ player.getActiveEffects() + ", line " + DripService.line(player) + ", weak " + DripService.isWeak(player, BeatenPath.POWER) + ", remainder "
				+ ManaService.remainder(player) + ", reserve " + ManaRules.fullReserve(player);
		});
		check(paid.isEmpty(), "the road was paid by the second and nothing else was taken: " + paid);

		// Put back
		stopAndReturn(context, singleplayer, start.x(), start.y(), start.z());
		singleplayer.getServer().runOnServer(server -> {
			ServerPlayer player = singleplayer.getConnection().getServerPlayer();
			BeatenPath.giveAway(player, 0L);
			BeatenPath.forget(player);
			RouteData.get(server).forget(start.leggings());
			player.setItemSlot(EquipmentSlot.HEAD, start.worn().get(0));
			player.setItemSlot(EquipmentSlot.CHEST, start.worn().get(1));
			player.setItemSlot(EquipmentSlot.FEET, start.worn().get(2));
			player.setItemSlot(EquipmentSlot.MAINHAND, start.worn().get(3));
			if (start.stage() != 1) MasterService.setStage(server, petrel, start.stage());
			ManaService.fill(player);
			player.teleportTo(start.x(), start.y(), start.z());
		});
		context.waitFor(mc -> mc.player.getItemBySlot(EquipmentSlot.HEAD).is(VeldarItems.NIGHT_HAG), 20);
		context.runOnClient(mc -> {
			mc.options.setCameraType(CameraType.FIRST_PERSON);
			mc.particleEngine.clearParticles();
			mc.gui.hud.setOverlayMessage(Component.empty(), false);
		});
	}

	// How many dust particles are in the air of the client (the sparks of the road are the only dust of the scene)
	private static int dustParticles(Minecraft mc) {
		try {
			Field groups = ParticleEngine.class.getDeclaredField("particles");
			Field queue = ParticleGroup.class.getDeclaredField("particles");
			groups.setAccessible(true);
			queue.setAccessible(true);
			int dust = 0;
			for (Object group : ((Map<?, ?>) groups.get(mc.particleEngine)).values()) {
				for (Object particle : (Queue<?>) queue.get(group)) {
					if (particle instanceof DustParticle) dust++;
				}
			}
			return dust;
		} catch (ReflectiveOperationException e) {
			throw new IllegalStateException(e);
		}
	}

	// The road's modifier on the client's own copy of the player, 0 when there is none
	private static double clientBonus(Minecraft mc) {
		AttributeModifier modifier = mc.player.getAttribute(Attributes.MOVEMENT_SPEED).getModifier(BeatenPath.MODIFIER);
		return modifier == null ? 0.0 : modifier.amount();
	}

	// Sprints forward for this many ticks and says how far over the ground (blocks) the client went
	private static double sprint(ClientGameTestContext context, int ticks) {
		double[] from = context.computeOnClient(mc -> new double[] {mc.player.getX(), mc.player.getZ()});
		context.getInput().holdKey(options -> options.keyUp);
		context.getInput().holdKey(options -> options.keySprint);
		context.waitTicks(ticks);
		double[] to = context.computeOnClient(mc -> new double[] {mc.player.getX(), mc.player.getZ()});
		return Math.hypot(to[0] - from[0], to[1] - from[1]);
	}

	// Lets go of the keys, waits for the sprint to end and puts the player back where the road begins
	private static void stopAndReturn(ClientGameTestContext context, TestSingleplayerContext singleplayer, double x, double y, double z) {
		context.getInput().releaseKey(options -> options.keyUp);
		context.getInput().releaseKey(options -> options.keySprint);
		context.waitTicks(10);
		singleplayer.getServer().runOnServer(server -> singleplayer.getConnection().getServerPlayer().teleportTo(x, y, z));
		context.waitTicks(10);
	}

	/**
	 * 0.2.10: the Ров as the player sees it. The master shovel in the hand, a full flask, the Hearth's circle off for the scene, the
	 * player in the flat world 30 blocks off the spawn, looking at the ground three blocks ahead and two to the side, a stone in the
	 * sixth column of the line. A real press of X (the key, the packet, the dispatcher, the node's job, one column a tick): the five columns before the
	 * stone are gone, two wide and two deep, the stone and the ground beyond it stand, the price 3 and the lock of 8 s are taken,
	 * the action bar reads «Ров: камень, 5 из 8» and the slate dust hangs over the cut (the screenshot, from behind the player).
	 * Put back after: the ground, the stone, the Hearth, the place, the flask, the camera.
	 */
	private static void trenchPress(ClientGameTestContext context, TestSingleplayerContext singleplayer) {
		// The numbers below are exact: regeneration stands still for the scene
		ManaHooks.RegenPause realPause = ManaHooks.setRegenPause(player -> true);
		try {
			trenchPressSteps(context, singleplayer);
		} finally {
			ManaHooks.setRegenPause(realPause);
		}
	}

	private static void trenchPressSteps(ClientGameTestContext context, TestSingleplayerContext singleplayer) {
		int shovelSlot = MASTER_SLOTS.get("earth_rumble");
		record Start(double x, double y, double z, Optional<GlobalPos> point, Optional<Grant> keeper) {
		}
		Start start = singleplayer.getServer().computeOnServer(server -> {
			ServerPlayer player = singleplayer.getConnection().getServerPlayer();
			HearthData hearth = HearthData.get(server);
			Start saved = new Start(player.getX(), player.getY(), player.getZ(), hearth.point(), hearth.keeper());
			// The circle of the Hearth lit near the spawn would close the ground to the Ров: off for the scene
			hearth.clear();
			ItemStack shovel = MasterService.reissue(server, Masters.byId(Veldar.id("earth_rumble")).orElseThrow(), player.nameAndId(), 1).stack();
			player.getInventory().setItem(shovelSlot, shovel);
			CooldownService.resetAll(player);
			CombatClock.clear(player);
			ManaService.fill(player);
			return saved;
		});
		selectHotbar(context, shovelSlot);
		BlockPos feet = BlockPos.containing(start.x() + 30.0, start.y(), start.z());
		singleplayer.getServer().runOnServer(server -> singleplayer.getConnection().getServerPlayer().teleportTo(feet.getX() + 0.5, feet.getY(), feet.getZ() + 0.5));
		singleplayer.getConnection().waitForChunksRender();
		context.waitFor(mc -> mc.player.getMainHandItem().is(VeldarItems.EARTH_RUMBLE) && mc.player.blockPosition().equals(feet), 40);
		// The line runs south from the column three blocks ahead and two to the east (the player stands beside it, so that his own
		// body does not hide the trench from the camera behind him): the look is mostly south, so the line goes south and its second
		// line, on his right, is the west one, between him and the first. Stone in the sixth column
		BlockPos ground = feet.below();
		BlockPos aimed = ground.south(3).east(2);
		List<BlockPos> cells = new ArrayList<>();
		for (int column = 0; column < 8; column++) {
			for (int side = 0; side < 2; side++) {
				cells.add(aimed.south(column).west(side));
				cells.add(aimed.south(column).west(side).below());
			}
		}
		BlockPos stone = aimed.south(5);
		Map<BlockPos, BlockState> before = singleplayer.getServer().computeOnServer(server -> {
			ServerPlayer player = singleplayer.getConnection().getServerPlayer();
			Map<BlockPos, BlockState> saved = new LinkedHashMap<>();
			for (BlockPos pos : cells) saved.put(pos, player.level().getBlockState(pos));
			player.level().setBlock(stone, Blocks.STONE.defaultBlockState(), 3);
			return saved;
		});
		context.waitFor(mc -> mc.level.getBlockState(stone).is(Blocks.STONE), 40);
		context.runOnClient(mc -> {
			mc.gui.hud.getChat().clearMessages(false);
			mc.gui.hud.setOverlayMessage(Component.empty(), false);
			mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
			mc.particleEngine.clearParticles();
			mc.player.lookAt(EntityAnchorArgument.Anchor.EYES, new Vec3(aimed.getX() + 0.5, aimed.getY() + 1.0, aimed.getZ() + 0.5));
		});
		context.waitTicks(3);
		BlockHitResult hit = context.computeOnClient(mc -> mc.hitResult instanceof BlockHitResult block ? block : null);
		check(hit != null && hit.getBlockPos().equals(aimed), "the crosshair is on the ground three blocks ahead: " + (hit == null ? null : hit.getBlockPos()) + " against " + aimed);
		OVERLAY.clear();
		int flask = singleplayer.getServer().computeOnServer(server -> ManaService.centi(singleplayer.getConnection().getServerPlayer()));
		int accepted = pressesAccepted(singleplayer);
		forgetCues(singleplayer);
		context.getInput().pressKey(VeldarKeys.ABILITY);
		waitForCue(context, singleplayer, Cue.INTERRUPT, 60);
		check(OVERLAY.isEmpty(), "the short trench writes no line: " + OVERLAY);
		context.waitTicks(2);
		DispatchReport report = lastReport(singleplayer);
		check(report.key() == PowerKey.X && report.fired().equals(List.of(TRENCH)), "X fired the Ров: " + report);
		check(pressesAccepted(singleplayer) == accepted + 1, "one press accepted");
		String cut = context.computeOnClient(mc -> {
			for (int column = 0; column < 8; column++) {
				for (int side = 0; side < 2; side++) {
					for (int depth = 0; depth < 2; depth++) {
						BlockPos pos = aimed.south(column).west(side).below(depth);
						boolean air = mc.level.getBlockState(pos).isAir();
						if (air != (column < 5)) return "column " + (column + 1) + " side " + side + " depth " + depth + " is " + mc.level.getBlockState(pos);
					}
				}
			}
			return mc.level.getBlockState(stone).is(Blocks.STONE) ? "" : "the stone is " + mc.level.getBlockState(stone);
		});
		check(cut.isEmpty(), "the client sees five columns cut, two wide and two deep, and the stone and the rest standing: " + cut);
		String server = singleplayer.getServer().computeOnServer(srv -> {
			ServerPlayer player = singleplayer.getConnection().getServerPlayer();
			int left = CooldownService.remainingTicks(player, TRENCH);
			if (ManaService.centi(player) != flask - 300) return "Ether " + ManaService.centi(player) + " of " + flask;
			if (left < 100 || left > 160) return "lock " + left;
			return BlockBreaker.jobsOf(player).isEmpty() ? "" : "the job is still there";
		});
		check(server.isEmpty(), "the price 3 and the lock of 8 s were taken, the job is over: " + server);
		String particles = context.computeOnClient(mc -> mc.particleEngine.countParticles());
		Veldar.LOGGER.info("[Veldar] частиц у клиента после Рова: {}", particles);
		check(Integer.parseInt(particles.substring(particles.indexOf("T ") + 2).trim()) >= 20, "the dust is in the air: " + particles);
		// The cut is done: the camera looks down on the player and the line from higher up (the way he faces no longer matters)
		context.runOnClient(mc -> mc.player.setXRot(50.0F));
		context.waitTicks(2);
		context.takeScreenshot("press_x_trench");

		singleplayer.getServer().runOnServer(srv -> {
			ServerPlayer player = singleplayer.getConnection().getServerPlayer();
			for (Map.Entry<BlockPos, BlockState> entry : before.entrySet()) player.level().setBlock(entry.getKey(), entry.getValue(), 3);
			for (ItemEntity item : player.level().getEntitiesOfClass(ItemEntity.class, new AABB(aimed).inflate(14.0))) item.discard();
			HearthData.get(srv).restore(start.point(), start.keeper());
			CooldownService.resetAll(player);
			ManaService.fill(player);
			player.teleportTo(start.x(), start.y(), start.z());
		});
		context.waitFor(mc -> mc.player.blockPosition().equals(BlockPos.containing(start.x(), start.y(), start.z())), 40);
		context.runOnClient(mc -> {
			mc.options.setCameraType(CameraType.FIRST_PERSON);
			mc.particleEngine.clearParticles();
			mc.gui.hud.setOverlayMessage(Component.empty(), false);
			mc.gui.hud.getChat().clearMessages(false);
		});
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

	// 0.1.7: the 10 masters built with MasterItems.create, in the inventory, worn, held, drawn and raised; then the Hearth
	private static void masters(ClientGameTestContext context, TestSingleplayerContext singleplayer) {
		singleplayer.getServer().runOnServer(server -> {
			ServerPlayer player = singleplayer.getConnection().getServerPlayer();
			Inventory inventory = player.getInventory();
			// Issued through the registry: genuine masters of this player (a master unknown to the registry is a silent
			// twin, which would not draw, raise or stay worn)
			for (MasterDef def : Masters.all()) {
				// Stage 2: the flows below press stage 2 keys (a fresh give is stage 1 since 0.2.1)
				inventory.setItem(MASTER_SLOTS.get(def.path()), MasterService.issue(server, def, player.nameAndId(), 2).orElseThrow().stack());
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
		expectLines(heart, "Вещь мастера · узнала руку", "Владелец: " + name, "Допуск: никто", "Ступень 1: Набат", "Ступень 2: Заслон",
			"Ступень 3: Порука", "Память: 0 ударов принято");
		// The default armor key (VeldarKeys, 0.1.10), named as the keyboard layout names it (Z on a Latin layout, Я on a
		// Russian one); the descriptions show it again from 0.2.14
		String zKey = context.computeOnClient(mc -> VeldarKeys.ARMOR.getTranslatedKeyMessage().getString());
		check(zKey.length() == 1 && context.computeOnClient(mc -> KeyMappingHelper.getBoundKeyOf(VeldarKeys.ARMOR).getValue()) == InputConstants.KEY_Z,
			"Z is the default armor key: " + zKey);
		check(heart.stream().noneMatch(l -> l.startsWith("Помнит")), "no tier line at 0: " + heart);
		// 0.2.14: the hints of the powers that sound at the item's stage (2): Набат, the heavy hit and Заслон, with the Z key as named
		// by the layout, and no Порука yet (stage 3)
		check(heart.stream().anyMatch(l -> l.startsWith("Набат: смертельный удар")) && heart.stream().anyMatch(l -> l.startsWith("Удар моба от 3")),
			"the hints of the stage 1 powers: " + heart);
		check(heart.stream().anyMatch(l -> l.equals("Заслон (" + zKey + "): 8 с берёшь на себя часть ударов")), "the hint of Заслон names the Z key: " + heart);
		check(heart.stream().noneMatch(l -> l.startsWith("Порука (")), "and none of the stage 3 Порука: " + heart);
		List<String> sword = tooltip(context, MASTER_SLOTS.get("dry_wind"));
		check("Суховей".equals(sword.getFirst()), "master name first: " + sword);
		expectLines(sword, "Вещь мастера · узнала руку", "Ступень 1: Сухота", "Ступень 2: Жажда", "Ступень 3: Перепись", "Память: 0 побеждённых");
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
		hearth(context, singleplayer);
		lodestarChannel(context, singleplayer);
	}

	/**
	 * 0.2.13: К огню with the real use key. The lit Hearth stands 25 blocks north of the player, who holds the genuine star of
	 * stage 2 and keeps the use key down for the whole channel: the server takes the 8 Ether at once (the flask stays where it
	 * is, regeneration is paused), the star is raised, and in the third-person view the amethyst ring turns at his feet while
	 * the light column stands over the Hearth ahead from the tenth tick (the first screenshot, 30 ticks into the channel).
	 * After 50 ticks he is carried to the middle of the block over the Hearth in the same rotation, the cooldown runs, the line
	 * of the arrival is on the action bar and the burst of the arrival is in the air (the second screenshot). Put back after:
	 * the key, the cooldown, the flask, the place, the camera and the hotbar.
	 */
	private static void lodestarChannel(ClientGameTestContext context, TestSingleplayerContext singleplayer) {
		// The numbers below are exact: regeneration stands still for the scene
		ManaHooks.RegenPause realPause = ManaHooks.setRegenPause(player -> true);
		try {
			lodestarChannelSteps(context, singleplayer);
		} finally {
			ManaHooks.setRegenPause(realPause);
		}
	}

	private static void lodestarChannelSteps(ClientGameTestContext context, TestSingleplayerContext singleplayer) {
		record Place(double x, double y, double z, BlockPos hearth) {
		}
		Place before = singleplayer.getServer().computeOnServer(server -> {
			ServerPlayer player = singleplayer.getConnection().getServerPlayer();
			GlobalPos point = HearthService.point(server).orElseThrow();
			check(HearthService.status(server) instanceof HearthStatus.Valid, "the Hearth burns: " + HearthService.status(server));
			Place was = new Place(player.getX(), player.getY(), player.getZ(), point.pos());
			CooldownService.resetAll(player);
			CombatClock.clear(player);
			ManaService.fill(player);
			// 25 blocks south of the Hearth on the same ground, the star in the hand
			player.teleportTo(point.pos().getX() + 0.5, point.pos().getY(), point.pos().getZ() + 25.5);
			return was;
		});
		BlockPos hearth = before.hearth();
		selectHotbar(context, MASTER_SLOTS.get("lodestar"));
		context.runOnClient(mc -> {
			mc.gui.hud.getChat().clearMessages(false);
			mc.gui.hud.setOverlayMessage(Component.empty(), false);
			mc.particleEngine.clearParticles();
			mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
		});
		// Facing the Hearth (north); the camera looks over his shoulder with the ring at his feet in view
		context.getInput().lookAt(180F, 14F);
		singleplayer.getConnection().waitForChunksRender();
		context.waitTicks(20);
		OVERLAY.clear();
		int full = singleplayer.getServer().computeOnServer(server -> ManaService.centi(singleplayer.getConnection().getServerPlayer()));

		context.getInput().holdKey(options -> options.keyUse);
		context.waitFor(mc -> mc.player.isUsingItem() && mc.player.getUseItem().is(VeldarItems.LODESTAR), 40);
		// The server hears the click a tick later than the client raises the star
		for (int i = 0; i < 20; i++) {
			if (singleplayer.getServer().computeOnServer(server -> ChannelService.running(singleplayer.getConnection().getServerPlayer()))) break;
			context.waitTicks(1);
		}
		String started = singleplayer.getServer().computeOnServer(server -> {
			ServerPlayer player = singleplayer.getConnection().getServerPlayer();
			Channel channel = ChannelService.of(player);
			if (channel == null) {
				DispatchReport report = VeldarAttachments.runtime(player).lastReport();
				return "no channel on the server, the last press said " + (report == null ? "nothing" : report.steps() + " " + report.line()) + ", overlay " + OVERLAY;
			}
			if (!channel.held()) return "the channel is not a held one";
			if (ManaService.centi(player) != full - 800) return "Ether " + ManaService.centi(player) + " of " + full;
			if (CooldownService.remainingTicks(player, Veldar.id("hearth_path")) != 0) return "a cooldown at the start";
			return "";
		});
		check(started.isEmpty(), "the held key started the channel and took the 8 Ether: " + started);
		// 30 ticks in: the ring turns at his feet and the column has stood for 20 of them
		int age = 0;
		for (int i = 0; i < 80 && age < 30; i++) {
			context.waitTicks(1);
			age = singleplayer.getServer().computeOnServer(server -> {
				Channel channel = ChannelService.of(singleplayer.getConnection().getServerPlayer());
				return channel == null ? 1000 : channel.age();
			});
		}
		check(age >= 30 && age < 50, "the channel is still running at 30 ticks: age " + age);
		check(context.computeOnClient(mc -> dustParticles(mc)) >= 10, "the ring and the column are in the air of the client");
		check(context.computeOnClient(mc -> mc.player.distanceToSqr(hearth.getX() + 0.5, hearth.getY(), hearth.getZ() + 25.5) < 1.0),
			"nobody has moved yet");
		context.takeScreenshot("lodestar_channel_ring");

		// Carried at the end
		for (int i = 0; i < 80; i++) {
			boolean running = singleplayer.getServer().computeOnServer(server -> ChannelService.running(singleplayer.getConnection().getServerPlayer()));
			if (!running) break;
			context.waitTicks(1);
		}
		String arrived = singleplayer.getServer().computeOnServer(server -> {
			ServerPlayer player = singleplayer.getConnection().getServerPlayer();
			Vec3 want = new Vec3(hearth.getX() + 0.5, hearth.getY() + 1.0, hearth.getZ() + 0.5);
			if (ChannelService.running(player)) return "still running";
			if (player.position().distanceToSqr(want) > 1.0E-6) return "at " + player.position() + ", not at " + want;
			if (ManaService.centi(player) != full - 800) return "Ether " + ManaService.centi(player) + " of " + full;
			int left = CooldownService.remainingTicks(player, Veldar.id("hearth_path"));
			return left > 0 && left <= 3600 ? "" : "cooldown " + left;
		});
		check(arrived.isEmpty(), "carried to the Hearth, paid once, cooling down: " + arrived);
		check(OVERLAY.isEmpty(), "the arrival writes no line, the click of the lodestone is its sound: " + OVERLAY);
		context.waitFor(mc -> mc.player.distanceToSqr(hearth.getX() + 0.5, hearth.getY() + 1.0, hearth.getZ() + 0.5) < 1.0, 20);
		check(context.computeOnClient(mc -> mc.player.isUsingItem()), "the key is still down, the star stays raised");
		context.runOnClient(mc -> mc.player.setXRot(18F));
		context.waitTicks(2);
		check(context.computeOnClient(mc -> dustParticles(mc)) >= 5, "the burst of the arrival is in the air");
		context.takeScreenshot("lodestar_arrived");

		context.getInput().releaseKey(options -> options.keyUse);
		context.waitFor(mc -> !mc.player.isUsingItem(), 40);
		singleplayer.getServer().runOnServer(server -> {
			ServerPlayer player = singleplayer.getConnection().getServerPlayer();
			check(!ChannelService.running(player), "letting go after the arrival cancels nothing");
			CooldownService.resetAll(player);
			ManaService.fill(player);
			player.teleportTo(before.x(), before.y(), before.z());
		});
		context.waitTicks(10);
		context.runOnClient(mc -> {
			mc.options.setCameraType(CameraType.FIRST_PERSON);
			mc.particleEngine.clearParticles();
			mc.gui.hud.setOverlayMessage(Component.empty(), false);
			mc.gui.hud.getChat().clearMessages(false);
		});
		selectHotbar(context, HEARTH_SLOT);
	}

	/**
	 * 0.1.13: the Hearth lit through the real input, a right click on the ground with the item selected: none burns, so
	 * the gate lets it through, the point and the keeper are bound, the line comes in chat and the item is used up. Then
	 * the lodestar points home: bright when facing the lit Hearth.
	 */
	private static void hearth(ClientGameTestContext context, TestSingleplayerContext singleplayer) {
		check(singleplayer.getServer().computeOnServer(HearthService::status) == HearthStatus.NONE, "no Hearth burns yet");
		BlockPos at = context.computeOnClient(mc -> mc.player.blockPosition().north(3).east());
		selectHotbar(context, HEARTH_SLOT);
		// The middle of the ground's top face under `at`: the click puts the block exactly there
		context.runOnClient(mc -> mc.player.lookAt(EntityAnchorArgument.Anchor.EYES, Vec3.atBottomCenterOf(at)));
		context.waitTicks(2);
		BlockHitResult aimed = context.computeOnClient(mc -> mc.hitResult instanceof BlockHitResult hit ? hit : null);
		check(aimed != null && aimed.getBlockPos().equals(at.below()) && aimed.getDirection() == Direction.UP,
			"aimed at the ground under the Hearth: " + (aimed == null ? null : aimed.getBlockPos() + " " + aimed.getDirection()));
		context.getInput().pressKey(options -> options.keyUse);
		context.waitFor(mc -> mc.level.getBlockState(at).is(VeldarBlocks.LAST_HEARTH), 40);
		// The server binds the point on its own tick; the old line was waited for, the bind itself is waited for now
		for (int i = 0; i < 20 && !(singleplayer.getServer().computeOnServer(HearthService::status) instanceof HearthStatus.Valid); i++) context.waitTicks(1);
		check(CHAT.stream().noneMatch(line -> line.contains("Здесь теперь ваш дом")), "lighting it writes no line, the lodestone's click is its sound: " + CHAT);
		String bound = singleplayer.getServer().computeOnServer(server -> {
			ServerPlayer player = singleplayer.getConnection().getServerPlayer();
			GlobalPos expected = GlobalPos.of(player.level().dimension(), at);
			if (!(HearthService.status(server) instanceof HearthStatus.Valid(GlobalPos point)) || !point.equals(expected)) {
				return "status " + HearthService.status(server) + ", expected " + expected;
			}
			return HearthService.keeper(server).equals(Optional.of(Grant.of(player))) ? "" : "keeper " + HearthService.keeper(server);
		});
		check(bound.isEmpty(), "the Hearth is bound where it was placed: " + bound);
		check(context.computeOnClient(mc -> mc.player.getInventory().getItem(HEARTH_SLOT).isEmpty()), "the item is used up");
		context.getInput().lookAt(at);
		singleplayer.getConnection().waitForChunksRender();
		context.waitTicks(10);
		context.takeScreenshot("hearth_placed");

		// Every lodestar of the player was aimed at once; facing the Hearth the held one shows the bright frame
		selectHotbar(context, MASTER_SLOTS.get("lodestar"));
		context.waitFor(mc -> new LodestoneTracker(Optional.of(GlobalPos.of(mc.level.dimension(), at)), false)
			.equals(mc.player.getMainHandItem().get(DataComponents.LODESTONE_TRACKER)), 40);
		context.getInput().lookAt(at);
		context.waitFor(mc -> heldSprite(mc, ItemDisplayContext.FIRST_PERSON_RIGHT_HAND).equals("veldar:item/lodestar_bright"), 100);
		context.waitTicks(5);
		check(context.computeOnClient(mc -> heldSprite(mc, ItemDisplayContext.FIRST_PERSON_RIGHT_HAND)).equals("veldar:item/lodestar_bright"),
			"bright when facing the lit Hearth");
		context.takeScreenshot("lodestar_points_home");

		// A second item while this Hearth burns (it also takes the used slot back, so the later layout stays: the helmet
		// that slips off lands in slot 9). The client places the block ahead of the server, the server refuses: the block
		// goes, the item comes back to the slot (the slots are sent again), the refusal is a sound, no chat line
		singleplayer.getServer().runOnServer(server ->
			singleplayer.getConnection().getServerPlayer().getInventory().setItem(HEARTH_SLOT, new ItemStack(VeldarItems.LAST_HEARTH)));
		context.waitFor(mc -> mc.player.getInventory().getItem(HEARTH_SLOT).is(VeldarItems.LAST_HEARTH));
		BlockPos second = at.west(2);
		selectHotbar(context, HEARTH_SLOT);
		context.runOnClient(mc -> mc.player.lookAt(EntityAnchorArgument.Anchor.EYES, Vec3.atBottomCenterOf(second)));
		context.waitTicks(2);
		BlockHitResult aimedSecond = context.computeOnClient(mc -> mc.hitResult instanceof BlockHitResult hit ? hit : null);
		check(aimedSecond != null && aimedSecond.getBlockPos().equals(second.below()), "aimed at the ground under the second place");
		CHAT.clear();
		context.getInput().pressKey(options -> options.keyUse);
		context.waitFor(mc -> mc.level.getBlockState(second).isAir()
			&& mc.player.getInventory().getItem(HEARTH_SLOT).is(VeldarItems.LAST_HEARTH), 20);
		String refused = singleplayer.getServer().computeOnServer(server -> {
			ServerPlayer player = singleplayer.getConnection().getServerPlayer();
			if (!player.level().getBlockState(second).isAir()) return "a second block on the server";
			if (!player.getInventory().getItem(HEARTH_SLOT).is(VeldarItems.LAST_HEARTH)) return "the server took the item";
			HearthStatus status = HearthService.status(server);
			return status.equals(new HearthStatus.Valid(GlobalPos.of(player.level().dimension(), at))) ? "" : "the point moved: " + status;
		});
		check(refused.isEmpty(), "the second Hearth refused: " + refused);
		check(CHAT.stream().noneMatch(l -> l.contains("уже горит")), "no chat line for the refusal: " + CHAT);
		context.getInput().lookAt(at);
		context.waitTicks(5);
		context.takeScreenshot("hearth_refused");
		// The two Hearth lines would cover the action bar of the later shots
		context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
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

		// The pointer: a Hearth point 20 blocks to the south (yaw 0), with no block there (Missing): the lodestar points at a
		// kept point; the sweep would take a tracker written by hand away again, as there is no point
		BlockPos ahead = context.computeOnClient(mc -> mc.player.blockPosition().south(20));
		singleplayer.getServer().runOnServer(server -> {
			ServerPlayer player = singleplayer.getConnection().getServerPlayer();
			HearthService.bind(server, GlobalPos.of(player.level().dimension(), ahead), Grant.of(player));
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
		// Forgotten: the pointer goes at once, and no Hearth burns when the real one is lit next
		singleplayer.getServer().runOnServer(HearthService::clear);
		context.waitFor(mc -> !mc.player.getMainHandItem().has(DataComponents.LODESTONE_TRACKER), 20);
		context.waitFor(mc -> heldSprite(mc, ItemDisplayContext.FIRST_PERSON_RIGHT_HAND).equals("veldar:item/lodestar_dim"), 100);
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
		// 0.1.11: no admin yet (no cheats in this world), so the client's tree has only help under /veldar
		check(context.computeOnClient(mc -> !hasSubcommand(mc, Texts.CMD_GIVE) && hasSubcommand(mc, Texts.CMD_HELP)),
			"the tree of a player who is no admin");
		adminHost = context.computeOnClient(mc -> mc.player.getUUID());
		check(singleplayer.getServer().computeOnServer(server -> VeldarPermissions.isAdmin(singleplayer.getConnection().getServerPlayer())),
			"the host is an admin through veldar:admin");
		// The permission came after the join: the admin watch sends the tree again, with the subcommands
		context.waitFor(mc -> hasSubcommand(mc, Texts.CMD_GIVE), 60);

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
		forgetCues(singleplayer);
		singleplayer.getServer().runOnServer(server ->
			check(MasterService.setOwner(server, dryWind, MISHA) == MasterRegistry.Change.CHANGED, "owner changed"));
		context.waitFor(mc -> {
			ArtifactData d = mc.player.getInventory().getItem(swordSlot).get(VeldarComponents.ARTIFACT);
			return d != null && d.owner().map(Grant::name).equals(Optional.of("Миша")) && d.stage() == 1;
		}, 30);
		ArtifactData synced = context.computeOnClient(mc -> mc.player.getInventory().getItem(swordSlot).get(VeldarComponents.ARTIFACT));
		check(synced.allowed().equals(List.of(Grant.of(ANYA))), "allowed kept in the snapshot: " + synced);
		// The old owner hears it: the interrupt, no line in the chat
		waitForCue(context, singleplayer, Cue.INTERRUPT, 20);
		check(CHAT.stream().noneMatch(line -> line.contains("больше не ваша")), "and no line in the chat: " + CHAT);
		expectLines(tooltip(context, swordSlot), "Вещь мастера · очнулась", "Владелец: Миша", "Допуск: Аня");
		context.getInput().pressKey(options -> options.keyInventory);
		context.waitForScreen(InventoryScreen.class);
		hover(context, HOTBAR_MENU_START + swordSlot);
		context.takeScreenshot("tooltip_owner_changed");
		context.setScreen(() -> null);

		// Змееуст now belongs to Миша: in this player's hands the bow does not draw, and the server says why
		forgetCues(singleplayer);
		singleplayer.getServer().runOnServer(server -> MasterService.setOwner(server, Veldar.id("snake_tongue"), MISHA));
		selectHotbar(context, MASTER_SLOTS.get("snake_tongue"));
		context.waitFor(mc -> ClientMasterView.refuses(mc.player.getUUID(), mc.player.getMainHandItem()));
		context.getInput().holdKey(options -> options.keyUse);
		context.waitTicks(10);
		check(!context.computeOnClient(mc -> mc.player.isUsingItem()), "the stranger's bow does not draw on the client");
		check(!singleplayer.getServer().computeOnServer(server -> singleplayer.getConnection().getServerPlayer().isUsingItem()),
			"nor on the server");
		waitForCue(context, singleplayer, Cue.REFUSE, 20);
		check(OVERLAY.isEmpty(), "the refusal is a sound, no line: " + OVERLAY);
		context.takeScreenshot("stranger_bow_refused");
		context.getInput().releaseKey(options -> options.keyUse);

		// Ночница now belongs to Миша: the worn helmet slips off into the first free slot at the start of the next tick
		forgetCues(singleplayer);
		singleplayer.getServer().runOnServer(server -> MasterService.setOwner(server, Veldar.id("night_hag"), MISHA));
		context.waitFor(mc -> mc.player.getItemBySlot(EquipmentSlot.HEAD).isEmpty()
			&& mc.player.getInventory().getItem(HELMET_OFF_SLOT).is(VeldarItems.NIGHT_HAG), 40);
		waitForCue(context, singleplayer, Cue.REFUSE, 20);
		check(OVERLAY.isEmpty(), "the slip is told by a sound, no line: " + OVERLAY);
		context.runOnClient(mc -> mc.options.setCameraType(CameraType.THIRD_PERSON_FRONT));
		context.waitTicks(5);
		context.takeScreenshot("armor_slipped_off");
		context.runOnClient(mc -> mc.options.setCameraType(CameraType.FIRST_PERSON));

		// Полоз reissued to this player: the old stack in the hotbar is a twin, the new one goes to the inventory
		singleplayer.getServer().runOnServer(server -> {
			ServerPlayer player = singleplayer.getConnection().getServerPlayer();
			player.getInventory().setItem(FRESH_SERPENT_SLOT,
				MasterService.reissue(server, Masters.byId(Veldar.id("great_serpent")).orElseThrow(), player.nameAndId(), 2).stack());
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
	 * 0.2.1: the power table reaches the client with the join: not EMPTY, the very table the server published (revision and
	 * all), with the 34 powers (the 33 of the docs and the Подруб kept for the axe's skill) and the 10 master files.
	 */
	private static void powerTableSync(ClientGameTestContext context, TestSingleplayerContext singleplayer) {
		context.waitFor(mc -> ClientPowerTable.get() != PowerTable.EMPTY, 40);
		PowerTable client = context.computeOnClient(mc -> ClientPowerTable.get());
		PowerTable server = singleplayer.getServer().computeOnServer(s -> PowerTables.server());
		check(client.revision() > 0, "the client's table is a published one: revision " + client.revision());
		check(client.defs().size() == 34 && client.masters().size() == 10, "34 powers and 10 master files: " + client.defs().size() + ", " + client.masters().size());
		check(client.equals(server), "the client holds what the server published");
		check(client != server, "a copy, not the server's own object");
	}

	/**
	 * 0.2.1: the overlay reads the client's own copy. A table without the cooldown of Вьюн put into ClientPowerTable alone
	 * (the server keeps the real one, and the cooldown group still runs) makes the sweep of the pickaxe vanish; the synced
	 * table puts it back. Reading the server's static instead would not notice.
	 */
	private static void clientReadsItsOwnTable(ClientGameTestContext context, TestSingleplayerContext singleplayer) {
		PowerTable synced = context.computeOnClient(mc -> ClientPowerTable.get());
		Identifier serpent = Veldar.id("great_serpent");
		PowerTable noCooldown = TestUtil.withMasterGrants(synced, "great_serpent", grants -> grants.stream().map(g -> new PowerGrant(g.power(), g.source(),
			g.key(), g.priority(), g.conditions(), g.minStage(), 0, g.params(), g.mana(), g.manaClass())).toList());
		check(!noCooldown.equals(synced) && noCooldown.masterGrants(serpent).stream().noneMatch(PowerGrant::hasCooldown), "the edited table has no cooldowns");
		context.runOnClient(mc -> ClientPowerTable.set(new PowerTablePayload(noCooldown)));
		try {
			check(context.computeOnClient(mc -> drawn(mc, SERPENT_HOTBAR_SLOT)) == 0, "no sweep drawn when the client's table has no cooldown");
			check(context.computeOnClient(mc -> overlay(mc, SERPENT_HOTBAR_SLOT)) == 0F, "no overlay when the client's table has no cooldown");
			check(singleplayer.getServer().computeOnServer(server -> !CooldownService.ready(singleplayer.getConnection().getServerPlayer(), BINDWEED)),
				"the cooldown still runs on the server");
		} finally {
			context.runOnClient(mc -> ClientPowerTable.set(new PowerTablePayload(synced)));
		}
		check(context.computeOnClient(mc -> drawn(mc, SERPENT_HOTBAR_SLOT)) == 16, "the sweep is back with the synced table");
	}

	/**
	 * 0.2.1: a real /reload. The server publishes the table again, the sync event sends it, the client's copy gets the next
	 * revision, and the running cooldown is where it was.
	 */
	private static void reloadKeepsCooldown(ClientGameTestContext context, TestSingleplayerContext singleplayer) {
		int revision = context.computeOnClient(mc -> ClientPowerTable.get().revision());
		long end = singleplayer.getServer().computeOnServer(server ->
			CooldownService.state(singleplayer.getConnection().getServerPlayer().getUUID()).endGameTime().get(BINDWEED));
		check(end == bindweedEnd, "the cooldown end before the reload");
		singleplayer.getServer().runCommand("reload");
		context.waitFor(mc -> ClientPowerTable.get().revision() > revision, 400);
		check(context.computeOnClient(mc -> ClientPowerTable.get().revision()) == revision + 1, "one more revision on the client");
		PowerTable client = context.computeOnClient(mc -> ClientPowerTable.get());
		check(singleplayer.getServer().computeOnServer(s -> PowerTables.server()).equals(client), "the client holds the reloaded table");
		long after = singleplayer.getServer().computeOnServer(server ->
			CooldownService.state(singleplayer.getConnection().getServerPlayer().getUUID()).endGameTime().get(BINDWEED));
		check(after == end, "a reload keeps the end of a running cooldown: " + end + " -> " + after);
		check(context.computeOnClient(mc -> drawn(mc, SERPENT_HOTBAR_SLOT)) == 16, "the sweep is drawn after the reload");
		context.waitTicks(5);
		context.takeScreenshot("hotbar_cooldown_after_reload");
	}

	/**
	 * 0.1.9, on the power table of 0.2.1: «Вьюн» started through CooldownService sweeps the master pickaxe in the hotbar and
	 * in the inventory screen, the overlay reading the grants of the client's own copy of the table; a plain netherite
	 * pickaxe and the twin of the same master stay clean, and the master itself is not on cooldown (drawing, digging, use are
	 * never blocked). A /reload keeps the cooldown and the client gets the table again. A trip to the nether starts a new
	 * client player with empty cooldowns: the level-change resync brings the sweep back.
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
			// The real grant of Вьюн lasts 8 s; the sweep and the trip to the nether need a long one, so the same grant with 2400 ticks
			PowerGrant real = Powers.grant(fresh, BINDWEED).orElseThrow();
			check(real.cooldownTicks() == 160, "the real Вьюн lock: " + real.cooldownTicks());
			PowerGrant longer = new PowerGrant(real.power(), real.source(), real.key(), real.priority(), real.conditions(), real.minStage(),
				LONG_COOLDOWN, real.params(), real.mana(), real.manaClass());
			int started = CooldownService.start(PowerContext.of(player, fresh, longer));
			bindweedEnd = CooldownService.state(player.getUUID()).endGameTime().get(BINDWEED);
			// Ров (5 s here) on Гул Земли, so the shot also shows a sweep half way down
			ItemStack shovel = player.getInventory().getItem(rumbleSlot);
			PowerGrant trench = Powers.grant(shovel, TRENCH).orElseThrow();
			check(trench.cooldownTicks() == 160, "the real Ров lock: " + trench.cooldownTicks());
			PowerGrant shortTrench = new PowerGrant(trench.power(), trench.source(), trench.key(), trench.priority(), trench.conditions(), trench.minStage(),
				100, trench.params(), trench.mana(), trench.manaClass());
			check(CooldownService.start(PowerContext.of(player, shovel, shortTrench)) == 100, "trench");
			return started;
		});
		check(ticks == LONG_COOLDOWN, "bindweed cooldown of a fresh Полоз: " + ticks);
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
		check(context.computeOnClient(mc -> mc.player.getCooldowns().getCooldownPercent(CooldownProbes.of(BINDWEED), 0F)) > 0.95F,
			"the bindweed group cools down on the client");
		check(!context.computeOnClient(mc -> mc.player.getCooldowns().isOnCooldown(mc.player.getInventory().getItem(SERPENT_HOTBAR_SLOT))),
			"the master's own group is free: nothing blocks its use");
		context.takeScreenshot("hotbar_cooldown");
		clientReadsItsOwnTable(context, singleplayer);
		context.getInput().pressKey(options -> options.keyInventory);
		context.waitForScreen(InventoryScreen.class);
		// An empty slot of the main inventory: no tooltip over the hotbar row
		hover(context, EMPTY_MENU_SLOT);
		context.takeScreenshot("inventory_cooldown");
		context.setScreen(() -> null);
		reloadKeepsCooldown(context, singleplayer);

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
			return CooldownService.remainingTicks(player, BINDWEED);
		});
		check(remaining > 0 && remaining < LONG_COOLDOWN, "bindweed still runs on the server: " + remaining);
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
			if (now >= bindweedEnd) out.append("the reopened world is past the old end ").append(now).append(" >= ").append(bindweedEnd).append("; ");
			if (!CooldownService.ready(player, BINDWEED)) {
				out.append("bindweed still cooling: ").append(CooldownService.remainingTicks(player, BINDWEED)).append("; ");
			}
			if (!CooldownService.state(player.getUUID()).isEmpty()) out.append("store not empty: ").append(CooldownService.state(player.getUUID())).append("; ");
			return out.toString();
		});
		check(problems.isEmpty(), "cooldowns after reopen: " + problems);
		context.waitTicks(10);
		float probe = context.computeOnClient(mc -> mc.player.getCooldowns().getCooldownPercent(CooldownProbes.of(BINDWEED), 0F));
		check(probe == 0F, "no bindweed on the client after reopen: " + probe);
		check(context.computeOnClient(mc -> overlay(mc, SERPENT_HOTBAR_SLOT)) == 0F, "the master is not swept after reopen");
		check(context.computeOnClient(mc -> drawn(mc, SERPENT_HOTBAR_SLOT)) == 0, "no sweep drawn after reopen");
		context.takeScreenshot("hotbar_after_reopen");
	}

	private record BindweedScene(Vec3 previous, float yaw, float pitch, BlockPos feet) {
		BlockPos ore() {
			return feet.south(7);
		}

		Iterable<BlockPos> blocks() {
			return BlockPos.betweenClosed(feet.offset(-1, -1, -1), feet.offset(1, 2, 7));
		}
	}

	private static BindweedScene enterBindweedScene(ClientGameTestContext context, TestSingleplayerContext singleplayer) {
		selectHotbar(context, SERPENT_HOTBAR_SLOT);
		BindweedScene scene = singleplayer.getServer().computeOnServer(server -> {
			ServerPlayer player = singleplayer.getConnection().getServerPlayer();
			BindweedScene room = new BindweedScene(player.position(), player.getYRot(), player.getXRot(), player.blockPosition().above(30));
			for (BlockPos block : room.blocks()) {
				int x = block.getX() - room.feet().getX();
				int y = block.getY() - room.feet().getY();
				int z = block.getZ() - room.feet().getZ();
				boolean inside = x == 0 && y >= 0 && y < 2 && z >= 0 && z < 7;
				BlockState state = inside ? Blocks.AIR.defaultBlockState() : Blocks.STONE.defaultBlockState();
				if (block.equals(room.ore())) state = Blocks.IRON_ORE.defaultBlockState();
				if (x == 0 && y == -1) state = Blocks.SEA_LANTERN.defaultBlockState();
				player.level().setBlockAndUpdate(block, state);
			}
			CombatClock.clear(player);
			Vec3 at = Vec3.atBottomCenterOf(room.feet());
			player.teleportTo(at.x, at.y, at.z);
			return room;
		});
		singleplayer.getConnection().waitForChunksRender();
		context.waitFor(mc -> mc.player.getMainHandItem().is(VeldarItems.GREAT_SERPENT)
			&& mc.player.blockPosition().equals(scene.feet()) && mc.level.getBlockState(scene.ore()).is(Blocks.IRON_ORE), 40);
		context.getInput().lookAt(scene.ore());
		return scene;
	}

	private static void leaveBindweedScene(ClientGameTestContext context, TestSingleplayerContext singleplayer, BindweedScene scene) {
		singleplayer.getServer().runOnServer(server -> {
			ServerPlayer player = singleplayer.getConnection().getServerPlayer();
			Vec3 previous = scene.previous();
			player.teleportTo(previous.x, previous.y, previous.z);
			for (BlockPos block : scene.blocks()) player.level().setBlockAndUpdate(block, Blocks.AIR.defaultBlockState());
		});
		context.waitFor(mc -> mc.player.position().distanceToSqr(scene.previous()) < 0.25, 40);
		context.getInput().lookAt(scene.yaw(), scene.pitch());
	}

	private static void bindweedKey(ClientGameTestContext context, TestSingleplayerContext singleplayer) {
		BindweedScene scene = enterBindweedScene(context, singleplayer);
		HudConfig config = context.computeOnClient(mc -> HudConfig.current());
		try {
			singleplayer.getServer().runOnServer(server -> {
				ServerPlayer player = singleplayer.getConnection().getServerPlayer();
				CooldownService.resetAll(player);
				ManaService.fill(player);
			});
			int accepted = pressesAccepted(singleplayer);
			int sent = context.computeOnClient(mc -> VeldarKeys.sent());
			OVERLAY.clear();
			context.getInput().pressKey(VeldarKeys.ABILITY);
			context.waitFor(mc -> ClientSigns.get().stream().anyMatch(shown -> shown.sign().id().equals(BINDWEED)), 60);
			context.waitFor(mc -> !bindweedTint(mc).isEmpty(), 40);
			DispatchReport report = lastReport(singleplayer);
			check(report.key() == PowerKey.X && report.fired().equals(List.of(BINDWEED)), "X fired Вьюн: " + report);
			check(pressesAccepted(singleplayer) == accepted + 1, "one press accepted");
			check(context.computeOnClient(mc -> VeldarKeys.sent()) == sent + 1, "one press sent");
			check(OVERLAY.isEmpty(), "starting Bindweed uses its sign: " + OVERLAY);
			context.runOnClient(mc -> {
				config.with(HudConfig.Setting.REDUCE_MOTION, "false").apply();
				ClientSigns.Shown shown = ClientSigns.get().stream().filter(entry -> entry.sign().id().equals(BINDWEED)).findFirst().orElseThrow();
				Sign sign = shown.sign();
				check(sign.total() == 1200 && sign.number() == 8,
					"Вьюн has a 60-second ring and the distance: " + sign);
				check(ClientSigns.remaining(shown, 0F) > 0 && SignRow.spriteOf(sign).equals(sign.sprite()),
					"Вьюн uses its own sprite and its ring has time remaining");
				List<Integer> first = bindweedTint(mc);
				boolean animated = false;
				for (int quarter = 0; quarter < 3; quarter++) {
					for (int tick = 0; tick < 10; tick++) ManaHud.tick(null, false);
					animated |= !bindweedTint(mc).equals(first);
				}
				check(!first.isEmpty() && animated, "the road shimmer changes opacity");
				config.with(HudConfig.Setting.REDUCE_MOTION, "true").apply();
				List<Integer> still = bindweedTint(mc);
				check(!still.isEmpty(), "reduced motion keeps the road tint visible");
				for (int quarter = 0; quarter < 3; quarter++) {
					for (int tick = 0; tick < 10; tick++) ManaHud.tick(null, false);
					check(bindweedTint(mc).equals(still), "reduced motion keeps the tint steady");
				}
				config.apply();
			});
			context.takeScreenshot("press_x_bindweed");
			context.getInput().pressKey(VeldarKeys.ABILITY);
			context.waitFor(mc -> ClientSigns.get().stream().noneMatch(shown -> shown.sign().id().equals(BINDWEED)), 20);
			check(context.computeOnClient(mc -> bindweedTint(mc).isEmpty()), "release clears the road tint");
			context.waitFor(mc -> drawn(mc, SERPENT_HOTBAR_SLOT) == 16, 20);
			int left = singleplayer.getServer().computeOnServer(server ->
				CooldownService.remainingTicks(singleplayer.getConnection().getServerPlayer(), BINDWEED));
			check(left > 100 && left <= 160, "the release started the lock: " + left);
			context.waitFor(mc -> ClientSigns.get().stream().anyMatch(shown -> shown.sign().id().equals(SignIds.BINDWEED_STOPPED)), 20);
			check(OVERLAY.isEmpty(), "releasing Bindweed uses a sign: " + OVERLAY);
			context.takeScreenshot("bindweed_stopped");
		} finally {
			context.runOnClient(mc -> config.apply());
			leaveBindweedScene(context, singleplayer, scene);
		}
	}

	private static List<Integer> bindweedTint(Minecraft mc) {
		GuiRenderState state = new GuiRenderState();
		ManaHud.extract(new GuiGraphicsExtractor(mc, state, 0, 0), DeltaTracker.ONE);
		List<Integer> tint = new ArrayList<>();
		state.forEachElement(element -> {
			if (element instanceof ColoredRectangleRenderState rect && (rect.col1() & 0xFFFFFF) == 0x69F2BC) tint.add(rect.col1());
		}, GuiRenderState.TraverseRange.ALL);
		return tint;
	}

	/**
	 * Real key presses through the test input. X lights the Вьюн road and pressing again starts the hotbar sweep. A vanilla
	 * command equips Ночница and makes the cached loadout stale through the vanilla equipment path, so Z then
	 * fires Калитка and Заслон (two of three) in one action bar line, and the armor HUD shows both pieces right of the
	 * hotbar, also for a left-handed player whose offhand slot sits on that side. X held 20 ticks with OS repeats is one
	 * press (Обход of the helmet, with the hand empty). Both joins of this test passed the version handshake. The cooldowns
	 * and the main hand option are put back.
	 */
	private static void keys(ClientGameTestContext context, TestSingleplayerContext singleplayer) {
		check(VersionCheck.accepted() >= 2, "both joins passed the version handshake: " + VersionCheck.accepted());
		check(context.computeOnClient(VeldarKeys::gateOpen), "the key gate is open in the world");
		// The admin reports of the join would cover the action bar in the shots
		context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));

		bindweedKey(context, singleplayer);

		// Ночница answers this player again (stage 2) and goes on by /item replace; the loadout built right before has no Взор
		int[] builds = new int[1];
		String command = singleplayer.getServer().computeOnServer(server -> {
			ServerPlayer player = singleplayer.getConnection().getServerPlayer();
			check(MasterService.setOwner(server, Veldar.id("night_hag"), player.nameAndId()) == MasterRegistry.Change.CHANGED, "night_hag owner");
			check(MasterService.setStage(server, Veldar.id("night_hag"), 2) == MasterRegistry.Change.CHANGED, "night_hag stage");
			ItemStack helmet = player.getInventory().getItem(HELMET_OFF_SLOT);
			check(helmet.is(VeldarItems.NIGHT_HAG), "Ночница in the inventory: " + helmet);
			Reconciler.reconcile(helmet, player);
			String replace = "item replace entity @p armor.head with " + itemArgument(server, helmet);
			player.getInventory().setItem(HELMET_OFF_SLOT, ItemStack.EMPTY);
			check(LoadoutService.get(player).find(WICKET).isEmpty(), "no Калитка before the helmet is on");
			builds[0] = VeldarAttachments.runtime(player).loadoutBuilds();
			return replace;
		});
		singleplayer.getServer().runCommand(command);
		context.waitFor(mc -> mc.player.getItemBySlot(EquipmentSlot.HEAD).is(VeldarItems.NIGHT_HAG), 20);
		context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
		context.waitTicks(2);
		check(singleplayer.getServer().computeOnServer(server -> {
			ServerPlayer player = singleplayer.getConnection().getServerPlayer();
			// Stale, or already built again since: a pass of the server that asks for the loadout (the Торная дорога's, every 5 ticks)
			// may land in the wait and rebuild it before this look; LoadoutGameTest.equipmentEventInvalidates pins the event itself
			return AccessService.check(player, player.getItemBySlot(EquipmentSlot.HEAD)) == AccessResult.GRANTED
				&& (LoadoutService.isDirty(player) || VeldarAttachments.runtime(player).loadoutBuilds() > builds[0]);
		}), "the worn Ночница answers and the equipment event made the loadout stale");
		OVERLAY.clear();
		// 0.2.2: two events cost 12 and 14 and the reserve is 10, so the double Z of this step (the sweeps of the armor HUD)
		// runs with every price cut to the minimum of 1; the Ether has its own steps (mana)
		ManaHooks.CostMultiplier realPrices = ManaHooks.setCostMultiplier((player, grant) -> 0.01);
		singleplayer.getServer().runOnServer(server -> ManaService.fill(singleplayer.getConnection().getServerPlayer()));
		forgetCues(singleplayer);
		context.getInput().pressKey(VeldarKeys.ARMOR);
		waitForCue(context, singleplayer, Cue.REFUSE, 20);
		check(OVERLAY.isEmpty(), "two stubs, one sound, no line: " + OVERLAY);
		check(cuesHeard(singleplayer).stream().filter(c -> c == Cue.REFUSE).count() == 1, "the two stubs sound once: " + cuesHeard(singleplayer));
		ManaHooks.setCostMultiplier(realPrices);
		DispatchReport z = lastReport(singleplayer);
		check(z.key() == PowerKey.Z && z.fired().equals(List.of(WICKET, BULWARK)) && z.outcome(WAYMARKS).isEmpty(),
			"Z fired Калитка and Заслон, Вешки untouched: " + z);

		// The armor HUD: Ночница (head) then Железное Сердце (chest), from centre + 124 on the hotbar's item line. The numbers of the design
		// are those of the percent text (the flask's footprint is narrower); the default text became «14.6/67» in 0.2.14
		context.runOnClient(mc -> HudConfig.current().with(HudConfig.Setting.TEXT, "percent").apply());
		context.waitFor(mc -> ArmorCooldownHud.cooling(mc.player, 0F).size() == 2, 20);
		List<String> expected = context.computeOnClient(mc -> List.of(hudAt(mc, 0, 0), hudAt(mc, 1, 0)));
		List<String> icons = context.computeOnClient(VeldarClientGameTest::hudIcons);
		check(icons.equals(expected), "armor HUD icons " + icons + ", expected " + expected);
		// The whole HUD pass draws them (the element is attached after the hotbar), and F1 hides them with the hotbar
		List<String> pass = context.computeOnClient(VeldarClientGameTest::hudRightOfHotbar);
		check(pass.equals(expected), "the HUD pass right of the hotbar " + pass + ", expected " + expected);
		context.runOnClient(mc -> mc.gui.hud.toggle());
		List<String> hidden = context.computeOnClient(VeldarClientGameTest::hudRightOfHotbar);
		context.runOnClient(mc -> mc.gui.hud.toggle());
		check(hidden.isEmpty(), "F1 hides the armor HUD: " + hidden);
		// The wrap: four pieces on a 320 px GUI go two and two, the second row 18 px up; a 427 px one takes them in a row
		List<String> wrapped = context.computeOnClient(mc -> spots(ArmorCooldownHud.layout(fourPieces(), 320, 240)));
		check(wrapped.equals(List.of("284,221", "302,221", "284,203", "302,203")), "wrapped on 320 px: " + wrapped);
		List<String> row = context.computeOnClient(mc -> spots(ArmorCooldownHud.layout(fourPieces(), 427, 240)));
		check(row.equals(List.of("337,221", "355,221", "373,221", "391,221")), "one row on 427 px: " + row);
		check(context.computeOnClient(mc -> ArmorCooldownHud.cooling(mc.player, 0F).stream().map(ItemStack::getItem).toList())
			.equals(List.of(VeldarItems.NIGHT_HAG, VeldarItems.IRON_HEART)), "head first, then chest");
		check(context.computeOnClient(VeldarClientGameTest::hudSweeps) == 2, "both icons swept");
		context.takeScreenshot("armor_hud_z");

		// Left-handed: the offhand slot moves right of the hotbar (centre + 91 to + 120); the icons stay clear of it
		singleplayer.getServer().runOnServer(server ->
			singleplayer.getConnection().getServerPlayer().setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.TORCH)));
		// The option tells the server only when broadcast (Options.save does it; the option itself has no listener)
		context.runOnClient(mc -> {
			mc.options.mainHand().set(HumanoidArm.LEFT);
			mc.options.broadcastOptions();
		});
		context.waitFor(mc -> mc.player.getMainArm() == HumanoidArm.LEFT && mc.player.getOffhandItem().is(Items.TORCH), 40);
		List<String> leftIcons = context.computeOnClient(VeldarClientGameTest::hudIcons);
		check(leftIcons.equals(expected), "left-handed armor HUD icons " + leftIcons);
		// Where vanilla really draws the offhand torch in this frame: the one item right of the hotbar that is not an icon
		List<String> leftPass = context.computeOnClient(VeldarClientGameTest::hudRightOfHotbar);
		List<String> offhand = leftPass.stream().filter(spot -> !leftIcons.contains(spot)).toList();
		check(offhand.size() == 1 && leftPass.containsAll(leftIcons), "the offhand torch and the icons right of the hotbar: " + leftPass);
		// Vanilla's offhand slot frame ends 19 px right of its item (Hud.extractItemHotbar: the 29 px sprite starts 10 px left)
		int offhandEnd = spotX(offhand.getFirst()) + 19;
		for (String icon : leftIcons) check(spotX(icon) >= offhandEnd, "icon " + icon + " clear of the offhand slot ending at " + offhandEnd);
		context.takeScreenshot("armor_hud_left_handed");
		context.runOnClient(mc -> {
			mc.options.mainHand().set(HumanoidArm.RIGHT);
			mc.options.broadcastOptions();
		});
		singleplayer.getServer().runOnServer(server ->
			singleplayer.getConnection().getServerPlayer().setItemSlot(EquipmentSlot.OFFHAND, ItemStack.EMPTY));
		context.waitFor(mc -> mc.player.getMainArm() == HumanoidArm.RIGHT && mc.player.getOffhandItem().isEmpty(), 40);

		// X held 20 ticks with the clicks of OS key repeats: one press, Обход of the worn helmet fires once (it needs an empty
		// hand: the plain pickaxe leaves the selected slot for this step and comes back after)
		singleplayer.getServer().runOnServer(server -> {
			ServerPlayer player = singleplayer.getConnection().getServerPlayer();
			player.getInventory().setItem(PLAIN_PICKAXE_SLOT, ItemStack.EMPTY);
			CooldownService.resetAll(player);
			ManaService.fill(player);
		});
		selectHotbar(context, PLAIN_PICKAXE_SLOT);
		context.waitFor(mc -> mc.player.getMainHandItem().isEmpty(), 20);
		check(singleplayer.getServer().computeOnServer(server -> CooldownService.ready(singleplayer.getConnection().getServerPlayer(), PATROL)),
			"Обход ready before");
		int acceptedBefore = pressesAccepted(singleplayer);
		int sentBefore = context.computeOnClient(mc -> VeldarKeys.sent());
		InputConstants.Key x = context.computeOnClient(mc -> KeyMappingHelper.getBoundKeyOf(VeldarKeys.ABILITY));
		// A screen closes the gate: a click drained while the inventory is open sends nothing, and nothing is left for after
		context.getInput().pressKey(options -> options.keyInventory);
		context.waitForScreen(InventoryScreen.class);
		context.runOnClient(mc -> KeyMapping.click(x));
		context.waitTicks(2);
		context.setScreen(() -> null);
		context.waitTicks(2);
		check(context.computeOnClient(mc -> VeldarKeys.sent()) == sentBefore, "nothing sent with a screen open");
		check(pressesAccepted(singleplayer) == acceptedBefore, "nothing accepted with a screen open");
		OVERLAY.clear();
		context.getInput().holdKey(VeldarKeys.ABILITY);
		for (int tick = 0; tick < 20; tick++) {
			context.runOnClient(mc -> KeyMapping.click(x));
			context.waitTick();
		}
		// 0.2.12: the real Обход shows its enemies by outline; since 0.2.14 it writes nothing
		waitForAccepted(context, singleplayer, acceptedBefore + 1);
		context.takeScreenshot("hold_x_one_press");
		// Still held through a screen: opening it releases every mapping, an OS repeat after it closes (and on Windows and
		// Linux the closing itself) sets X down again; the edge follows the key itself, so that is no new press
		context.getInput().pressKey(options -> options.keyInventory);
		context.waitForScreen(InventoryScreen.class);
		repeat(context, x);
		context.setScreen(() -> null);
		context.waitTicks(2);
		repeat(context, x);
		context.waitTicks(3);
		check(context.computeOnClient(mc -> VeldarKeys.sent()) == sentBefore + 1, "X held through a screen is no new press");
		context.getInput().releaseKey(VeldarKeys.ABILITY);
		context.waitTicks(5);
		check(context.computeOnClient(mc -> VeldarKeys.sent()) == sentBefore + 1, "one press sent for the held key");
		check(pressesAccepted(singleplayer) == acceptedBefore + 1, "one press accepted for the held key");
		DispatchReport patrol = lastReport(singleplayer);
		check(patrol.fired().equals(List.of(PATROL)), "X went to Обход: " + patrol);
		int lock = singleplayer.getServer().computeOnServer(server -> CooldownService.remainingTicks(singleplayer.getConnection().getServerPlayer(), PATROL));
		check(lock > 300 && lock <= 400, "Обход started its lock once, not once per repeat: " + lock);
		check(OVERLAY.stream().noneMatch(l -> l.contains("Обход")), "no Обход line: " + OVERLAY);
		singleplayer.getServer().runOnServer(server -> {
			ServerPlayer player = singleplayer.getConnection().getServerPlayer();
			CooldownService.resetAll(player);
			player.getInventory().setItem(PLAIN_PICKAXE_SLOT, new ItemStack(Items.NETHERITE_PICKAXE));
		});

		// The key beside X and Z: H sends its press (keyH below); O and P are no longer mapped (0.2.14)
		check(context.computeOnClient(mc -> KeyMappingHelper.getBoundKeyOf(VeldarKeys.THIRD).getValue()) == InputConstants.KEY_H, "key H is bound to H");
	}

	/**
	 * 0.2.4: the real H. Бурелом (stage 1) in the hand with Подруб never flipped reads off; H sends one press, the server
	 * flips Подруб on, writes nothing and spends no Ether and starts no cooldown, and the worn
	 * armor (which has H powers of its own) is not reached because a master is in the hand. A second press flips it off
	 * and leaves nothing stored: a toggle back at its default takes up no room. Put back after.
	 */
	private static void keyH(ClientGameTestContext context, TestSingleplayerContext singleplayer) {
		PowerTable shipped = axeUndercutOn(singleplayer);
		try {
			keyHSteps(context, singleplayer);
		} finally {
			axeUndercutOff(singleplayer, shipped);
		}
	}

	private static void keyHSteps(ClientGameTestContext context, TestSingleplayerContext singleplayer) {
		int[] before = singleplayer.getServer().computeOnServer(server -> {
			ServerPlayer player = singleplayer.getConnection().getServerPlayer();
			ItemStack axe = MasterService.reissue(server, Masters.byId(Veldar.id("windfall")).orElseThrow(), player.nameAndId(), 1).stack();
			player.getInventory().setItem(MASTER_SLOTS.get("windfall"), axe);
			player.setAttached(VeldarAttachments.TOGGLES, null);
			CooldownService.resetAll(player);
			ManaService.fill(player);
			check(!Toggles.state(player, UNDERCUT), "Подруб reads off before the first flip");
			return new int[] {ManaService.centi(player), player.getInventory().getSelectedSlot()};
		});
		selectHotbar(context, MASTER_SLOTS.get("windfall"));
		context.waitFor(mc -> mc.player.getMainHandItem().is(VeldarItems.WINDFALL), 20);
		context.waitTicks(20);
		context.runOnClient(mc -> {
			mc.gui.hud.getChat().clearMessages(false);
			mc.gui.hud.setOverlayMessage(Component.empty(), false);
		});
		OVERLAY.clear();
		int accepted = pressesAccepted(singleplayer);
		int sent = context.computeOnClient(mc -> VeldarKeys.sent());
		context.getInput().pressKey(VeldarKeys.THIRD);
		waitForAccepted(context, singleplayer, accepted + 1);
		check(OVERLAY.isEmpty(), "no line for the flip: " + OVERLAY);
		check(context.computeOnClient(mc -> VeldarKeys.sent()) == sent + 1, "one press sent for H");
		DispatchReport on = lastReport(singleplayer);
		check(on.key() == PowerKey.H && on.fired().equals(List.of(UNDERCUT)) && on.steps().size() == 1, "H flipped Подруб and walked nothing else: " + on);
		check(singleplayer.getServer().computeOnServer(server -> {
			ServerPlayer player = singleplayer.getConnection().getServerPlayer();
			return Toggles.state(player, UNDERCUT) && ManaService.centi(player) == before[0] && CooldownService.state(player.getUUID()).isEmpty();
		}), "Подруб is on on the server; the flip took no Ether and started no cooldown");
		context.takeScreenshot("press_h_undercut_on");

		context.runOnClient(mc -> mc.gui.hud.setOverlayMessage(Component.empty(), false));
		OVERLAY.clear();
		int acceptedOn = pressesAccepted(singleplayer);
		context.getInput().pressKey(VeldarKeys.THIRD);
		waitForAccepted(context, singleplayer, acceptedOn + 1);
		check(OVERLAY.isEmpty(), "and none for the flip back: " + OVERLAY);
		check(singleplayer.getServer().computeOnServer(server -> {
			ServerPlayer player = singleplayer.getConnection().getServerPlayer();
			return !Toggles.state(player, UNDERCUT) && VeldarAttachments.toggles(player).states().isEmpty();
		}), "Подруб is off again and nothing is stored for a toggle at its default");

		singleplayer.getServer().runOnServer(server -> {
			ServerPlayer player = singleplayer.getConnection().getServerPlayer();
			player.setAttached(VeldarAttachments.TOGGLES, null);
			CooldownService.resetAll(player);
		});
		// The selected slot is the client's to change
		selectHotbar(context, before[1]);
		context.runOnClient(mc -> mc.gui.hud.setOverlayMessage(Component.empty(), false));
	}

	/**
	 * 0.2.2: the client's view of its Ether. The payload fills ClientMana (reserve 10, rate 24 at the Hearth, no zone and no
	 * flags); a master item's tooltip carries «Эфир: N из M»; a paid press tells the client (flag spent) and the power notice
	 * stays on the action bar. Since 0.2.5 a drain writes no line of its own: the flask shows the Ether (manaGauge), and the
	 * old interim line «Эфир: 2 из 10» of 0.2.2 is gone.
	 */
	private static void mana(ClientGameTestContext context, TestSingleplayerContext singleplayer) {
		// The numbers below are exact: regeneration stands still for the step
		ManaHooks.RegenPause realPause = ManaHooks.setRegenPause(player -> true);
		try {
			manaSteps(context, singleplayer);
		} finally {
			ManaHooks.setRegenPause(realPause);
		}
	}

	private static void manaSteps(ClientGameTestContext context, TestSingleplayerContext singleplayer) {
		singleplayer.getServer().runOnServer(server -> {
			ServerPlayer player = singleplayer.getConnection().getServerPlayer();
			CooldownService.resetAll(player);
			ManaService.fill(player);
		});
		context.waitFor(mc -> ClientMana.get() != null && ClientMana.get().centi() == 1000, 40);
		ClientMana.View full = context.computeOnClient(mc -> ClientMana.get());
		// The rate is what the server computes for the player: 3 x 0.08 while the world stands at the Hearth that the hearth
		// step lit, 0.08 away from it; the steps do not depend on their order
		int serverRate = singleplayer.getServer().computeOnServer(server -> ManaRules.rateCenti(singleplayer.getConnection().getServerPlayer()));
		check(serverRate == 8 || serverRate == 24, "the server's rate is the plain one or the Hearth's: " + serverRate);
		check(full.maxCenti() == 1000 && full.rateCentiPerSec() == serverRate && full.zone() == 0 && !full.spent() && !full.bedWarm(),
			"the client's view of a full flask: " + full);

		// The tooltip of a master item carries the line; a plain item does not
		List<String> sword = tooltip(context, MASTER_SLOTS.get("dry_wind"));
		expectLines(sword, "Эфир: 10 из 10");
		check(tooltip(context, PLAIN_PICKAXE_SLOT).stream().noneMatch(line -> line.startsWith("Эфир")), "no Ether line on a plain pickaxe");
		context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
		context.getInput().pressKey(options -> options.keyInventory);
		context.waitForScreen(InventoryScreen.class);
		hover(context, HOTBAR_MENU_START + MASTER_SLOTS.get("dry_wind"));
		context.takeScreenshot("tooltip_mana_line");
		context.setScreen(() -> null);

		// Isolate the spent packet from Вьюн's subsequent automatic road drains (the key press is tested in bindweedKey).
		context.runOnClient(mc -> mc.gui.hud.setOverlayMessage(Component.empty(), false));
		singleplayer.getServer().runOnServer(server ->
			check(ManaService.spend(singleplayer.getConnection().getServerPlayer(), 600, BINDWEED), "the search charge fits the flask"));
		context.waitFor(mc -> ClientMana.get() != null && ClientMana.get().centi() == 400, 20);
		ClientMana.View paid = context.computeOnClient(mc -> ClientMana.get());
		check(paid.spent() && paid.maxCenti() == 1000, "the charge told the client, flagged spent: " + paid);
		context.waitTicks(3);
		String afterPress = context.computeOnClient(VeldarClientGameTest::overlayText);
		check(afterPress.isEmpty(), "the Ether update writes no line: " + afterPress);
		// A drain right after the press writes no line either
		singleplayer.getServer().runOnServer(server ->
			ManaService.drain(singleplayer.getConnection().getServerPlayer(), BINDWEED, 50));
		// Drains are coalesced to one payload a second: this one goes out with the next pass of the server
		context.waitFor(mc -> ClientMana.get().centi() == 350, 60);
		context.waitTicks(3);
		check(context.computeOnClient(VeldarClientGameTest::overlayText).isEmpty(), "and no line after the drain");

		// Later, with no server message near: a drain tells the client its new value and writes no line of its own any more
		context.waitTicks(50);
		context.runOnClient(mc -> mc.gui.hud.setOverlayMessage(Component.empty(), false));
		singleplayer.getServer().runOnServer(server ->
			ManaService.drain(singleplayer.getConnection().getServerPlayer(), BINDWEED, 150));
		context.waitFor(mc -> ClientMana.get().centi() == 200, 20);
		context.waitTicks(5);
		check(context.computeOnClient(VeldarClientGameTest::overlayText).isEmpty(), "the interim «Эфир: 2 из 10» line is gone: the flask shows it");
		// A regeneration payload (not spent) writes nothing either
		context.runOnClient(mc -> mc.gui.hud.setOverlayMessage(Component.empty(), false));
		singleplayer.getServer().runOnServer(server -> ManaService.add(singleplayer.getConnection().getServerPlayer(), 100));
		context.waitFor(mc -> ClientMana.get().centi() == 300, 20);
		context.waitTicks(5);
		check(context.computeOnClient(VeldarClientGameTest::overlayText).isEmpty(), "a command's payload is no spend: no line");
		singleplayer.getServer().runOnServer(server -> {
			ServerPlayer player = singleplayer.getConnection().getServerPlayer();
			CooldownService.resetAll(player);
			ManaService.fill(player);
		});
		selectHotbar(context, PLAIN_PICKAXE_SLOT);
		context.runOnClient(mc -> mc.gui.hud.setOverlayMessage(Component.empty(), false));
	}

	/**
	 * 0.2.5: the flask and the signs row as the player sees them, and the settings command. The checks that need no picture run
	 * first (ManaHudClientChecks). Then, with a reserve of 18 (the rite's +8) and 6.5 of it in the flask: the shots at the GUI
	 * sizes of the design (the window's own 427x240, 320x240, 480x270 and 640x360; the GUI size of each is set and asserted),
	 * the price of a power that is on cooldown after a real press of X (a press that works shows none), the red flash of a
	 * refusal, F1, creative and spectator hiding it, and the settings typed through the chat screen: «/veldar hud text units» changes the
	 * number to «6/18», the file is written, a bad value is refused with the config as it was; the hud line is answered by the client
	 * alone (a server node for the completions, ALLOW_COMMAND on the client for the answer), and every other /veldar line, «/veldar help»
	 * among them, goes to the server untouched while the completions of the tree show. Then the flask at scale 2 and the automatic
	 * scale of a 1280x720 window at GUI scale 1, six signs in the row at the three sizes (one of them with no art of its own: the question
	 * mark), and with the flask in the bottom left corner. What the screenshots cannot hold (who sees the flask, the red of a refusal and its
	 * quiet form, the bubble, the pulse, the rows round the flask) is drawn off the frame and read in ManaHudClientChecks.
	 */
	private static void manaGauge(ClientGameTestContext context, TestSingleplayerContext singleplayer) {
		// The numbers below are exact: regeneration stands still for the scene
		ManaHooks.RegenPause realPause = ManaHooks.setRegenPause(player -> true);
		try {
			manaGaugeSteps(context, singleplayer);
		} finally {
			ManaHooks.setRegenPause(realPause);
			context.runOnClient(mc -> {
				HudConfig.DEFAULT.apply();
				ClientSigns.clear();
				if (mc.gui.hud.isHidden()) mc.gui.hud.toggle();
			});
		}
	}

	private static void manaGaugeSteps(ClientGameTestContext context, TestSingleplayerContext singleplayer) {
		context.runOnClient(ManaHudClientChecks::run);
		singleplayer.getServer().runOnServer(server -> {
			ServerPlayer player = singleplayer.getConnection().getServerPlayer();
			CooldownService.resetAll(player);
			CombatClock.clear(player);
			player.setAttached(VeldarAttachments.MANA_GROWTH, new ManaGrowth(true, false, false, false));
			ManaService.set(player, 650);
		});
		context.waitFor(mc -> ClientMana.get() != null && ClientMana.get().maxCenti() == 1800 && ClientMana.get().centi() == 650, 40);
		context.waitFor(mc -> ManaHud.holdsMaster() && Math.abs(ManaHud.shown() - 650F / 1800F) < 0.001F, 60);
		context.runOnClient(mc -> {
			mc.gui.hud.getChat().clearMessages(false);
			mc.gui.hud.setOverlayMessage(Component.empty(), false);
			HudConfig.DEFAULT.apply();
		});
		OVERLAY.clear();
		CHAT.clear();

		// The flask at the sizes of the design: 6.5 of 18, «6.5/18» beside it (the default text since 0.2.14)
		context.runOnClient(mc -> HudConfig.DEFAULT.apply());
		guiShot(context, 854, 480, "mana_gauge_427x240");
		guiShot(context, 640, 480, "mana_gauge_320x240");
		guiShot(context, 960, 540, "mana_gauge_480x270");
		guiShot(context, 1280, 720, "mana_gauge_640x360");

		// The tick of the cheapest ready event outside the left rim: the client reads it from its copies of the power table and the
		// registry view; the server's loadout says the same price
		int readyEvent = singleplayer.getServer().computeOnServer(server -> {
			ServerPlayer player = singleplayer.getConnection().getServerPlayer();
			int best = 0;
			for (LoadoutEntry entry : LoadoutService.verified(player).entries()) {
				PowerGrant grant = entry.grant();
				if (!entry.sounding() || grant.manaClass().orElse(null) != ManaClass.EVENT || entry.key() == PowerKey.NONE || grant.mana() <= 0
					|| !CooldownService.ready(player, grant.power())) continue;
				int price = ManaService.cost(player, grant);
				best = best == 0 ? price : Math.min(best, price);
			}
			return best;
		});
		Veldar.LOGGER.info("[test] the cheapest ready event of the loadout costs {}", readyEvent);
		check(readyEvent > 0, "the loadout has an event that is ready, or the tick is not tested");
		context.waitFor(mc -> ManaHud.remainderUnits() == readyEvent, 40);

		bindweedPrices(context, singleplayer);
		singleplayer.getServer().runOnServer(server -> ManaService.set(singleplayer.getConnection().getServerPlayer(), 650));
		context.waitFor(mc -> ClientMana.get().centi() == 650 && Math.abs(ManaHud.shown() - 650F / 1800F) < 0.001F, 40);

		// 0.2.14: the flask in the top right corner under one harmful effect. Vanilla draws the harmful row at y 27 whether or not good
		// effects exist, so the flask sits 51 px lower than bare (3 + 51), and the tooltip hint lines are in the shots of the masters above
		typeCommand(context, "/veldar hud corner top_right");
		context.waitFor(mc -> HudConfig.current().corner() == HudConfig.Corner.TOP_RIGHT, 20);
		singleplayer.getServer().runOnServer(server -> singleplayer.getConnection().getServerPlayer()
			.addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.WEAKNESS, 6000, 0)));
		context.waitFor(mc -> mc.player.hasEffect(net.minecraft.world.effect.MobEffects.WEAKNESS), 20);
		context.waitTicks(20);
		context.runOnClient(mc -> {
			mc.particleEngine.clearParticles();
			mc.gui.hud.getChat().clearMessages(false);
		});
		int lowered = context.computeOnClient(mc -> ManaHud.effectsTarget());
		check(lowered == 51, "the flask sits under the harmful row, 51 px down: " + lowered);
		guiShot(context, 854, 480, "mana_gauge_top_right_harmful_427x240");
		guiShot(context, 640, 480, "mana_gauge_top_right_harmful_320x240");
		guiShot(context, 960, 540, "mana_gauge_top_right_harmful_480x270");
		singleplayer.getServer().runOnServer(server -> singleplayer.getConnection().getServerPlayer().removeEffect(net.minecraft.world.effect.MobEffects.WEAKNESS));
		typeCommand(context, "/veldar hud corner bottom_right");
		context.waitFor(mc -> HudConfig.current().corner() == HudConfig.Corner.BOTTOM_RIGHT, 20);
		context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));

		// The Зарубка of the first rite reads «Пробуждение: день N» in the tooltip, with no «(день N)» added to it (the others have it)
		int swordSlot = MASTER_SLOTS.get("dry_wind");
		Notches notchesBefore = singleplayer.getServer().computeOnServer(server -> {
			ServerPlayer player = singleplayer.getConnection().getServerPlayer();
			ItemStack stack = player.getInventory().getItem(swordSlot);
			Notches saved = Artifacts.notches(stack);
			Artifacts.addNotch(stack, Notch.awakening(player.nameAndId(), 12));
			return saved;
		});
		context.waitTicks(3);
		List<String> notchLines = tooltip(context, swordSlot);
		check(notchLines.contains(" Пробуждение: день 12") && notchLines.stream().noneMatch(line -> line.contains("Пробуждение: день 12 (")), "the rite's notch in the tooltip: " + notchLines);
		check(notchLines.stream().anyMatch(line -> line.startsWith(" Вручена: ") && line.contains(" (день ")), "the older notches keep their day: " + notchLines);
		singleplayer.getServer().runOnServer(server -> singleplayer.getConnection().getServerPlayer().getInventory().getItem(swordSlot).set(VeldarComponents.NOTCHES, notchesBefore));
		context.waitTicks(3);

		// F1, creative and spectator hide it; drawn off the frame, as the HUD pass would
		int shown1 = context.computeOnClient(VeldarClientGameTest::hudDraws);
		int shown2 = context.computeOnClient(VeldarClientGameTest::hudDraws);
		check(shown2 == shown1 + 1, "the flask is drawn once per HUD pass: " + shown1 + " then " + shown2);
		context.runOnClient(mc -> mc.gui.hud.toggle());
		int hiddenBefore = context.computeOnClient(VeldarClientGameTest::hudDraws);
		int hiddenAfter = context.computeOnClient(VeldarClientGameTest::hudDraws);
		check(hiddenAfter == hiddenBefore, "F1 hides the flask");
		guiShot(context, 854, 480, "mana_gauge_f1_hidden");
		context.runOnClient(mc -> mc.gui.hud.toggle());
		check(context.computeOnClient(VeldarClientGameTest::hudDraws) == hiddenAfter + 1, "and F1 again brings it back");
		for (net.minecraft.world.level.GameType mode : List.of(net.minecraft.world.level.GameType.CREATIVE, net.minecraft.world.level.GameType.SPECTATOR)) {
			singleplayer.getServer().runOnServer(server -> singleplayer.getConnection().getServerPlayer().setGameMode(mode));
			context.waitFor(mc -> mc.player.isCreative() == (mode == net.minecraft.world.level.GameType.CREATIVE) && mc.player.isSpectator() == (mode == net.minecraft.world.level.GameType.SPECTATOR), 20);
			context.waitTicks(2);
			int before = context.computeOnClient(VeldarClientGameTest::hudDraws);
			check(context.computeOnClient(VeldarClientGameTest::hudDraws) == before, "no flask in " + mode);
		}
		singleplayer.getServer().runOnServer(server -> singleplayer.getConnection().getServerPlayer().setGameMode(net.minecraft.world.level.GameType.SURVIVAL));
		context.waitFor(mc -> !mc.player.isCreative() && !mc.player.isSpectator(), 20);
		context.waitTicks(2);
		int back = context.computeOnClient(VeldarClientGameTest::hudDraws);
		check(context.computeOnClient(VeldarClientGameTest::hudDraws) == back + 1, "survival again: the flask is back");

		// The settings, typed through the chat screen with real keys
		context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
		// The server's tree has the command, so the chat box knows it: the nodes are there, a line parses to its end and is not red,
		// the two literals complete under /veldar, and the server's own arguments still complete (the settings and their words
		// are completed by the server, checked in HudSettingsGameTest: asking it here would wait on the thread that answers)
		check(context.computeOnClient(mc -> {
			CommandNode<ClientSuggestionProvider> hud = mc.player.connection.getCommands().getRoot().getChild("veldar").getChild("hud");
			return hud != null && hud.getChild("что") != null && hud.getChild("что").getChild("значение") != null;
		}), "the tree the client got has /veldar hud <что> <значение>");
		for (String line : List.of("veldar hud", "veldar hud text", "veldar hud text units", "veldar hud text числа", "veldar hud offset_x -5")) {
			check(context.computeOnClient(mc -> {
				ParseResults<ClientSuggestionProvider> parse = mc.player.connection.getCommands().parse(line, mc.player.connection.getSuggestionsProvider());
				return parse.getExceptions().isEmpty() && !parse.getReader().canRead();
			}), "the chat box parses «" + line + "» to its end");
		}
		check(context.computeOnClient(mc -> clientSuggestions(mc, "veldar ").containsAll(List.of("hud", "help"))), "the literals complete under /veldar: «hud» and «help»");
		check(context.computeOnClient(mc -> clientSuggestions(mc, "veldar give ").containsAll(List.of("great_serpent", "Полоз"))), "and the server's own arguments still complete");
		typeCommand(context, "/veldar hud text units");
		context.waitFor(mc -> HudConfig.current().text() == HudConfig.Text.UNITS, 20);
		check(chatTexts(context).contains("Флакон: вид числа - 36/49."), "the answer in the chat: " + chatTexts(context));
		check(context.computeOnClient(mc -> {
			try {
				return Files.readString(HudConfig.file()).contains("hud.text=units");
			} catch (IOException e) {
				return false;
			}
		}), "the file is written with hud.text=units");
		guiShot(context, 854, 480, "mana_gauge_units");
		// A bad value is refused and nothing changes; an unknown setting is named
		typeCommand(context, "/veldar hud text loud");
		context.waitFor(mc -> chatTexts(context).stream().anyMatch(line -> line.startsWith("Флакон: для настройки «вид числа» не подходит «loud». Можно: percent, units, off, нет, проценты, числа")), 20);
		check(context.computeOnClient(mc -> HudConfig.current().text() == HudConfig.Text.UNITS), "the setting is as it was");
		typeCommand(context, "/veldar hud offset_x 1.5");
		context.waitFor(mc -> chatTexts(context).stream().anyMatch(line -> line.startsWith("Флакон: для настройки «сдвиг вправо» нужно целое число")), 20);
		typeCommand(context, "/veldar hud colour red");
		context.waitFor(mc -> chatTexts(context).stream().anyMatch(line -> line.startsWith("Флакон: нет такой настройки «colour». Есть: corner, ")), 20);
		typeCommand(context, "/veldar hud");
		context.waitFor(mc -> chatTexts(context).contains("Флакон: настройки.") && chatTexts(context).contains("  вид числа - 36/49"), 20);
		typeCommand(context, "/veldar hud text");
		context.waitFor(mc -> chatTexts(context).stream().filter(line -> line.equals("Флакон: вид числа - 36/49.")).count() >= 2, 20);
		// Only the hud lines are answered by the client: every other /veldar line goes on to the server as typed
		CHAT.clear();
		typeCommand(context, "/veldar help");
		context.waitFor(mc -> CHAT.contains("[Наследие] Наследие Велдаров: клавиши и команды"), 40);
		check(CHAT.stream().anyMatch(line -> line.contains("/veldar hud <что> <значение> - настройки флакона.")), "and its help names the hud command: " + CHAT);
		check(CHAT.stream().noneMatch(line -> line.contains("хранятся у игрока")), "no hud line reached the server: " + CHAT);
		typeCommand(context, "/veldar hud text percent");
		context.waitFor(mc -> HudConfig.current().text() == HudConfig.Text.PERCENT, 20);
		// Scale 2 typed through the chat, at the window's own 427x240; then the automatic scale on a 1280x720 window at GUI scale 1, where
		// the flask doubles by itself
		typeCommand(context, "/veldar hud scale 2");
		context.waitFor(mc -> HudConfig.current().scale() == HudConfig.Scale.TWO, 20);
		context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
		guiShot(context, 854, 480, "mana_gauge_2x_427x240");
		typeCommand(context, "/veldar hud scale auto");
		context.waitFor(mc -> HudConfig.current().scale() == HudConfig.Scale.AUTO, 20);
		context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
		bigScreenShot(context, "mana_gauge_auto_1280x720_gui1");

		// The signs row: six at once (the real ones are rarely so many), at the three sizes, with the flask beside it
		List<Sign> six = List.of(new Sign(SignIds.TOCSIN, 160, 120, 12), new Sign(SignIds.TOCSIN_RESCUE, 40, 30, Sign.NO_NUMBER), new Sign(SignIds.LODGE_DEBT, 12000, 9000, 2),
			new Sign(SignIds.CATCH_FALL, 0, 0, 3), new Sign(Veldar.id("no_such_power"), 600, 450, Sign.NO_NUMBER), new Sign(SignIds.CATCH_FALL, 2400, 400, 1));
		context.runOnClient(mc -> ClientSigns.receive(new SignsPayload(six)));
		guiShot(context, 640, 480, "signs_320x240");
		guiShot(context, 960, 540, "signs_480x270");
		guiShot(context, 854, 480, "signs_427x240");
		// The flask in the bottom left corner: the row goes up round it rather than under it
		context.runOnClient(mc -> HudConfig.DEFAULT.with(HudConfig.Setting.CORNER, "bottom_left").apply());
		guiShot(context, 640, 480, "signs_gauge_bottom_left_320x240");
		context.runOnClient(mc -> HudConfig.DEFAULT.apply());
		context.runOnClient(mc -> ClientSigns.clear());
		singleplayer.getServer().runOnServer(server -> {
			ServerPlayer player = singleplayer.getConnection().getServerPlayer();
			player.removeAttached(VeldarAttachments.MANA_GROWTH);
			CooldownService.resetAll(player);
			ManaService.fill(player);
		});
		context.waitFor(mc -> ClientMana.get().maxCenti() == 1000 && ClientMana.get().centi() == 1000, 40);
		selectHotbar(context, PLAIN_PICKAXE_SLOT);
		context.runOnClient(mc -> mc.gui.hud.setOverlayMessage(Component.empty(), false));
	}

	private static void bindweedPrices(ClientGameTestContext context, TestSingleplayerContext singleplayer) {
		BindweedScene scene = enterBindweedScene(context, singleplayer);
		OVERLAY.clear();
		try {
			singleplayer.getServer().runOnServer(server -> {
				ServerPlayer player = singleplayer.getConnection().getServerPlayer();
				CooldownService.resetAll(player);
				ManaService.set(player, 1800);
			});
			context.waitFor(mc -> ClientMana.get().centi() == 1800 && Math.abs(ManaHud.shown() - 1F) < 0.001F, 40);
			check(context.computeOnClient(mc -> ManaHud.previewTicks() == 0 && ManaHud.flashTicks() == 0), "no price shows before a press");
			context.getInput().pressKey(VeldarKeys.ABILITY);
			context.waitFor(mc -> ClientSigns.get().stream().anyMatch(shown -> shown.sign().id().equals(BINDWEED)), 40);
			check(context.computeOnClient(mc -> ManaHud.previewTicks() == 0 && ManaHud.flashTicks() == 0), "a press that works shows no price");
			context.getInput().pressKey(VeldarKeys.ABILITY);
			context.waitFor(mc -> overlay(mc, SERPENT_HOTBAR_SLOT) > 0, 20);
			singleplayer.getServer().runOnServer(server -> ManaService.set(singleplayer.getConnection().getServerPlayer(), 1200));
			context.waitFor(mc -> Math.abs(ManaHud.shown() - 1200F / 1800F) < 0.001F, 20);
			context.getInput().pressKey(VeldarKeys.ABILITY);
			context.waitFor(mc -> ClientSigns.get().stream().anyMatch(shown -> shown.sign().id().equals(SignIds.BINDWEED_WAIT)), 20);
			check(context.computeOnClient(mc -> ManaHud.previewTicks() == 0 && ManaHud.flashTicks() == 0),
				"Bindweed on cooldown shows only the wait sign");

			// A neutral quote for another power still draws the ordinary preview.
			context.runOnClient(mc -> ManaHud.quote(new PriceQuotePayload(600, PriceQuotePayload.COOLDOWN)));
			check(context.computeOnClient(mc -> ManaHud.previewCenti() == 600 && ManaHud.flashTicks() == 0), "a neutral quote does not flash");
			guiShot(context, 854, 480, "mana_gauge_cost_preview");

			// Bindweed shortfall goes to the signs. The flask still renders a quoted refusal for other powers.
			context.waitTicks(35);
			singleplayer.getServer().runOnServer(server -> {
				ServerPlayer player = singleplayer.getConnection().getServerPlayer();
				CooldownService.resetAll(player);
				ManaService.set(player, 300);
			});
			context.waitFor(mc -> ClientMana.get().centi() == 300 && ManaHud.previewTicks() == 0, 40);
			context.getInput().pressKey(VeldarKeys.ABILITY);
			context.waitFor(mc -> ClientSigns.get().stream().anyMatch(shown -> shown.sign().id().equals(SignIds.BINDWEED_REFUSED)
				&& shown.sign().number() == 6), 20);
			check(context.computeOnClient(mc -> ManaHud.flashTicks() == 0 && ManaHud.previewTicks() == 0),
				"Bindweed shortfall shows its sign without a flask quote");
			guiShot(context, 854, 480, "bindweed_refusal");
			context.runOnClient(mc -> ManaHud.quote(new PriceQuotePayload(600, PriceQuotePayload.REFUSED)));
			context.waitFor(mc -> ManaHud.flashTicks() >= 4, 20);
			guiShot(context, 854, 480, "mana_gauge_refusal_flash");
			check(context.computeOnClient(mc -> ManaHud.previewCenti() == 600), "a quoted refusal for another power still shows its cost");
			context.waitFor(mc -> ManaHud.flashTicks() == 0 && ManaHud.previewTicks() == 0
				&& ClientSigns.get().stream().noneMatch(shown -> shown.sign().id().equals(SignIds.BINDWEED_REFUSED)), 65);

			singleplayer.getServer().runOnServer(server -> {
				ServerPlayer player = singleplayer.getConnection().getServerPlayer();
				ManaService.fill(player);
				ManaService.warm(player);
			});
			context.waitFor(mc -> ClientMana.get().centi() == 1800, 20);
			context.getInput().pressKey(VeldarKeys.ABILITY);
			context.waitFor(mc -> ClientSigns.get().stream().anyMatch(shown -> shown.sign().id().equals(BINDWEED)), 40);
			singleplayer.getServer().runOnServer(server -> ManaService.set(singleplayer.getConnection().getServerPlayer(), 10));
			context.waitFor(mc -> ClientSigns.get().stream().anyMatch(shown -> shown.sign().id().equals(SignIds.BINDWEED_REFUSED)
				&& shown.sign().number() == 1), 30);
			check(context.computeOnClient(mc -> ClientSigns.get().stream().noneMatch(shown -> shown.sign().id().equals(BINDWEED))
				&& ManaHud.flashTicks() == 0 && ManaHud.previewTicks() == 0), "the failed road debit clears the active sign and shows a refusal sign");
			check(OVERLAY.isEmpty(), "Bindweed writes no action bar line for cooldown or failed payment: " + OVERLAY);
			guiShot(context, 854, 480, "bindweed_dry_sign");
			context.waitTicks(35);
		} finally {
			leaveBindweedScene(context, singleplayer, scene);
		}
	}

	// The flask is drawn once for each pass of the whole HUD off the frame; the counter of draws tells whether it was
	private static int hudDraws(Minecraft mc) {
		GuiRenderState state = new GuiRenderState();
		mc.gui.hud.extractRenderState(new GuiGraphicsExtractor(mc, state, 0, 0), DeltaTracker.ONE);
		return ManaHud.draws();
	}

	// A command typed into the chat screen with real keys and sent with Enter
	private static void typeCommand(ClientGameTestContext context, String command) {
		context.setScreen(() -> new ChatScreen("", false));
		context.getInput().typeChars(command);
		context.getInput().pressKey(InputConstants.KEY_RETURN);
		context.waitTicks(2);
		context.setScreen(() -> null);
	}

	// The chat's lines as plain text, the client's own messages included (the replies of a client command)
	private static List<String> chatTexts(ClientGameTestContext context) {
		return context.computeOnClient(mc -> {
			try {
				Field field = ChatComponent.class.getDeclaredField("allMessages");
				field.setAccessible(true);
				List<?> messages = (List<?>) field.get(mc.gui.hud.getChat());
				List<String> out = new ArrayList<>();
				for (Object message : messages) out.add(((net.minecraft.client.multiplayer.chat.GuiMessage) message).content().getString());
				return out;
			} catch (ReflectiveOperationException e) {
				throw new AssertionError("no field allMessages", e);
			}
		});
	}

	/**
	 * A screenshot with the GUI of this size: the window's GUI scale (the automatic one, 2) is kept and the framebuffer the GUI is cut
	 * from is given the size; GUI width and height are asserted before the shot (a plain withSize leaves the GUI at the window's
	 * own 427x240). Put back after.
	 */
	private static void guiShot(ClientGameTestContext context, int framebufferWidth, int framebufferHeight, String name) {
		int[] saved = context.computeOnClient(mc -> {
			Window window = mc.getWindow();
			int scale = window.getGuiScale();
			check(scale == 2, "the automatic GUI scale of this window is 2: " + scale);
			int[] before = {windowField(window, "framebufferWidth", null), windowField(window, "framebufferHeight", null), scale};
			windowField(window, "framebufferWidth", framebufferWidth);
			windowField(window, "framebufferHeight", framebufferHeight);
			window.setGuiScale(scale);
			check(window.getGuiScaledWidth() == framebufferWidth / scale + framebufferWidth % scale && window.getGuiScaledHeight() == framebufferHeight / scale + framebufferHeight % scale,
				name + ": the GUI is " + window.getGuiScaledWidth() + "x" + window.getGuiScaledHeight());
			return before;
		});
		try {
			context.takeScreenshot(TestScreenshotOptions.of(name).withSize(framebufferWidth, framebufferHeight));
		} finally {
			context.runOnClient(mc -> {
				Window window = mc.getWindow();
				windowField(window, "framebufferWidth", saved[0]);
				windowField(window, "framebufferHeight", saved[1]);
				window.setGuiScale(saved[2]);
			});
		}
	}

	/**
	 * A screenshot of a 1280x720 window at GUI scale 1: the fields the GUI is cut from are set to what such a window has (the framebuffer,
	 * the window's height the automatic flask scale reads, the GUI scale), asserted, and put back after. There the flask doubles by itself.
	 */
	private static void bigScreenShot(ClientGameTestContext context, String name) {
		int[] saved = context.computeOnClient(mc -> {
			Window window = mc.getWindow();
			int[] before = {windowField(window, "framebufferWidth", null), windowField(window, "framebufferHeight", null), windowField(window, "height", null), window.getGuiScale()};
			windowField(window, "framebufferWidth", 1280);
			windowField(window, "framebufferHeight", 720);
			windowField(window, "height", 720);
			window.setGuiScale(1);
			check(window.getGuiScaledWidth() == 1280 && window.getGuiScaledHeight() == 720, name + ": the GUI is " + window.getGuiScaledWidth() + "x" + window.getGuiScaledHeight());
			check(ManaHud.scale(mc, HudConfig.current()) == 2, name + ": the automatic scale of the flask is 2 at GUI scale 1 on a window 720 high");
			return before;
		});
		try {
			context.takeScreenshot(TestScreenshotOptions.of(name).withSize(1280, 720));
		} finally {
			context.runOnClient(mc -> {
				Window window = mc.getWindow();
				windowField(window, "framebufferWidth", saved[0]);
				windowField(window, "framebufferHeight", saved[1]);
				windowField(window, "height", saved[2]);
				window.setGuiScale(saved[3]);
			});
		}
	}

	// Reads (value null) or sets a private int field of the window
	static int windowField(Window window, String name, @Nullable Integer value) {
		try {
			Field field = Window.class.getDeclaredField(name);
			field.setAccessible(true);
			if (value != null) field.setInt(window, value);
			return field.getInt(window);
		} catch (ReflectiveOperationException e) {
			throw new AssertionError("no field " + name, e);
		}
	}

	// What the action bar shows now, read from the HUD's private field
	private static String overlayText(Minecraft mc) {
		try {
			Field field = Hud.class.getDeclaredField("overlayMessageString");
			field.setAccessible(true);
			Component text = (Component) field.get(mc.gui.hud);
			return text == null ? "" : text.getString();
		} catch (ReflectiveOperationException e) {
			throw new AssertionError("no field overlayMessageString", e);
		}
	}

	/**
	 * 0.1.11: the commands as the client has them. The host joined as an admin (veldar:admin), so its tree has every
	 * subcommand; the client parses the target arguments itself (the two custom types reached it, Cyrillic unquoted and
	 * a quoted name of two words), suggests them under the chat box, and shows the help with the keys it binds.
	 */
	private static void commands(ClientGameTestContext context, TestSingleplayerContext singleplayer) {
		context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
		check(context.computeOnClient(mc -> hasSubcommand(mc, Texts.CMD_GIVE) && hasSubcommand(mc, Texts.CMD_ALLOW)),
			"the admin's tree after the reopen");
		String serpent = context.computeOnClient(mc -> clientTarget(mc, "veldar give Полоз"));
		check(serpent.equals("great_serpent"), "the client parses /veldar give Полоз: " + serpent);
		String lodestar = context.computeOnClient(mc -> clientTarget(mc, "veldar give \"Путеводная Звезда\""));
		check(lodestar.equals("lodestar"), "the client parses a quoted name: " + lodestar);
		// An unknown word, and the approved «все» half typed, show no parse error under the chat box (one line, too narrow
		// for the list of ids); the server answers an unknown word in the chat, where the line wraps
		String unknown = context.computeOnClient(mc -> clientTarget(mc, "veldar give Меч"));
		check(unknown.equals("unknown Меч"), "the client leaves an unknown word to the server: " + unknown);
		String partial = context.computeOnClient(mc -> clientTarget(mc, "veldar allow вс"));
		check(partial.equals("unknown вс"), "no error while «все» is typed: " + partial);
		List<String> suggested = context.computeOnClient(mc -> clientSuggestions(mc, "veldar give "));
		check(suggested.containsAll(List.of("great_serpent", "Полоз", "\"Путеводная Звезда\"")) && !suggested.contains("hand")
			&& !suggested.contains("all"), "the client suggests the masters for give: " + suggested);
		List<String> owner = context.computeOnClient(mc -> clientSuggestions(mc, "veldar owner "));
		check(owner.contains("hand") && !owner.contains("all"), "the client suggests hand for owner: " + owner);

		// Typed, not preset: the chat screen shows suggestions only once its text was edited
		context.runOnClient(mc -> mc.gui.hud.setOverlayMessage(Component.empty(), false));
		context.setScreen(() -> new ChatScreen("", false));
		context.getInput().typeChars("/veldar give ");
		context.waitTicks(5);
		check(context.computeOnClient(mc -> mc.gui.screen() instanceof ChatScreen), "the chat is open");
		context.takeScreenshot("commands_suggest");
		context.setScreen(() -> null);

		// The server's answer to the unknown word, in the chat (off the screenshots)
		CHAT.clear();
		context.runOnClient(mc -> mc.player.connection.sendCommand("veldar give Меч"));
		context.waitFor(mc -> CHAT.stream().anyMatch(line -> line.startsWith("Неизвестная вещь мастера: Меч. Доступны: iron_heart, ")), 40);
		context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));

		// The help: the keys as the player bound them (the client resolves the keybinds), then the admin lines
		String x = context.computeOnClient(mc -> VeldarKeys.ABILITY.getTranslatedKeyMessage().getString());
		String z = context.computeOnClient(mc -> VeldarKeys.ARMOR.getTranslatedKeyMessage().getString());
		CHAT.clear();
		context.runOnClient(mc -> mc.player.connection.sendCommand("veldar help"));
		context.waitFor(mc -> CHAT.contains("  /veldar hearth [give [ник]|clear] - Последний Очаг."), 40);
		check(CHAT.contains("[Наследие] Наследие Велдаров: клавиши и команды"), "help header: " + CHAT);
		check(CHAT.contains("  " + x + " - сила вещи в руке, иначе сила брони."), "X line: " + CHAT);
		check(CHAT.contains("  " + z + " - силы надетой брони, не больше двух за нажатие."), "Z line: " + CHAT);
		check(CHAT.stream().noneMatch(line -> line.contains("key.veldar")), "no raw key ids: " + CHAT);
		context.setScreen(() -> new ChatScreen("", false));
		context.waitTicks(3);
		// The whole admin help, wrapped as the chat draws it, fits the open chat: the header is on screen, not scrolled off
		int[] rows = context.computeOnClient(mc -> new int[] {chatRows(mc.gui.hud.getChat()), mc.gui.hud.getChat().getLinesPerPage()});
		Veldar.LOGGER.info("[test] the admin help takes {} of {} chat rows", rows[0], rows[1]);
		// The width of every help line as the chat's font sets it, for the estimate of the server-side test (CommandsGameTest.helpFitsTheChat)
		List<String> widths = context.computeOnClient(mc -> CHAT.stream().filter(line -> line.startsWith("  ") || line.startsWith("[Наследие] Наследие Велдаров"))
			.map(line -> mc.font.width(line) + " px, " + line.length() + " chars: " + line).toList());
		Veldar.LOGGER.info("[test] help line widths: {}", widths);
		check(rows[0] <= rows[1], "the help takes " + rows[0] + " chat rows, the open chat shows " + rows[1]);
		context.takeScreenshot("help_admin");
		context.setScreen(() -> null);
	}

	/**
	 * 0.2.14: a master clicked into an open shulker box through the real mouse goes in (it stayed out since 0.1.12). The
	 * client predicts the move and the server confirms it, with no refusal sound and no line; taken out again, the master
	 * is in the same hotbar slot on both sides and the box is empty.
	 */
	private static void shulkerAccepts(ClientGameTestContext context, TestSingleplayerContext singleplayer) {
		// A genuine master of this player into the last hotbar slot but one (no new twin: no admin report in the chat)
		UUID instance = singleplayer.getServer().computeOnServer(server -> {
			Inventory inventory = singleplayer.getConnection().getServerPlayer().getInventory();
			MasterRegistry registry = MasterRegistry.get(server);
			for (int i = 0; i < inventory.getContainerSize(); i++) {
				ArtifactData data = Artifacts.data(inventory.getItem(i));
				if (data == null || data.master().isEmpty()) continue;
				MasterEntry entry = registry.entry(data.master().get());
				if (entry == null || !entry.instance().equals(data.instance())) continue;
				ItemStack master = inventory.getItem(i);
				inventory.setItem(i, inventory.getItem(SHULKER_TEST_SLOT));
				inventory.setItem(SHULKER_TEST_SLOT, master);
				return data.instance();
			}
			return null;
		});
		check(instance != null, "a genuine master in the inventory");
		BlockPos box = context.computeOnClient(mc -> mc.player.blockPosition().east(2));
		singleplayer.getServer().runOnServer(server ->
			singleplayer.getConnection().getServerPlayer().level().setBlockAndUpdate(box, Blocks.SHULKER_BOX.defaultBlockState()));
		context.waitFor(mc -> mc.level.getBlockState(box).is(Blocks.SHULKER_BOX));
		selectHotbar(context, SHULKER_TEST_SLOT);
		context.waitFor(mc -> instance.equals(instanceIn(mc.player.getInventory().getItem(SHULKER_TEST_SLOT))));
		context.getInput().lookAt(box);
		// The help of the step before would cover the action bar in the shot
		context.runOnClient(mc -> {
			mc.gui.hud.getChat().clearMessages(false);
			mc.gui.hud.setOverlayMessage(Component.empty(), false);
		});
		OVERLAY.clear();
		forgetCues(singleplayer);
		context.getInput().pressKey(options -> options.keyUse);
		context.waitForScreen(ShulkerBoxScreen.class);

		int masterSlot = SHULKER_HOTBAR_START + SHULKER_TEST_SLOT;
		hover(context, masterSlot);
		context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_LEFT);
		context.waitFor(mc -> instance.equals(instanceIn(mc.player.containerMenu.getCarried())));
		hover(context, 0);
		context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_LEFT);
		// The server's round trip: the master lies in slot 0 on the client, the cursor is empty
		context.waitFor(mc -> instance.equals(instanceIn(mc.player.containerMenu.getSlot(0).getItem())) && mc.player.containerMenu.getCarried().isEmpty());
		singleplayer.getConnection().waitForServerboundPackets();
		String server = singleplayer.getServer().computeOnServer(s -> {
			ServerPlayer player = singleplayer.getConnection().getServerPlayer();
			boolean held = player.getInventory().getItem(SHULKER_TEST_SLOT).isEmpty() && player.containerMenu.getCarried().isEmpty();
			boolean inBox = player.level().getBlockEntity(box) instanceof ShulkerBoxBlockEntity shulker && instance.equals(instanceIn(shulker.getItem(0)));
			return held && inBox ? "ok" : "hotbar slot empty " + held + ", master in the box " + inBox;
		});
		check(server.equals("ok"), "the server: " + server);
		check(cuesHeard(singleplayer).stream().noneMatch(c -> c == Cue.REFUSE), "no refusal sound: " + cuesHeard(singleplayer));
		check(OVERLAY.isEmpty(), "and no line: " + OVERLAY);
		context.takeScreenshot("shulker_accepts");

		// Taken out again: back into the same hotbar slot
		hover(context, 0);
		context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_LEFT);
		context.waitFor(mc -> instance.equals(instanceIn(mc.player.containerMenu.getCarried())));
		hover(context, masterSlot);
		context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_LEFT);
		context.waitFor(mc -> mc.player.containerMenu.getCarried().isEmpty());
		singleplayer.getConnection().waitForServerboundPackets();
		check(context.computeOnClient(mc -> instance.equals(instanceIn(mc.player.getInventory().getItem(SHULKER_TEST_SLOT)))),
			"the client's hotbar has the master back");
		String back = singleplayer.getServer().computeOnServer(s -> {
			ServerPlayer player = singleplayer.getConnection().getServerPlayer();
			boolean held = instance.equals(instanceIn(player.getInventory().getItem(SHULKER_TEST_SLOT))) && player.containerMenu.getCarried().isEmpty();
			boolean empty = player.level().getBlockEntity(box) instanceof ShulkerBoxBlockEntity shulker && shulker.isEmpty();
			return held && empty ? "ok" : "held " + held + ", box empty " + empty;
		});
		check(back.equals("ok"), "the server after taking it out: " + back);
		context.setScreen(() -> null);
		context.waitTicks(3);
		singleplayer.getServer().runOnServer(s ->
			singleplayer.getConnection().getServerPlayer().level().setBlockAndUpdate(box, Blocks.AIR.defaultBlockState()));
	}

	// The instance UUID a stack carries, or null
	private static @Nullable UUID instanceIn(ItemStack stack) {
		ArtifactData data = Artifacts.data(stack);
		return data == null ? null : data.instance();
	}

	/**
	 * 0.1.12: replies that name a master read «Имя: поле - значение» (user decision of 16.10). Бурелом is issued anew to
	 * Аня for this (the host's old one taken away first), then edited by the host; nobody else hears the replies (they
	 * reach the sender, the admins but him, and players offline get no notices).
	 */
	private static void commandReplies(ClientGameTestContext context, TestSingleplayerContext singleplayer) {
		NameAndId vera = new NameAndId(UUID.fromString("3a7c5e21-9d4b-4f80-8c62-1b5e7f9a0d03"), "Вера");
		singleplayer.getServer().runOnServer(server -> {
			server.services().nameToIdCache().add(ANYA);
			server.services().nameToIdCache().add(MISHA);
			server.services().nameToIdCache().add(vera);
			// The host's own Бурелом would be a twin of the new instance, and the sweep would report it to the admins
			Inventory inventory = singleplayer.getConnection().getServerPlayer().getInventory();
			for (int i = 0; i < inventory.getContainerSize(); i++) {
				if (inventory.getItem(i).is(VeldarItems.WINDFALL)) inventory.setItem(i, ItemStack.EMPTY);
			}
			MasterRegistry.get(server).restore(Veldar.id("windfall"), null);
			MasterService.issue(server, Masters.byId(Veldar.id("windfall")).orElseThrow(), ANYA);
		});
		String name = playerName(context);
		// The name of the held master, shown when it came back to the hotbar in the step before, fades after 40 ticks
		context.waitTicks(45);
		// Whatever the step before left in the action bar
		context.runOnClient(mc -> {
			mc.gui.hud.getChat().clearMessages(false);
			mc.gui.hud.setOverlayMessage(Component.empty(), false);
		});
		CHAT.clear();
		List<String> expected = List.of(
			"[Наследие] Бурелом: владелец - Миша, ступень 1.",
			"[Наследие] Бурелом: допуск - Вера.",
			"[Наследие] Бурелом: ступень 3 «помнит».",
			"[Наследие] Вера: допуск - Бурелом.",
			"[Наследие] " + name + ": перезарядки сброшены.");
		for (String command : List.of("veldar owner Бурелом Миша", "veldar allow Бурелом Вера", "veldar stage Бурелом 3", "veldar access Вера",
				"veldar cooldown-reset")) {
			int before = CHAT.size();
			context.runOnClient(mc -> mc.player.connection.sendCommand(command));
			context.waitFor(mc -> CHAT.size() > before, 40);
		}
		check(CHAT.equals(expected), "the replies: " + CHAT);
		context.setScreen(() -> new ChatScreen("", false));
		context.waitTicks(3);
		context.takeScreenshot("command_replies");
		context.setScreen(() -> null);
	}

	/**
	 * 0.2.3: the silence in combat as the player sees it. A real blow at a second player cannot be struck with one player
	 * in the world, so the combat clock is started through the server's seam; the key is the real Z. Скок (Z of Звездопад's
	 * boots, stage 2) is refused with «Скок: молчит в бою.» on the action bar, the server spends no Ether and starts no
	 * cooldown; with the clock cleared the same key fires it. The helmet, chest and leggings are taken off for the step
	 * (their Z would answer first) and put back. The step ends with the clock running again, so the close of the world
	 * must clear it (the stop hook; a leave keeps a running clock).
	 */
	private static void combatSilence(ClientGameTestContext context, TestSingleplayerContext singleplayer) {
		List<ItemStack> worn = singleplayer.getServer().computeOnServer(server -> {
			ServerPlayer player = singleplayer.getConnection().getServerPlayer();
			check(player.getItemBySlot(EquipmentSlot.FEET).is(VeldarItems.STARFALL), "Звездопад on the feet: " + player.getItemBySlot(EquipmentSlot.FEET));
			List<ItemStack> saved = List.of(player.getItemBySlot(EquipmentSlot.HEAD).copy(), player.getItemBySlot(EquipmentSlot.CHEST).copy(),
				player.getItemBySlot(EquipmentSlot.LEGS).copy());
			player.setItemSlot(EquipmentSlot.HEAD, ItemStack.EMPTY);
			player.setItemSlot(EquipmentSlot.CHEST, ItemStack.EMPTY);
			player.setItemSlot(EquipmentSlot.LEGS, ItemStack.EMPTY);
			CooldownService.resetAll(player);
			ManaService.fill(player);
			CombatClock.start(player);
			return saved;
		});
		context.waitFor(mc -> mc.player.getItemBySlot(EquipmentSlot.HEAD).isEmpty() && mc.player.getItemBySlot(EquipmentSlot.CHEST).isEmpty()
			&& mc.player.getItemBySlot(EquipmentSlot.LEGS).isEmpty() && mc.player.getItemBySlot(EquipmentSlot.FEET).is(VeldarItems.STARFALL), 20);
		context.runOnClient(mc -> {
			mc.gui.hud.getChat().clearMessages(false);
			mc.gui.hud.setOverlayMessage(Component.empty(), false);
		});
		OVERLAY.clear();
		forgetCues(singleplayer);
		int accepted = pressesAccepted(singleplayer);
		context.getInput().pressKey(VeldarKeys.ARMOR);
		waitForCue(context, singleplayer, Cue.REFUSE, 20);
		check(OVERLAY.isEmpty(), "the silence in combat is a sound, no line: " + OVERLAY);
		check(pressesAccepted(singleplayer) == accepted + 1, "the press reached the server");
		DispatchReport silenced = lastReport(singleplayer);
		check(silenced.key() == PowerKey.Z && silenced.fired().isEmpty() && silenced.outcome(LEAP).equals(Optional.of(DispatchReport.Outcome.SILENCED)),
			"Z refused Скок for the combat clock: " + silenced);
		check(singleplayer.getServer().computeOnServer(server -> {
			ServerPlayer player = singleplayer.getConnection().getServerPlayer();
			return CombatClock.inCombat(player) && CooldownService.ready(player, LEAP) && ManaService.centi(player) == ManaService.maxCenti(player);
		}), "in combat, no cooldown and a full flask after the refusal");
		context.takeScreenshot("silent_in_combat");

		// The clock over, the same key fires it and takes the Ether
		singleplayer.getServer().runOnServer(server -> CombatClock.clear(singleplayer.getConnection().getServerPlayer()));
		context.waitTicks(25);
		OVERLAY.clear();
		forgetCues(singleplayer);
		context.getInput().pressKey(VeldarKeys.ARMOR);
		waitForCue(context, singleplayer, Cue.REFUSE, 20);
		check(lastReport(singleplayer).fired().equals(List.of(LEAP)), "Z fired Скок out of combat: " + lastReport(singleplayer));
		check(singleplayer.getServer().computeOnServer(server -> !CooldownService.ready(singleplayer.getConnection().getServerPlayer(), LEAP)),
			"and its cooldown runs");

		singleplayer.getServer().runOnServer(server -> {
			ServerPlayer player = singleplayer.getConnection().getServerPlayer();
			player.setItemSlot(EquipmentSlot.HEAD, worn.get(0));
			player.setItemSlot(EquipmentSlot.CHEST, worn.get(1));
			player.setItemSlot(EquipmentSlot.LEGS, worn.get(2));
			CooldownService.resetAll(player);
			ManaService.fill(player);
			CombatClock.start(player);
		});
		context.waitFor(mc -> mc.player.getItemBySlot(EquipmentSlot.HEAD).is(VeldarItems.NIGHT_HAG), 20);
		context.runOnClient(mc -> mc.gui.hud.setOverlayMessage(Component.empty(), false));
		check(singleplayer.getServer().computeOnServer(server -> CombatClock.inCombat(singleplayer.getConnection().getServerPlayer())),
			"the clock runs as the world closes");
	}

	private static boolean hasSubcommand(Minecraft mc, String name) {
		CommandNode<ClientSuggestionProvider> root = mc.player.connection.getCommands().getRoot().getChild(Texts.CMD_ROOT);
		return root != null && root.getChild(name) != null;
	}

	// What the client's own tree makes of the command: the master path, or the error
	private static String clientTarget(Minecraft mc, String command) {
		ParseResults<ClientSuggestionProvider> parse = mc.player.connection.getCommands().parse(command, mc.player.connection.getSuggestionsProvider());
		if (!parse.getExceptions().isEmpty()) return "error " + parse.getExceptions().values().iterator().next().getRawMessage().getString();
		if (parse.getReader().canRead()) return "stopped at " + parse.getReader().getCursor();
		ParsedArgument<ClientSuggestionProvider, ?> argument = parse.getContext().getArguments().get(VeldarCommands.ARG_TARGET);
		if (argument != null && argument.getResult() instanceof ParsedTarget.Unknown unknown) return "unknown " + unknown.raw();
		return argument != null && argument.getResult() instanceof ArtifactTarget.Master(MasterDef def) ? def.path() : "no master: " + argument;
	}

	private static List<String> clientSuggestions(Minecraft mc, String command) {
		CommandDispatcher<ClientSuggestionProvider> dispatcher = mc.player.connection.getCommands();
		return dispatcher.getCompletionSuggestions(dispatcher.parse(command, mc.player.connection.getSuggestionsProvider())).join().getList()
			.stream().map(Suggestion::getText).toList();
	}

	// An OS key repeat of a held key through the real keyboard handler, which sets the mappings down and clicks them
	private static void repeat(ClientGameTestContext context, InputConstants.Key key) {
		context.runOnClient(mc -> mc.keyboardHandler.keyPress(mc.getWindow().handle(), InputConstants.REPEAT,
			new KeyEvent(key.getValue(), SDLKeyboard.SDL_GetKeyFromScancode(key.getValue(), (short) 0, false), 0)));
	}

	// Waits up to a second for the server to have accepted this many presses (the predicate of waitFor runs on the client thread)
	private static void waitForAccepted(ClientGameTestContext context, TestSingleplayerContext singleplayer, int total) {
		for (int tick = 0; tick < 20 && pressesAccepted(singleplayer) != total; tick++) context.waitTick();
		check(pressesAccepted(singleplayer) == total, "the press reached the server: " + pressesAccepted(singleplayer) + " of " + total);
	}

	private static int pressesAccepted(TestSingleplayerContext singleplayer) {
		return singleplayer.getServer().computeOnServer(server ->
			VeldarAttachments.runtime(singleplayer.getConnection().getServerPlayer()).pressesAccepted());
	}

	private static DispatchReport lastReport(TestSingleplayerContext singleplayer) {
		DispatchReport report = singleplayer.getServer().computeOnServer(server ->
			VeldarAttachments.runtime(singleplayer.getConnection().getServerPlayer()).lastReport());
		check(report != null, "a press was dispatched");
		return report;
	}

	// The stack as the item argument of a command, id[component=value,...,!removed], from its component patch
	private static String itemArgument(MinecraftServer server, ItemStack stack) {
		DynamicOps<Tag> ops = server.registryAccess().createSerializationContext(NbtOps.INSTANCE);
		CompoundTag patch = (CompoundTag) DataComponentPatch.CODEC.encodeStart(ops, stack.getComponentsPatch()).getOrThrow();
		List<String> parts = new ArrayList<>();
		for (String key : patch.keySet()) parts.add(key.startsWith("!") ? key : key + "=" + patch.get(key));
		return BuiltInRegistries.ITEM.getKey(stack.getItem()) + "[" + String.join(",", parts) + "]";
	}

	// Where the HUD puts its n-th icon on the current window, by the design numbers (row 0 is the hotbar's item line)
	private static String hudAt(Minecraft mc, int index, int row) {
		return (mc.getWindow().getGuiScaledWidth() / 2 + 124 + 18 * index) + "," + (mc.getWindow().getGuiScaledHeight() - 19 - 18 * row);
	}

	// Positions of the items the armor HUD draws, extracted off-frame as the HUD pass would
	private static List<String> hudIcons(Minecraft mc) {
		GuiRenderState state = new GuiRenderState();
		ArmorCooldownHud.extract(new GuiGraphicsExtractor(mc, state, 0, 0), DeltaTracker.ONE);
		List<String> out = new ArrayList<>();
		state.forEachItem(item -> out.add(item.x() + "," + item.y()));
		return out;
	}

	// Positions of every item the whole HUD pass draws right of the hotbar (centre + 91 on), by x, extracted off-frame
	private static List<String> hudRightOfHotbar(Minecraft mc) {
		GuiRenderState state = new GuiRenderState();
		mc.gui.hud.extractRenderState(new GuiGraphicsExtractor(mc, state, 0, 0), DeltaTracker.ONE);
		int right = mc.getWindow().getGuiScaledWidth() / 2 + 91;
		List<String> out = new ArrayList<>();
		state.forEachItem(item -> {
			if (item.x() >= right) out.add(item.x() + "," + item.y());
		});
		return out.stream().sorted(Comparator.comparingInt(VeldarClientGameTest::spotX)).toList();
	}

	private static int spotX(String spot) {
		return Integer.parseInt(spot.substring(0, spot.indexOf(',')));
	}

	private static List<String> spots(List<ArmorCooldownHud.Icon> icons) {
		return icons.stream().map(icon -> icon.x() + "," + icon.y()).toList();
	}

	private static List<ItemStack> fourPieces() {
		return List.of(new ItemStack(Items.IRON_HELMET), new ItemStack(Items.IRON_CHESTPLATE), new ItemStack(Items.IRON_LEGGINGS),
			new ItemStack(Items.IRON_BOOTS));
	}

	// Cooldown sweeps among the armor HUD's draws
	private static int hudSweeps(Minecraft mc) {
		GuiRenderState state = new GuiRenderState();
		ArmorCooldownHud.extract(new GuiGraphicsExtractor(mc, state, 0, 0), DeltaTracker.ONE);
		int[] sweeps = {0};
		state.forEachElement(element -> {
			if (element instanceof ColoredRectangleRenderState rect && rect.col1() == COOLDOWN_FILL) sweeps[0]++;
		}, GuiRenderState.TraverseRange.ALL);
		return sweeps[0];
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

	/**
	 * 0.2.7: the death obelisk as the player sees it, through the real client. The Железное Сердце is taken off the chest first (a
	 * worn one only puts the player on the Набат edge), a lethal hit kills him, the death screen's own request respawns him, and
	 * the new life has «Компас к обелиску» and no chat line (the old coordinates line is gone). The obelisk stands where he died, carved with
	 * his name and the cause of death on its faces; the shots are by day (noon) and by night (time 18000, the letters glow), the
	 * third is its view opened by the plain use key (the owner sneaking restores everything). The restore by the same
	 * key held with Shift is checked at the end: his things are back in their slots, the compass is gone, the obelisk with it.
	 */
	private static void obelisk(ClientGameTestContext context, TestSingleplayerContext singleplayer) {
		UUID who = singleplayer.getServer().computeOnServer(server -> singleplayer.getConnection().getServerPlayer().getUUID());
		BlockPos feet = singleplayer.getServer().computeOnServer(server -> {
			ServerPlayer player = singleplayer.getConnection().getServerPlayer();
			return BlockPos.containing(player.getX() + 34.0, player.getY(), player.getZ() + 6.0);
		});
		Map<Integer, ItemStack> carried = singleplayer.getServer().computeOnServer(server -> {
			ServerPlayer player = singleplayer.getConnection().getServerPlayer();
			player.setGameMode(GameType.SURVIVAL);
			CooldownService.resetAll(player);
			CombatClock.clear(player);
			// The Железное Сердце off the chest into a free slot: it goes into the obelisk with everything else
			ItemStack chest = player.getItemBySlot(EquipmentSlot.CHEST);
			if (!chest.isEmpty()) {
				player.setItemSlot(EquipmentSlot.CHEST, ItemStack.EMPTY);
				player.getInventory().setItem(player.getInventory().getFreeSlot(), chest);
			}
			ManaService.fill(player);
			player.setHealth(player.getMaxHealth());
			player.experienceLevel = 12;
			player.teleportTo(feet.getX() + 0.5, feet.getY(), feet.getZ() + 0.5);
			server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "time set 6000");
			server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "weather clear");
			Map<Integer, ItemStack> saved = new LinkedHashMap<>();
			for (int slot = 0; slot < player.getInventory().getContainerSize(); slot++) {
				if (!player.getInventory().getItem(slot).isEmpty()) saved.put(slot, player.getInventory().getItem(slot).copy());
			}
			return saved;
		});
		singleplayer.getConnection().waitForChunksRender();
		context.waitFor(mc -> mc.player.blockPosition().equals(feet), 40);
		check(carried.size() >= 10, "he carries the masters and the rest: " + carried.size());

		// The lethal hit: nothing saves him now, and the obelisk is made in the same tick
		singleplayer.getServer().runOnServer(server -> {
			ServerPlayer player = singleplayer.getConnection().getServerPlayer();
			player.hurtServer(player.level(), player.level().damageSources().generic(), 1000.0F);
		});
		context.waitFor(mc -> mc.gui.screen() instanceof DeathScreen, 60);
		record Made(long id, BlockPos lower, String name, String cause, int stacks, int xp, boolean pvp) {
		}
		Made made = singleplayer.getServer().computeOnServer(server -> {
			List<Grave> graves = List.copyOf(GravesApi.getGravesOf(who));
			if (graves.size() != 1) return null;
			Grave grave = graves.get(0);
			return new Made(grave.getId(), grave.getLocation().blockPos(), grave.getOwnerName(), grave.getDeathCause().getString(), grave.stackCount(), grave.getXp(), grave.isKillerPlayer());
		});
		check(made != null, "one obelisk of the player after the death");
		check(made.lower().equals(feet) && made.stacks() == carried.size() && made.xp() == 84 && !made.pvp(),
			"the obelisk stands where he died with all he carried and 12 levels of XP: " + made);
		BlockPos lower = made.lower();
		context.waitFor(mc -> mc.level.getBlockState(lower).is(GravesRegistry.GRAVE_BLOCK) && mc.level.getBlockEntity(lower) instanceof GraveBlockEntity entity
			&& entity.getOwnerName().equals(made.name()), 40);
		context.takeScreenshot("obelisk_death_screen");

		// The death screen's own request: the new life
		OVERLAY.clear();
		CHAT.clear();
		context.runOnClient(mc -> mc.player.respawn());
		context.waitFor(mc -> mc.gui.screen() == null && mc.player.isAlive() && mc.player.getHealth() > 0.0F, 80);
		context.waitFor(mc -> mc.player.getInventory().getItem(0).is(Items.COMPASS), 40);
		check(CHAT.stream().noneMatch(line -> line.contains("обелиск")), "the respawn says nothing about the obelisk in chat: " + CHAT);
		ItemStack compass = context.computeOnClient(mc -> mc.player.getInventory().getItem(0).copy());
		LodestoneTracker pointer = compass.get(DataComponents.LODESTONE_TRACKER);
		check(pointer != null && pointer.target().equals(Optional.of(GlobalPos.of(Level.OVERWORLD, lower))) && !pointer.tracked(), "the compass points at the obelisk: " + pointer);
		check(compass.getHoverName().getString().equals("Компас к обелиску"), "its name: " + compass.getHoverName().getString());
		check(context.computeOnClient(mc -> mc.player.getInventory().getNonEquipmentItems().stream().filter(stack -> !stack.isEmpty()).count()) == 1L, "and he carries nothing else");

		// By day, two and a half blocks from the south face, looking at the letters
		Vec3 camera = new Vec3(lower.getX() + 0.5, lower.getY(), lower.getZ() + 2.9);
		singleplayer.getServer().runOnServer(server -> {
			ServerPlayer player = singleplayer.getConnection().getServerPlayer();
			player.teleportTo(camera.x, camera.y, camera.z);
			ManaService.fill(player);
		});
		context.waitFor(mc -> mc.player.position().distanceTo(camera) < 0.5, 40);
		selectHotbar(context, 8);
		// A little under the letters, so that the crosshair is not on them and the whole obelisk is in the picture
		Vec3 letters = new Vec3(lower.getX() + 0.5, lower.getY() + 0.6, lower.getZ() + 0.375);
		context.runOnClient(mc -> {
			mc.options.setCameraType(CameraType.FIRST_PERSON);
			mc.gui.hud.getChat().clearMessages(false);
			mc.gui.hud.setOverlayMessage(Component.empty(), false);
			// The toasts of the advancements the earlier scenes earned would cover the corner of the shots
			mc.gui.toastManager().clear();
			mc.player.lookAt(EntityAnchorArgument.Anchor.EYES, letters);
		});
		singleplayer.getConnection().waitForChunksRender();
		context.waitTicks(10);
		BlockHitResult aimed = context.computeOnClient(mc -> mc.hitResult instanceof BlockHitResult block ? block : null);
		check(aimed != null && aimed.getBlockPos().equals(lower), "the crosshair is on the obelisk's lower half: " + (aimed == null ? null : aimed.getBlockPos()));
		String carved = context.computeOnClient(mc -> {
			GraveBlockEntity entity = (GraveBlockEntity) mc.level.getBlockEntity(lower);
			return entity.getOwnerName() + " | " + entity.getDeathCause().getString() + " | " + entity.getGraveState();
		});
		check(carved.startsWith(made.name() + " | ") && carved.endsWith(" | FRESH") && !carved.contains("veldar"), "the client holds the name, the cause and the state: " + carved);
		context.runOnClient(mc -> mc.particleEngine.clearParticles());
		context.takeScreenshot("obelisk_day");

		// By night: the same view at time 18000; the letters glow
		singleplayer.getServer().runOnServer(server -> server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "time set 18000"));
		context.waitTicks(15);
		context.runOnClient(mc -> mc.gui.toastManager().clear());
		context.takeScreenshot("obelisk_night");

		// Its view, opened by the plain use key (the owner sneaking restores everything instead)
		context.getInput().pressKey(options -> options.keyUse);
		context.waitFor(mc -> mc.gui.screen() instanceof ContainerScreen, 40);
		context.waitTicks(5);
		String title = context.computeOnClient(mc -> mc.gui.screen().getTitle().getString());
		check(title.equals("Обелиск: " + made.name()), "the view's title: " + title);
		long shown = context.computeOnClient(mc -> {
			ContainerScreen screen = (ContainerScreen) mc.gui.screen();
			long n = 0;
			for (int i = 0; i < 54; i++) if (screen.getMenu().getSlot(i).hasItem()) n++;
			return n;
		});
		check(shown == carried.size(), "every stack is in the view: " + shown + " of " + carried.size());
		context.runOnClient(mc -> mc.gui.toastManager().clear());
		context.waitTicks(2);
		context.takeScreenshot("obelisk_view");
		context.runOnClient(mc -> mc.player.closeContainer());
		context.waitFor(mc -> mc.gui.screen() == null, 20);
		check(singleplayer.getServer().computeOnServer(server -> GravesApi.getGraveById(made.id()).isPresent()), "looking takes nothing: the obelisk stands");

		// The owner sneaking: everything back in its own slot (the compass first away), the obelisk gone
		context.waitTicks(5);
		context.getInput().holdKey(options -> options.keyShift);
		context.waitTicks(3);
		context.getInput().pressKey(options -> options.keyUse);
		context.waitFor(mc -> !mc.level.getBlockState(lower).is(GravesRegistry.GRAVE_BLOCK), 40);
		String restored = singleplayer.getServer().computeOnServer(server -> {
			ServerPlayer player = singleplayer.getConnection().getServerPlayer();
			if (GravesApi.getGraveById(made.id()).isPresent()) return "the obelisk still stands";
			for (Map.Entry<Integer, ItemStack> entry : carried.entrySet()) {
				if (!ItemStack.matches(player.getInventory().getItem(entry.getKey()), entry.getValue())) {
					return "slot " + entry.getKey() + " holds " + player.getInventory().getItem(entry.getKey()) + " instead of " + entry.getValue();
				}
			}
			for (int slot = 0; slot < player.getInventory().getContainerSize(); slot++) {
				if (ObeliskDeath.isCompass(player.getInventory().getItem(slot))) return "the compass is still there";
			}
			return player.totalExperience >= 84 ? "" : "XP " + player.totalExperience;
		});
		check(restored.isEmpty(), "the owner's sneaking use put everything back: " + restored);
		context.getInput().releaseKey(options -> options.keyShift);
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

	// The chat's rows as drawn (every message wrapped to the chat's width), read from its private list
	private static int chatRows(ChatComponent chat) {
		try {
			Field field = ChatComponent.class.getDeclaredField("trimmedMessages");
			field.setAccessible(true);
			return ((List<?>) field.get(chat)).size();
		} catch (ReflectiveOperationException e) {
			throw new AssertionError("no field trimmedMessages", e);
		}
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

	// The cues the server told the player (CueLog): a sound is the notice since 27.10, so the test reads the server's record
	private static void forgetCues(TestSingleplayerContext singleplayer) {
		singleplayer.getServer().runOnServer(server -> CueLog.heard(singleplayer.getConnection().getServerPlayer()));
	}

	private static List<Cue> cuesHeard(TestSingleplayerContext singleplayer) {
		return singleplayer.getServer().computeOnServer(server -> CueLog.global().of(singleplayer.getConnection().getServerPlayer()));
	}

	private static void waitForCue(ClientGameTestContext context, TestSingleplayerContext singleplayer, Cue cue, int ticks) {
		for (int i = 0; i < ticks; i++) {
			if (cuesHeard(singleplayer).contains(cue)) return;
			context.waitTicks(1);
		}
		check(cuesHeard(singleplayer).contains(cue), "the server never told " + cue + ", it told " + cuesHeard(singleplayer));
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
