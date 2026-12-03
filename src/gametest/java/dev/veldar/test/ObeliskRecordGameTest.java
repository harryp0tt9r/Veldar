package dev.veldar.test;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;

import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.network.protocol.game.ServerboundClientCommandPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.LodestoneTracker;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.gametest.v1.GameTest;

import eu.pb4.graves.GravesApi;
import eu.pb4.graves.grave.Grave;
import eu.pb4.graves.grave.GraveManager;
import eu.pb4.graves.grave.PositionedItemStack;
import eu.pb4.graves.menu.GraveMenu;

import dev.veldar.Veldar;
import dev.veldar.access.AccessResult;
import dev.veldar.access.AccessService;
import dev.veldar.access.Reconciler;
import dev.veldar.access.StrangerGuard;
import dev.veldar.artifact.ArtifactData;
import dev.veldar.artifact.Artifacts;
import dev.veldar.data.EdgeState;
import dev.veldar.data.MasterEntry;
import dev.veldar.data.MasterRegistry;
import dev.veldar.data.VeldarAttachments;
import dev.veldar.grave.ObeliskDeath;
import dev.veldar.mana.ManaRules;
import dev.veldar.mana.ManaService;
import dev.veldar.master.MasterService;
import dev.veldar.master.Masters;
import dev.veldar.rescue.DebtDamage;

/**
 * The death record of the obelisk and what goes with it (0.2.7 run 2): the death compass and the owner's coordinates, the PvP
 * flag set when the record is made (a debt death takes it from the Набат edge), the lines of the log, and the masters inside (their
 * data survives, nothing flags them, a stranger who takes one is refused, a reissue makes any stack of the old instance a twin, and
 * the reserve after the respawn leaves out the masters in the obelisk and rises when one is taken back).
 */
public class ObeliskRecordGameTest {
	private static final String PREFIX = "[Наследие] ";
	private static final Identifier WINDFALL = Veldar.id("windfall");

	private static BlockHitResult hit(BlockPos pos) {
		return new BlockHitResult(Vec3.atCenterOf(pos), net.minecraft.core.Direction.UP, pos, false);
	}

	private static InteractionResult useSeam(ServerPlayer player, BlockPos pos) {
		return UseBlockCallback.EVENT.invoker().interact(player, player.level(), InteractionHand.MAIN_HAND, hit(pos));
	}

	/** The text lines (chat and action bar alike) the player has been sent since the last call. */
	private static List<String> chat(TestUtil.Connected c) {
		return TestUtil.Connected.only(c.sent(), ClientboundSystemChatPacket.class).stream()
			.map(packet -> packet.content().getString()).toList();
	}

	private static List<ItemStack> compasses(ServerPlayer p) {
		List<ItemStack> out = new ArrayList<>();
		for (int i = 0; i < p.getInventory().getContainerSize(); i++) {
			if (ObeliskDeath.isCompass(p.getInventory().getItem(i))) out.add(p.getInventory().getItem(i));
		}
		return out;
	}

	/** The client's own request after the death screen: the listener swaps its player, and the new one still has to report the world loaded. */
	private static ServerPlayer respawn(ServerPlayer dead) {
		dead.connection.handleClientCommand(new ServerboundClientCommandPacket(ServerboundClientCommandPacket.Action.PERFORM_RESPAWN));
		ServerPlayer fresh = dead.connection.player;
		fresh.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
		return fresh;
	}

	private static void leave(MinecraftServer server, ServerPlayer last) {
		ObeliskTestUtil.dispose(server, last);
		server.getPlayerList().remove(last);
	}

	// ----- The compass, and no line

