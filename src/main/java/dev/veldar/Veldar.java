package dev.veldar;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.loader.api.FabricLoader;

import net.minecraft.resources.Identifier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import dev.veldar.sensitive.SensitiveKind;
import dev.veldar.sensitive.SensitiveSpawning;
import dev.veldar.sensitive.EtherReturn;
import dev.veldar.access.Reconciler;
import dev.veldar.access.StrangerGuard;
import dev.veldar.channel.ChannelService;
import dev.veldar.channel.HearthPath;
import dev.veldar.chase.Adder;
import dev.veldar.chase.Atonement;
import dev.veldar.chase.Chase;
import dev.veldar.block.BlockBreaker;
import dev.veldar.block.PlacedBlocks;
import dev.veldar.combat.Bulwark;
import dev.veldar.combat.CombatClock;
import dev.veldar.combat.CombatEvents;
import dev.veldar.combat.HeavyHit;
import dev.veldar.combat.MaceCap;
import dev.veldar.command.VeldarCommands;
import dev.veldar.cooldown.CooldownService;
import dev.veldar.crafting.CraftingStations;
import dev.veldar.crystal.CrystalKind;
import dev.veldar.crystal.CrystalLoot;
import dev.veldar.crystal.CrystalWorldgen;
import dev.veldar.crucible.CrucibleBlockEntities;
import dev.veldar.crucible.CrucibleService;
import dev.veldar.data.VeldarAttachments;
import dev.veldar.drought.Drought;
import dev.veldar.drought.Census;
import dev.veldar.drought.Thirst;
import dev.veldar.grave.ObeliskService;
import dev.veldar.hearth.HearthService;
import dev.veldar.item.VeldarBlocks;
import dev.veldar.item.VeldarComponents;
import dev.veldar.item.VeldarCreativeTab;
import dev.veldar.item.VeldarItems;
import dev.veldar.izbornik.GuardSign;
import dev.veldar.izbornik.Izbornik;
import dev.veldar.izbornik.Knowledge;
import dev.veldar.mana.ManaService;
import dev.veldar.outpost.OutpostStructure;
import dev.veldar.shrine.ShrineTrials;
import dev.veldar.shrine.ShrineStructure;
import dev.veldar.master.MasterService;
import dev.veldar.master.Masters;
import dev.veldar.memory.MemoryHooks;
import dev.veldar.net.VeldarNetworking;
import dev.veldar.fx.Mote;
import dev.veldar.power.Ambience;
import dev.veldar.net.VersionCheck;
import dev.veldar.petrel.BeatenPath;
import dev.veldar.petrel.Waymarks;
import dev.veldar.patrol.NightWatch;
import dev.veldar.patrol.Patrol;
import dev.veldar.patrol.Wicket;
import dev.veldar.power.LoadoutService;
import dev.veldar.power.table.PowerTableLoader;
import dev.veldar.protect.Protection;
import dev.veldar.rite.RiteService;
import dev.veldar.rite.crucible.CrucibleRiteService;
import dev.veldar.ritual.RitualLoader;
import dev.veldar.rescue.DeathSaves;
import dev.veldar.rescue.LodgeDebt;
import dev.veldar.rescue.Tocsin;
import dev.veldar.rescue.Surety;
import dev.veldar.grave.Candle;
import dev.veldar.rumble.Earthworks;
import dev.veldar.rumble.Contour;
import dev.veldar.rumble.Radunitsa;
import dev.veldar.rumble.Trench;
import dev.veldar.rumble.WideDig;
import dev.veldar.scheduler.VeldarScheduler;
import dev.veldar.serpent.Bindweed;
import dev.veldar.serpent.VeinHeart;
import dev.veldar.serpent.VeinWindow;
import dev.veldar.serpent.Tunnel;
import dev.veldar.sign.SignService;
import dev.veldar.starfall.CatchFall;
import dev.veldar.starfall.Leap;
import dev.veldar.starfall.StarRoad;
import dev.veldar.channel.Flare;
import dev.veldar.trail.TrailMemory;
import dev.veldar.upgrade.UpgradeLoader;
import dev.veldar.windfall.Berserk;
import dev.veldar.windfall.OnceHuman;
import dev.veldar.windfall.Smoke;

public class Veldar implements ModInitializer {
	public static final String MOD_ID = "veldar";
	public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