	/**
	 * After the respawn the owner has «Компас к обелиску»: a vanilla compass that points at the obelisk (not tracked, no lodestone
	 * stands there); no chat line of any kind goes to anyone (the owner is not told the coordinates, the compass is the pointer). A second death does not take the first compass
	 * into its obelisk (nothing lies on the ground), and gives a new compass that points at the new obelisk.
	 */
	@GameTest
	public void theCompassLeadsTheOwnerAndNobodyGetsAChatLine(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		TestUtil.Connected c = ObeliskTestUtil.survivor(helper, 3.5, 1, 3.5);
		TestUtil.Connected bystander = TestUtil.connect(helper);
		ServerPlayer last = c.player();
		try {
			ServerPlayer p = c.player();
			ObeliskTestUtil.load(p);
			ObeliskTestUtil.die(p);
			Grave first = ObeliskTestUtil.only(helper, p);
			BlockPos at = first.getLocation().blockPos();
			c.sent();
			bystander.sent();
			ServerPlayer fresh = respawn(p);
			last = fresh;
			helper.assertValueEqual(chat(c), List.of(), Component.literal("the owner gets no line after the respawn"));
			helper.assertValueEqual(chat(bystander), List.of(), Component.literal("nor does anybody else"));
			List<ItemStack> given = compasses(fresh);
			helper.assertValueEqual(given.size(), 1, Component.literal("one compass"));
			ItemStack compass = given.get(0);
			helper.assertTrue(compass.is(Items.COMPASS), "a vanilla compass");
			LodestoneTracker tracker = compass.get(DataComponents.LODESTONE_TRACKER);
			helper.assertTrue(tracker != null, "with a pointer");
			helper.assertValueEqual(tracker.target(), Optional.of(GlobalPos.of(Level.OVERWORLD, at)), Component.literal("at the obelisk"));
			helper.assertFalse(tracker.tracked(), "not tracked: no lodestone stands there");
			helper.assertValueEqual(compass.getHoverName().getString(), "Компас к обелиску", Component.literal("its name"));

			// A second death: the old compass stays out of the new obelisk, and the new one points at the new obelisk
			Vec3 spot = helper.absoluteVec(new Vec3(5.5, 1, 5.5));
			fresh.snapTo(spot.x, spot.y, spot.z);
			fresh.getInventory().setItem(7, ObeliskTestUtil.stack(Items.EMERALD, 2));
			ObeliskTestUtil.die(fresh);
			helper.assertFalse(fresh.isAlive(), "the second death happened");
			List<Grave> graves = List.copyOf(GravesApi.getGravesOf(fresh.getUUID()));
			helper.assertValueEqual(graves.size(), 2, Component.literal("two obelisks now"));
			Grave second = graves.get(0) == first || graves.get(0).getId() == first.getId() ? graves.get(1) : graves.get(0);
			helper.assertValueEqual(ObeliskTestUtil.counts(second).get(Items.EMERALD), 2, Component.literal("the new obelisk holds what he carried"));
			helper.assertFalse(ObeliskTestUtil.counts(second).containsKey(Items.COMPASS), "and no compass");
			helper.assertValueEqual(ObeliskTestUtil.onGround(helper), 0, Component.literal("nothing lies on the ground"));
			helper.assertTrue(ObeliskTestUtil.bare(fresh), "he is bare");
			c.sent();
			ServerPlayer again = respawn(fresh);
			last = again;
			helper.assertValueEqual(chat(c), List.of(), Component.literal("the second respawn is silent too"));
			List<ItemStack> next = compasses(again);
			helper.assertValueEqual(next.size(), 1, Component.literal("one compass again"));
			helper.assertValueEqual(next.get(0).get(DataComponents.LODESTONE_TRACKER).target(),
				Optional.of(GlobalPos.of(Level.OVERWORLD, second.getLocation().blockPos())), Component.literal("a new one, at the new obelisk"));
			helper.assertTrue(first.hasBlocks(helper.getLevel()) && second.hasBlocks(helper.getLevel()), "both obelisks stand");
		} finally {
			leave(server, last);
			bystander.leave();
		}
		helper.succeed();
	}

	/** A death with nothing but the compass makes no obelisk that stays: the compass is no loot. */
	@GameTest
	public void aCompassAloneMakesNoObelisk(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		TestUtil.Connected c = ObeliskTestUtil.survivor(helper, 3.5, 1, 3.5);
		ServerPlayer last = c.player();
		try (LogCapture log = new LogCapture()) {
			ServerPlayer p = c.player();
			ObeliskTestUtil.load(p);
			ObeliskTestUtil.die(p);
			Grave first = ObeliskTestUtil.only(helper, p);
			ServerPlayer fresh = respawn(p);
			last = fresh;
			helper.assertValueEqual(compasses(fresh).size(), 1, Component.literal("the compass"));
			Vec3 spot = helper.absoluteVec(new Vec3(5.5, 1, 5.5));
			fresh.snapTo(spot.x, spot.y, spot.z);
			ObeliskTestUtil.die(fresh);
			helper.assertFalse(fresh.isAlive(), "he died");
			helper.assertValueEqual(GravesApi.getGravesOf(fresh.getUUID()).size(), 1, Component.literal("only the first obelisk stands: the compass made no second"));
			helper.assertValueEqual(ObeliskTestUtil.onGround(helper), 0, Component.literal("and the compass did not drop"));
			helper.assertTrue(log.with(fresh.getPlainTextName() + " умер, имея лишь компас к обелиску " + first.getId()).size() == 1, "the log tells it");
			// The compass went with the record: the respawn gives it again, still leading to the first obelisk, and says nothing
			c.sent();
			ServerPlayer again = respawn(fresh);
			last = again;
			helper.assertValueEqual(chat(c), List.of(), Component.literal("the re-issue sends no line"));
			List<ItemStack> given = compasses(again);
			helper.assertValueEqual(given.size(), 1, Component.literal("a compass again"));
			helper.assertValueEqual(given.get(0).get(DataComponents.LODESTONE_TRACKER).target(),
				Optional.of(GlobalPos.of(Level.OVERWORLD, first.getLocation().blockPos())), Component.literal("it leads to the first obelisk"));
			helper.assertTrue(first.hasBlocks(helper.getLevel()), "which still stands");
		} finally {
			leave(server, last);
		}
		helper.succeed();
	}

	/** The owner's restore takes the compass away first (its slot is one of the slots to be filled), the exact restore is untouched. */
	@GameTest
	public void theRestoreTakesTheCompassBack(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		TestUtil.Connected c = ObeliskTestUtil.survivor(helper, 3.5, 1, 3.5);
		ServerPlayer last = c.player();
		try {
			ServerPlayer p = c.player();
			ObeliskTestUtil.load(p);
			ObeliskTestUtil.die(p);
			Grave grave = ObeliskTestUtil.only(helper, p);
			ServerPlayer fresh = respawn(p);
			last = fresh;
			helper.assertValueEqual(compasses(fresh).size(), 1, Component.literal("the compass is in the first slot"));
			// A plain use only opens the view: the compass stays and nothing is restored
			helper.assertTrue(useSeam(fresh, grave.getLocation().blockPos()).consumesAction(), "the owner uses the obelisk");
			helper.assertValueEqual(compasses(fresh).size(), 1, Component.literal("a plain use leaves the compass"));
			fresh.closeContainer();
			fresh.setShiftKeyDown(true);
			helper.assertTrue(useSeam(fresh, grave.getLocation().blockPos()).consumesAction(), "the owner sneaking uses the obelisk");
			helper.assertValueEqual(compasses(fresh).size(), 0, Component.literal("the compass is gone"));
			helper.assertTrue(fresh.getInventory().getItem(0).is(Items.DIAMOND), "the diamonds are back in their own slot");
			helper.assertTrue(fresh.getItemBySlot(EquipmentSlot.HEAD).is(Items.IRON_HELMET), "and the helmet on his head");
		} finally {
			leave(server, last);
		}
		helper.succeed();
	}

	/**
	 * Fabric fires UseBlockCallback before the spectator check, and the module answers a spectator with a pass: the restore does not
	 * run for him, so his compass stays and the obelisk keeps what it holds.
	 */
	@GameTest
	public void aSpectatorOwnerKeepsTheCompass(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		TestUtil.Connected c = ObeliskTestUtil.survivor(helper, 3.5, 1, 3.5);
		ServerPlayer last = c.player();
		try {
			ServerPlayer p = c.player();
			ObeliskTestUtil.load(p);
			ObeliskTestUtil.die(p);
			Grave grave = ObeliskTestUtil.only(helper, p);
			ServerPlayer fresh = respawn(p);
			last = fresh;
			helper.assertValueEqual(compasses(fresh).size(), 1, Component.literal("the compass"));
			fresh.setShiftKeyDown(true);
			fresh.setGameMode(GameType.SPECTATOR);
			helper.assertFalse(useSeam(fresh, grave.getLocation().blockPos()).consumesAction(), "the module does not answer a spectator");
			helper.assertValueEqual(compasses(fresh).size(), 1, Component.literal("the compass is still on him"));
			helper.assertFalse(grave.isRemoved(), "the obelisk stands");
			helper.assertValueEqual(ObeliskTestUtil.counts(grave).get(Items.DIAMOND), 3, Component.literal("with everything inside"));
			fresh.setGameMode(GameType.SURVIVAL);
			helper.assertTrue(useSeam(fresh, grave.getLocation().blockPos()).consumesAction(), "as a survivor he restores");
			helper.assertValueEqual(compasses(fresh).size(), 0, Component.literal("and the compass goes"));
		} finally {
			leave(server, last);
		}
		helper.succeed();
	}