	@Override
	public void onInitialize() {
		Ambience.registerSounds();
		Mote.register();
		VeldarComponents.init();
		VeldarBlocks.init();
		VeldarItems.init();
		CrystalKind.init();
		CrystalWorldgen.init();
		OutpostStructure.init();
		CrystalLoot.init();
		CrucibleBlockEntities.init();
		CraftingStations.init();
		Knowledge.init();
		Izbornik.init();
		GuardSign.init();
		// The table holds the registered items
		Masters.bootstrap();
		VeldarCreativeTab.init();
		Protection.init();
		VeldarAttachments.init();
		SensitiveKind.register();
		dev.veldar.ward.Ward.init();
		dev.veldar.accessory.Accessories.init();
		SensitiveSpawning.register();
		EtherReturn.register();
		// Payload types before any receiver, then the version handshake on them
		VeldarNetworking.init();
		VersionCheck.init();
		// JOIN: names and the registry view first, then the sweep (listeners run in registration order)
		MasterService.init();
		VeldarScheduler.init();
		Reconciler.init();
		StrangerGuard.init();
		// The combat clock and its router of the damage and kill events (a stranger's swing is cancelled by StrangerGuard on
		// the attack callback, before any damage event exists)
		CombatClock.init();
		CombatEvents.init();
		// The damage chain behind the M3 mixin (LivingEntityMixin) and the first hook on it, the mace ceiling
		MaceCap.init();
		// The heavy-hit rider of the Железное Сердце on the same chain; the death node (ALLOW_DEATH) with the Набат edge as
		// its first saver; «Долг Ложа». Tocsin before LodgeDebt: a login that finds an edge lays the debt before it is restored
		HeavyHit.init();
		Bulwark.init();
		DeathSaves.init();
		Tocsin.init();
		Surety.init();
		LodgeDebt.init();
		// Сухота of the Суховей sword (stacks, cut and slowdown through the same damage chain, ash), Берсерк of the Бурелом axe
		// (the rage: attack speed, the bonus and the price through the same chain)
		Drought.init();
		Thirst.init();
		Census.init();
		Berserk.init();
		Smoke.init();
		OnceHuman.init();
		// The short marks of the powers (server memory, drawn every 10 ticks) and the first power that places them: the
		// Подхват of the Звездопад boots (painless fall, ring, Падучие, bounce)
		TrailMemory.init();
		CatchFall.init();
		Leap.init();
		StarRoad.init();
		// The Торная дорога of the Буревестник leggings: the memory of the walked cells (RouteData), the speed on them
		BeatenPath.init();
		Waymarks.init();
		// The channel, and the first power that uses it: К огню of the Путеводная Звезда (before the Ether's own leave
		// listener, so a refund at leaving is made while its state is still there)
		ChannelService.init();
		HearthPath.init();
		Flare.init();
		// Гон of the Змееуст bow (the След on a mob, the bonus on the damage chain, the tag the bow puts on its arrow), and the
		// helmet of the Ночница: Обход (the first real effect of an ACTIVE power, its marks go to the viewers' clients) and the
		// Право караула (a guard lets a friend sleep with monsters near)
		Chase.init();
		Adder.init();
		Atonement.init();
		Patrol.init();
		NightWatch.init();
		Wicket.init();
		// The block node, the ring of placed blocks behind its mixin (BlockItemMixin), and the powers that break blocks through
		// the node: the Сердце жилы of the Полоз pickaxe, the 3x3 digging and the Ров of the Гул Земли shovel
		BlockBreaker.init();
		PlacedBlocks.init();
		VeinHeart.init();
		Bindweed.init();
		VeinWindow.init();
		Tunnel.init();
		WideDig.init();
		Trench.init();
		dev.veldar.rumble.Obkop.init();
		Earthworks.init();
		Contour.init();
		Radunitsa.init();
		// The memory of the ten masters: the game events that count (buffered, written every 30 s, on a slot change and on leaving)
		MemoryHooks.init();
		// JOIN and respawn: the sweep above first, then the cooldown resync and the stale loadout
		CooldownService.init();
		// The power files: one reload listener, the sync to clients on join and after /reload
		PowerTableLoader.register();
		UpgradeLoader.register();
		RitualLoader.register();
		LoadoutService.init();
		// The Ether: after the join sweep and the loadout's listeners, since the login looks at the loadout
		ManaService.init();
		// The death obelisk's glue (0.2.7): its drain after the Ether's own accrual, the void move, the guards, the seams
		ObeliskService.init();
		Candle.init();
		dev.veldar.recall.Recall.init();
		// The signs row's server side (what hangs on the player, told to his own client) and the Ether rites: the first one, in
		// the «кострище» (a click on a campfire, the hold, the light pillar)
		SignService.init();
		ShrineTrials.init();
		ShrineStructure.init();
		RiteService.init();
		// The Hearth's break gate (its own phase ahead of the default one) and the drop of its item
		HearthService.init();
		CrucibleService.init();
		CrucibleRiteService.init();
		// Last: the argument types, the tree (with the dev helper in a development environment) and the admin watch
		VeldarCommands.init();
		LOGGER.info("Veldar {} loaded", version());
	}

	public static Identifier id(String path) {
		return Identifier.fromNamespaceAndPath(MOD_ID, path);
	}

	// Version of the mod as written in fabric.mod.json (from gradle.properties)
	public static String version() {
		return FabricLoader.getInstance().getModContainer(MOD_ID)
			.map(c -> c.getMetadata().getVersion().getFriendlyString())
			.orElse("?");
	}
}