	// ----- The PvP flag

	/** The death of a fresh victim by this blow: the flag the record got. */
	private static boolean pvpFlag(GameTestHelper helper, Function<ServerPlayer, DamageSource> blow) {
		TestUtil.Connected c = ObeliskTestUtil.survivor(helper, 3.5, 1, 3.5);
		try {
			ServerPlayer p = c.player();
			ObeliskTestUtil.load(p);
			p.setHealth(1.0F);
			RescueScene.hit(p, blow.apply(p), 1000.0F);
			helper.assertFalse(p.isAlive(), "dead");
			return ObeliskTestUtil.only(helper, p).isKillerPlayer();
		} finally {
			c.leave();
		}
	}

	/** The flag is set at creation: a blow of another player sets it; a mob's, the world's and his own do not. */
	@GameTest
	public void aDeathByAPlayerSetsThePvpFlag(GameTestHelper helper) {
		ServerLevel level = helper.getLevel();
		TestUtil.Connected killer = TestUtil.connect(helper);
		Zombie zombie = EntityTypes.ZOMBIE.create(level, EntitySpawnReason.COMMAND);
		try {
			ServerPlayer k = killer.player();
			helper.assertTrue(pvpFlag(helper, p -> level.damageSources().playerAttack(k)), "a player's blow: PvP");
			helper.assertFalse(pvpFlag(helper, p -> level.damageSources().mobAttack(zombie)), "a zombie's blow: not PvP");
			helper.assertFalse(pvpFlag(helper, p -> level.damageSources().generic()), "the world's: not PvP");
			helper.assertFalse(pvpFlag(helper, p -> level.damageSources().playerAttack(p)), "his own blow on himself: not PvP");
			helper.assertFalse(pvpFlag(helper, p -> level.damageSources().fall()), "a fall: not PvP");
		} finally {
			killer.leave();
		}
		helper.succeed();
	}

	/**
	 * A death by the Lodge's debt has no entity behind it: the flag comes from the Набат edge, which is still on him when the debt is
	 * collected. An edge a player's blow made: PvP; an edge a mob's or the world's hit made: not.
	 */
	@GameTest
	public void aDebtDeathTakesTheFlagFromTheEdge(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (RescueScene s = new RescueScene(helper)) {
				ServerPlayer w = s.w();
				ObeliskTestUtil.optIn(w);
				ServerPlayer attacker = s.add(2.5, 4.5).player();
				w.setHealth(1.0F);
				RescueScene.hit(w, s.level.damageSources().playerAttack(attacker), 21.0F);
				EdgeState edge = w.getAttached(VeldarAttachments.EDGE);
				helper.assertTrue(w.isAlive() && edge != null && edge.pvp(), "on a PvP edge with a debt of 19");
				s.passes(400);
				helper.assertFalse(w.isAlive(), "dead at the term of the debt");
				helper.assertTrue(w.getLastDamageSource().is(DebtDamage.DEBT), "of the debt");
				Grave grave = ObeliskTestUtil.only(helper, w);
				helper.assertTrue(grave.isKillerPlayer(), "the edge was a player's blow: PvP");
				boolean master = false;
				for (PositionedItemStack entry : grave.getItems()) master |= !entry.isEmpty() && Artifacts.isMaster(entry.stack());
				helper.assertTrue(master, "and the worn Железное Сердце is inside");
			}
			try (RescueScene s = new RescueScene(helper)) {
				ServerPlayer w = s.w();
				ObeliskTestUtil.optIn(w);
				helper.assertTrue(s.lethal(1.0F, 21.0F) || w.isAlive(), "a hit of the world");
				EdgeState edge = w.getAttached(VeldarAttachments.EDGE);
				helper.assertTrue(w.isAlive() && edge != null && !edge.pvp(), "on an edge that is not PvP");
				s.passes(800);
				helper.assertFalse(w.isAlive(), "dead at the term of the debt");
				helper.assertFalse(ObeliskTestUtil.only(helper, w).isKillerPlayer(), "not PvP");
			}
			// A debt that fills the cap: the death comes at the next pass and the obelisk still reads the edge
			try (RescueScene s = new RescueScene(helper)) {
				ServerPlayer w = s.w();
				ObeliskTestUtil.optIn(w);
				ServerPlayer attacker = s.add(2.5, 4.5).player();
				w.setHealth(1.0F);
				RescueScene.hit(w, s.level.damageSources().playerAttack(attacker), 21.0F);
				RescueScene.hit(w, s.level.damageSources().generic(), 3.0F);
				s.pass();
				helper.assertFalse(w.isAlive(), "dead of the full debt");
				helper.assertTrue(ObeliskTestUtil.only(helper, w).isKillerPlayer(), "the edge was a player's blow: PvP");
			}
			try (RescueScene s = new RescueScene(helper)) {
				ServerPlayer w = s.w();
				ObeliskTestUtil.optIn(w);
				s.lethal(1.0F, 21.0F);
				RescueScene.hit(w, s.level.damageSources().generic(), 3.0F);
				s.pass();
				helper.assertFalse(w.isAlive(), "dead of the full debt");
				helper.assertFalse(ObeliskTestUtil.only(helper, w).isKillerPlayer(), "not PvP");
			}
		}, "iron_heart");
		helper.succeed();
	}

	// ----- The masters inside

	private static void takeAll(ServerPlayer who, AbstractContainerMenu menu) {
		for (int i = 0; i < 54; i++) {
			if (menu.getSlot(i).hasItem()) menu.clicked(i, 0, ContainerInput.QUICK_MOVE, who);
		}
	}

	private static ItemStack masterIn(Grave grave) {
		for (PositionedItemStack entry : grave.getItems()) {
			if (!entry.isEmpty() && Artifacts.isMaster(entry.stack())) return entry.stack();
		}
		return ItemStack.EMPTY;
	}

	/**
	 * A master item in an obelisk keeps its data (veldar:artifact, whole), whatever happens to it: no sweep flags it or changes the
	 * registry, a stranger who takes it out has it unchanged and is refused every use of it (the guard of 0.1.8), the owner is not.
	 */
	@GameTest
	public void aMasterInsideKeepsItsDataAndANeighbourTakingItIsRefused(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		TestUtil.withMasters(helper, () -> {
			TestUtil.Connected o = ObeliskTestUtil.survivor(helper, 3.5, 1, 3.5);
			TestUtil.Connected s = TestUtil.connect(helper, "Боря");
			try {
				s.player().setGameMode(GameType.SURVIVAL);
				ServerPlayer owner = o.player();
				ItemStack master = TestUtil.master(helper, "windfall", owner.nameAndId());
				ArtifactData before = Artifacts.data(master);
				owner.getInventory().setItem(2, master.copy());
				MasterRegistry registry = MasterRegistry.get(server);
				MasterEntry entryBefore = registry.entry(WINDFALL);
				ObeliskTestUtil.die(owner);
				Grave grave = ObeliskTestUtil.only(helper, owner);
				ItemStack inside = masterIn(grave);
				helper.assertTrue(ItemStack.isSameItemSameComponents(inside, master), "the stack inside is the stack that died");
				helper.assertValueEqual(Artifacts.data(inside), before, Component.literal("veldar:artifact is whole"));

				// The sweep of the two players of this test, read through the log: AdminChannel.recent() is capped at 64 lines, so a full
				// buffer would hide a report, and sweepAll would meet the players of other tests
				try (LogCapture log = new LogCapture()) {
					Reconciler.sweep(server, List.of(owner, s.player()));
					helper.assertValueEqual(registry.entry(WINDFALL), entryBefore, Component.literal("the sweep left the registry as it was"));
					helper.assertTrue(log.with("Бурелом").isEmpty(), "and flagged nothing: " + log.with("Бурелом"));
				}
				helper.assertValueEqual(AccessService.check(owner.getUUID(), inside, registry), AccessResult.GRANTED, Component.literal("the owner may use it"));

				// A stranger takes it
				ServerPlayer who = s.player();
				helper.assertTrue(useSeam(who, grave.getLocation().blockPos()).consumesAction() && who.containerMenu instanceof GraveMenu, "he opens the obelisk");
				takeAll(who, who.containerMenu);
				ItemStack taken = ItemStack.EMPTY;
				for (int i = 0; i < who.getInventory().getContainerSize(); i++) {
					if (Artifacts.isMaster(who.getInventory().getItem(i))) taken = who.getInventory().getItem(i);
				}
				helper.assertTrue(ItemStack.isSameItemSameComponents(taken, master), "he has the stack, unchanged");
				helper.assertValueEqual(AccessService.canUse(who, taken), AccessResult.DENIED, Component.literal("it does not answer to him"));
				helper.assertValueEqual(StrangerGuard.refuseHeld(who, taken), InteractionResult.FAIL, Component.literal("every use of it is refused"));
				helper.assertValueEqual(AccessService.canUse(owner, taken), AccessResult.GRANTED, Component.literal("it still answers to its owner"));
				Reconciler.sweepAll(server);
				helper.assertValueEqual(registry.entry(WINDFALL).owner().map(g -> g.id()), Optional.of(owner.getUUID()),
					Component.literal("the sweep left the owner as he was"));

				// The same read can fail: a genuine instance carried twice is reported by the very same sweep
				for (int i = 0; i < who.getInventory().getContainerSize(); i++) {
					if (Artifacts.isMaster(who.getInventory().getItem(i))) who.getInventory().setItem(i, ItemStack.EMPTY);
				}
				who.getInventory().setItem(0, master.copy());
				who.getInventory().setItem(1, master.copy());
				try (LogCapture log = new LogCapture()) {
					Reconciler.sweep(server, List.of(owner, who));
					helper.assertTrue(log.with("Бурелом").stream().anyMatch(line -> line.contains("раздвоилась")), "a clone is reported: " + log.with("Бурелом"));
				}
				who.getInventory().setItem(0, ItemStack.EMPTY);
				who.getInventory().setItem(1, ItemStack.EMPTY);
			} finally {
				o.leave();
				s.leave();
			}
		}, "windfall");
		helper.succeed();
	}

	/**
	 * An admin's reissue (/veldar give ... reissue) makes the old instance a twin wherever it lies: the stack a player carries and
	 * the one in an obelisk; the new stack is the genuine one.
	 */
	@GameTest
	public void aReissueTurnsAStackInAnObeliskIntoATwin(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		TestUtil.withMasters(helper, () -> {
			TestUtil.Connected o = ObeliskTestUtil.survivor(helper, 3.5, 1, 3.5);
			TestUtil.Connected carrier = TestUtil.connect(helper);
			try {
				ServerPlayer owner = o.player();
				ItemStack master = TestUtil.master(helper, "windfall", owner.nameAndId());
				carrier.player().getInventory().setItem(0, master.copy());
				owner.getInventory().setItem(2, master.copy());
				ObeliskTestUtil.die(owner);
				Grave grave = ObeliskTestUtil.only(helper, owner);
				MasterRegistry registry = MasterRegistry.get(server);
				ItemStack inside = masterIn(grave);
				helper.assertValueEqual(AccessService.check(owner.getUUID(), inside, registry), AccessResult.GRANTED, Component.literal("before: genuine"));
				ItemStack fresh = MasterService.reissue(server, Masters.byId(WINDFALL).orElseThrow(), owner.nameAndId()).stack();
				helper.assertValueEqual(AccessService.check(owner.getUUID(), masterIn(grave), registry), AccessResult.TWIN, Component.literal("the stack in the obelisk is a twin"));
				helper.assertValueEqual(AccessService.check(owner.getUUID(), carrier.player().getInventory().getItem(0), registry), AccessResult.TWIN,
					Component.literal("so is the carried one"));
				helper.assertValueEqual(AccessService.check(owner.getUUID(), fresh, registry), AccessResult.GRANTED, Component.literal("the new stack is genuine"));
			} finally {
				o.leave();
				carrier.leave();
			}
		}, "windfall");
		helper.succeed();
	}

	/**
	 * Reserve after a death (docs/MANA_CORE.md «Резерв: откуда он берётся»): the masters lie in the obelisk, so the new life's
	 * reserve is the bare 10 and the Ether after respawn is half of that rounded up (5); taking the master back raises the reserve to
	 * 19 again and never the Ether in the flask.
	 */
	@GameTest
	public void theReserveAfterTheRespawnLeavesOutTheMastersInside(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		TestUtil.withMasters(helper, () -> {
			TestUtil.Connected c = ObeliskTestUtil.survivor(helper, 3.5, 1, 3.5);
			ServerPlayer last = c.player();
			try {
				ServerPlayer p = c.player();
				p.getInventory().setItem(5, ManaTestUtil.tiered(helper, "great_serpent", p.nameAndId(), 1, 3));
				ManaService.fill(p);
				helper.assertValueEqual(ManaRules.reserve(p), 19, Component.literal("the reserve with the master on him"));
				ObeliskTestUtil.die(p);
				Grave grave = ObeliskTestUtil.only(helper, p);
				ServerPlayer fresh = respawn(p);
				last = fresh;
				helper.assertValueEqual(ManaRules.reserve(fresh), 10, Component.literal("the master is in the obelisk: the bare reserve"));
				helper.assertValueEqual(ManaService.centi(fresh), 500, Component.literal("half of 10, rounded up"));
				fresh.setShiftKeyDown(true);
				helper.assertTrue(useSeam(fresh, grave.getLocation().blockPos()).consumesAction(), "the owner (sneaking) takes everything back");
				helper.assertValueEqual(ManaRules.reserve(fresh), 19, Component.literal("the reserve is 19 again"));
				helper.assertValueEqual(ManaService.centi(fresh), 500, Component.literal("the flask is not refilled"));
			} finally {
				ManaTestUtil.done(last);
				leave(server, last);
			}
		}, "great_serpent");
		helper.succeed();
	}

	// ----- The log

	/**
	 * The 0.2 game is measured by its log (ROADMAP «Что меряем в игре 0.2»): every creation, take and removal is a Russian [Veldar]
	 * line with the owner, the place, the cause, the counts and the PvP flag; a master inside is named with its instance.
	 */
	@GameTest
	public void theLogTellsCreationTakeAndRemoval(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		TestUtil.withMasters(helper, () -> {
			TestUtil.Connected o = ObeliskTestUtil.survivor(helper, 3.5, 1, 3.5);
			TestUtil.Connected s = TestUtil.connect(helper, "Боря");
			try (LogCapture log = new LogCapture()) {
				s.player().setGameMode(GameType.SURVIVAL);
				ServerPlayer owner = o.player();
				ItemStack master = TestUtil.master(helper, "windfall", owner.nameAndId());
				owner.getInventory().setItem(2, master.copy());
				ObeliskTestUtil.load(owner);
				ObeliskTestUtil.die(owner);
				Grave grave = ObeliskTestUtil.only(helper, owner);
				BlockPos at = grave.getLocation().blockPos();
				String instance = Artifacts.data(master).instance().toString();
				List<String> created = log.with("[Veldar] обелиск " + grave.getId() + " создан");
				helper.assertValueEqual(created.size(), 1, Component.literal("one line for the creation"));
				String where = at.getX() + " " + at.getY() + " " + at.getZ() + " Верхний мир";
				for (String part : List.of(owner.getPlainTextName(), where, "причина «", "стопок 5", "вещей мастеров 1", "удар игрока: нет")) {
					helper.assertTrue(created.get(0).contains(part), "the creation line has «" + part + "»: " + created.get(0));
				}
				List<String> masterLines = log.with("внутри вещь мастера");
				helper.assertTrue(masterLines.stream().anyMatch(line -> line.contains(instance) && line.contains("Бурелом")), "the master is named with its instance: " + masterLines);

				helper.assertTrue(useSeam(s.player(), at).consumesAction(), "the stranger opens it");
				AbstractContainerMenu menu = s.player().containerMenu;
				for (int i = 0; i < 54; i++) {
					if (menu.getSlot(i).hasItem() && menu.getSlot(i).getItem().is(Items.DIAMOND)) menu.clicked(i, 0, ContainerInput.QUICK_MOVE, s.player());
				}
				helper.assertTrue(log.with("обелиск " + grave.getId() + " (" + owner.getPlainTextName() + "): Боря забрал 3 x ").size() == 1, "one line for the take: " + log.with("забрал"));
				takeAll(s.player(), menu);
				GraveManager.INSTANCE.tick(server);
				List<String> removed = log.with("[Veldar] обелиск " + grave.getId() + " (" + owner.getPlainTextName() + ") убран: опустошён");
				helper.assertValueEqual(removed.size(), 1, Component.literal("one line for the removal, with its reason"));
			} finally {
				o.leave();
				s.leave();
			}
		}, "windfall");
		helper.succeed();
	}
}
