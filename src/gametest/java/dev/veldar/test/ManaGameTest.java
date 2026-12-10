package dev.veldar.test;

import java.lang.reflect.Field;
import java.util.List;

import com.mojang.authlib.GameProfile;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.Holder;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.LevelBasedPermissionSet;
import net.minecraft.server.players.NameAndId;
import net.minecraft.world.clock.ServerClockManager;
import net.minecraft.world.clock.WorldClock;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.AbstractBedBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.entity.FakePlayer;
import net.fabricmc.fabric.api.entity.event.v1.ServerEntityLevelChangeEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.gametest.v1.GameTest;

import dev.veldar.artifact.Grant;
import dev.veldar.data.HearthData;
import dev.veldar.data.ManaState;
import dev.veldar.data.VeldarAttachments;
import dev.veldar.master.MasterService;
import dev.veldar.mana.ManaHooks;
import dev.veldar.mana.ManaRules;
import dev.veldar.mana.ManaService;
import dev.veldar.mana.ManaSleep;
import dev.veldar.mana.ManaStats;
import dev.veldar.net.ManaPayload;

/**
 * The Ether core (0.2.2, docs/dev/MANA_CORE.md): the reserve (birth, memory tiers, the best item and not the sum, a
 * guest's item, the cap, a smaller reserve trimming the value), the rate (the formula, the Hearth within 24 blocks and not
 * at 25 nor in another world), accrual and its cap, the payloads (on a spend, none with a full flask, one reminder per 100
 * ticks), the lifecycle (first login, relog without offline growth, death, the End, a change of world), the codec and
 * the attachment's flags, sleep, and the command. Players are fake ones in survival unless the packets or the player
 * list matter. The shipped table is in force, so the prices are the real ones.
 */
public class ManaGameTest {
	private static final Identifier BINDWEED = TestUtil.id("bindweed");

	// ----- The reserve

	// A player with nothing: 10, and the first read of the value is a full flask
	@GameTest
	public void reserveBirth(GameTestHelper helper) {
		FakePlayer p = ManaTestUtil.survivor(helper);
		try {
			helper.assertValueEqual(ManaRules.breakdown(p), new ManaRules.Reserve(10, 0, 0, 0), Component.literal("parts"));
			helper.assertValueEqual(ManaRules.reserve(p), 10, Component.literal("reserve"));
			helper.assertValueEqual(ManaRules.fullReserve(p), 10, Component.literal("full reserve"));
			helper.assertValueEqual(ManaService.maxCenti(p), 1000, Component.literal("max in hundredths"));
			helper.assertTrue(p.getAttached(VeldarAttachments.MANA) == null, "no value before the first read");
			helper.assertValueEqual(ManaService.centi(p), 1000, Component.literal("no value = a full flask"));
			helper.assertValueEqual(p.getAttached(VeldarAttachments.MANA), new ManaState(1000), Component.literal("and it is stored"));
		} finally {
			ManaTestUtil.done(p);
		}
		helper.succeed();
	}

	// +3 per memory tier of an own master item, 0 to 9, in the inventory or worn; nothing below the first tier
	@GameTest
	public void reserveTiers(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			FakePlayer p = ManaTestUtil.survivor(helper);
			try {
				for (int tier = 0; tier <= 3; tier++) {
					p.getInventory().setItem(5, ManaTestUtil.tiered(helper, "great_serpent", p.nameAndId(), 1, tier));
					helper.assertValueEqual(ManaRules.items(p), 3 * tier, Component.literal("items at tier " + tier));
					helper.assertValueEqual(ManaRules.reserve(p), 10 + 3 * tier, Component.literal("reserve at tier " + tier));
				}
				// Worn counts for the memory bonus, independently of the veladium armor contribution
				p.getInventory().setItem(5, ItemStack.EMPTY);
				p.setItemSlot(EquipmentSlot.CHEST, ManaTestUtil.tiered(helper, "iron_heart", p.nameAndId(), 1, 2));
				helper.assertValueEqual(ManaRules.items(p), 6, Component.literal("a worn piece of tier 2"));
				p.setItemSlot(EquipmentSlot.CHEST, ItemStack.EMPTY);
				helper.assertValueEqual(ManaRules.items(p), 0, Component.literal("taken off"));
			} finally {
				ManaTestUtil.done(p);
			}
		}, "great_serpent", "iron_heart");
		helper.succeed();
	}

	// The best single item, never the sum: tier 1 and tier 2 give 6, not 9; two of tier 3 give 9, not 18
	@GameTest
	public void reserveBestNotSum(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			FakePlayer p = ManaTestUtil.survivor(helper);
			try {
				p.getInventory().setItem(3, ManaTestUtil.tiered(helper, "great_serpent", p.nameAndId(), 1, 1));
				p.getInventory().setItem(4, ManaTestUtil.tiered(helper, "windfall", p.nameAndId(), 1, 2));
				helper.assertValueEqual(ManaRules.items(p), 6, Component.literal("the best of tier 1 and tier 2"));
				helper.assertValueEqual(ManaRules.reserve(p), 16, Component.literal("reserve"));
				p.getInventory().setItem(3, ManaTestUtil.tiered(helper, "great_serpent", p.nameAndId(), 1, 3));
				p.getInventory().setItem(4, ManaTestUtil.tiered(helper, "windfall", p.nameAndId(), 1, 3));
				helper.assertValueEqual(ManaRules.items(p), 9, Component.literal("two of tier 3"));
			} finally {
				ManaTestUtil.done(p);
			}
		}, "great_serpent", "windfall");
		helper.succeed();
	}

	// What does not raise the reserve: a guest’s item (access), a previous owner’s item and a blank master
	@GameTest
	public void reserveFollowsOwnershipAndIgnoresBlank(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		TestUtil.withMasters(helper, () -> {
			FakePlayer p = ManaTestUtil.survivor(helper);
			NameAndId owner = TestUtil.player();
			try {
				ItemStack guest = ManaTestUtil.tiered(helper, "great_serpent", owner, 1, 3);
				MasterService.allow(server, TestUtil.id("great_serpent"), p.nameAndId());
				p.getInventory().setItem(2, guest);
				helper.assertTrue(TestUtil.registry(helper).entry(TestUtil.id("great_serpent")).isAllowed(p.getUUID()), "the guest has access");
				helper.assertValueEqual(ManaRules.items(p), 0, Component.literal("a guest's item at tier 3"));

				// Reissuing leaves the owner’s older stack usable. Changing owners removes its reserve contribution.
				ItemStack old = ManaTestUtil.tiered(helper, "windfall", p.nameAndId(), 1, 3);
				p.getInventory().setItem(3, old);
				helper.assertValueEqual(ManaRules.items(p), 9, Component.literal("the genuine item counts"));
				TestUtil.master(helper, "windfall", p.nameAndId());
				helper.assertValueEqual(ManaRules.items(p), 9, Component.literal("the older stack still counts"));
				MasterService.setOwner(server, TestUtil.id("windfall"), owner);
				helper.assertValueEqual(ManaRules.items(p), 0, Component.literal("the former owner gets no reserve"));

				// A master's own item without the artifact component, as a vanilla /give makes it
				p.getInventory().setItem(3, new ItemStack(TestUtil.def("dry_wind").item()));
				helper.assertValueEqual(ManaRules.items(p), 0, Component.literal("a blank master"));
			} finally {
				ManaTestUtil.done(p);
			}
		}, "great_serpent", "windfall", "dry_wind");
		helper.succeed();
	}

	// The cap: 100 by the rule, growth and items cannot pass it; the code keeps room to 120; the state never holds more
	@GameTest
	public void reserveCap(GameTestHelper helper) {
		helper.assertValueEqual(ManaRules.compose(0, 0), 10, Component.literal("birth"));
		helper.assertValueEqual(ManaRules.compose(9, 0), 19, Component.literal("items alone"));
		helper.assertValueEqual(ManaRules.compose(9, 81), 100, Component.literal("exactly the cap"));
		helper.assertValueEqual(ManaRules.compose(9, 82), 100, Component.literal("one over"));
		helper.assertValueEqual(ManaRules.compose(9, 500), 100, Component.literal("far over"));
		helper.assertTrue(ManaRules.RESERVE_CAP == 100 && ManaRules.CODE_CAP == 120, "100 by the rule, 120 reserved");
		helper.assertValueEqual(ManaState.MAX_CENTI, 12000, Component.literal("the state's ceiling"));
		helper.assertValueEqual(new ManaState(99_999).centi(), 12000, Component.literal("state above the code cap"));
		helper.assertValueEqual(new ManaState(-5).centi(), 0, Component.literal("state below 0"));
		// The seams answer 0 until their steps
		FakePlayer p = ManaTestUtil.survivor(helper);
		try {
			helper.assertTrue(ManaRules.growth(p) == 0 && ManaRules.pledge(p) == 0, "growth (0.2.5) and pledge (later) are 0");
		} finally {
			ManaTestUtil.done(p);
		}
		helper.succeed();
	}

	/**
	 * A worn piece taken off cuts the value to the smaller reserve through the equipment event, and putting it on again
	 * does not lift it; the client is told the new reserve both times.
	 */
	@GameTest
	public void armorChangeTrimsAndNeverGrows(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			FakePlayer p = ManaTestUtil.survivor(helper);
			try (ManaTestUtil.Rig rig = new ManaTestUtil.Rig()) {
				ItemStack worn = ManaTestUtil.tiered(helper, "iron_heart", p.nameAndId(), 1, 3);
				p.setItemSlot(EquipmentSlot.CHEST, worn);
				helper.assertValueEqual(ManaService.fill(p), 2200, Component.literal("full at reserve 22"));
				rig.clear();

				p.setItemSlot(EquipmentSlot.CHEST, ItemStack.EMPTY);
				ServerEntityEvents.EQUIPMENT_CHANGE.invoker().onChange(p, EquipmentSlot.CHEST, worn, ItemStack.EMPTY);
				helper.assertValueEqual(ManaService.centi(p), 1000, Component.literal("cut to the reserve of 10"));
				helper.assertValueEqual(p.getAttached(VeldarAttachments.MANA), new ManaState(1000), Component.literal("and stored cut"));
				helper.assertValueEqual(rig.payloads().getLast().maxCenti(), 1000, Component.literal("the client hears the smaller reserve"));

				p.setItemSlot(EquipmentSlot.CHEST, worn);
				ServerEntityEvents.EQUIPMENT_CHANGE.invoker().onChange(p, EquipmentSlot.CHEST, ItemStack.EMPTY, worn);
				helper.assertValueEqual(ManaService.centi(p), 1000, Component.literal("put on again: not lifted"));
				helper.assertValueEqual(ManaService.maxCenti(p), 2200, Component.literal("the room is back"));
				helper.assertValueEqual(rig.payloads().getLast().maxCenti(), 2200, Component.literal("the client hears the bigger reserve"));
				helper.assertValueEqual(rig.payloads().getLast().centi(), 1000, Component.literal("with the same Ether"));
			} finally {
				ManaTestUtil.done(p);
			}
		}, "iron_heart");
		helper.succeed();
	}

	// An item given away from the inventory (no equipment event for that) trims the value in the next once-per-second pass
	@GameTest
	public void inventoryItemGivenAwayTrimsInThePass(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			FakePlayer p = ManaTestUtil.survivor(helper);
			try (ManaTestUtil.Rig rig = new ManaTestUtil.Rig()) {
				p.getInventory().setItem(7, ManaTestUtil.tiered(helper, "great_serpent", p.nameAndId(), 1, 3));
				ManaService.fill(p);
				helper.assertValueEqual(ManaService.centi(p), 1900, Component.literal("full at reserve 19"));
				p.getInventory().setItem(7, ItemStack.EMPTY);
				rig.second(p);
				helper.assertValueEqual(p.getAttached(VeldarAttachments.MANA), new ManaState(1000), Component.literal("cut by the pass"));
				helper.assertValueEqual(rig.payloads().getLast(), new ManaPayload(1000, 1000, 8, (byte) 0, (byte) 0), Component.literal("and told"));
			} finally {
				ManaTestUtil.done(p);
			}
		}, "great_serpent");
		helper.succeed();
	}

	// The real scheduler runs the pass for the players of the player list: a connected player's Ether climbs by itself
	@GameTest(maxTicks = 80)
	public void schedulerRunsThePass(GameTestHelper helper) {
		TestUtil.Connected c = TestUtil.connect(helper);
		ManaService.set(c.player(), 500);
		helper.runAfterDelay(45, () -> {
			try {
				int centi = ManaService.centi(c.player());
				helper.assertTrue(centi >= 508 && centi <= 530, "two passes at 0.08: " + centi);
			} finally {
				c.leave();
			}
			helper.succeed();
		});
	}

	// ----- The rate

	// 0.05 + 0.003 x the full reserve per second, as whole tenths of a hundredth
	@GameTest
	public void rateFormula(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			FakePlayer p = ManaTestUtil.survivor(helper);
			try {
				helper.assertValueEqual(ManaRules.rateTenths(p), 80, Component.literal("reserve 10"));
				helper.assertTrue(Math.abs(ManaRules.rate(p) - 0.08) < 1.0E-12, "0.08 a second");
				helper.assertValueEqual(ManaRules.rateCenti(p), 8, Component.literal("payload rate at 10"));
				p.getInventory().setItem(1, ManaTestUtil.tiered(helper, "great_serpent", p.nameAndId(), 1, 1));
				helper.assertValueEqual(ManaRules.rateTenths(p), 89, Component.literal("reserve 13"));
				helper.assertValueEqual(ManaRules.rateCenti(p), 9, Component.literal("8.9 rounds to 9"));
				p.getInventory().setItem(1, ManaTestUtil.tiered(helper, "great_serpent", p.nameAndId(), 1, 3));
				helper.assertValueEqual(ManaRules.rateTenths(p), 107, Component.literal("reserve 19"));
				helper.assertTrue(Math.abs(ManaRules.rate(p) - 0.107) < 1.0E-12, "0.107 a second");
			} finally {
				ManaTestUtil.done(p);
			}
		}, "great_serpent");
		helper.succeed();
	}

	// Three times within 24 blocks of the lit Hearth in the same world, not at 25, not in another world; places never multiply
	@GameTest
	public void hearthTriplesTheRate(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		TestUtil.withHearth(helper, () -> {
			BlockPos hearth = helper.absolutePos(new BlockPos(2, 2, 2));
			HearthData.get(server).set(GlobalPos.of(helper.getLevel().dimension(), hearth), Grant.of(fakeOwner()));
			Vec3 centre = Vec3.atCenterOf(hearth);
			FakePlayer p = ManaTestUtil.survivor(helper);
			ServerLevel nether = server.getLevel(Level.NETHER);
			NameAndId elsewhere = TestUtil.player();
			FakePlayer far = FakePlayer.get(nether, new GameProfile(elsewhere.id(), elsewhere.name()));
			try {
				p.snapTo(centre.x + 40.0, centre.y, centre.z);
				helper.assertValueEqual(ManaRules.rateTenths(p), 80, Component.literal("away from the Hearth"));
				p.snapTo(centre.x, centre.y, centre.z);
				helper.assertValueEqual(ManaRules.rateTenths(p), 240, Component.literal("at the Hearth: three times"));
				p.snapTo(centre.x + 24.0, centre.y, centre.z);
				helper.assertValueEqual(ManaRules.rateTenths(p), 240, Component.literal("24 blocks away"));
				p.snapTo(centre.x, centre.y, centre.z - 24.0);
				helper.assertValueEqual(ManaRules.rateTenths(p), 240, Component.literal("24 blocks away on the other axis"));
				p.snapTo(centre.x + 24.5, centre.y, centre.z);
				helper.assertValueEqual(ManaRules.rateTenths(p), 80, Component.literal("24.5 blocks away"));
				p.snapTo(centre.x + 25.0, centre.y, centre.z);
				helper.assertValueEqual(ManaRules.rateTenths(p), 80, Component.literal("25 blocks away"));
				helper.assertFalse(ManaRules.nearHearth(p), "not near");

				// The same coordinates in the Nether are another world
				far.snapTo(centre.x, centre.y, centre.z);
				helper.assertTrue(far.level().dimension() == Level.NETHER, "the player stands in the Nether");
				helper.assertValueEqual(ManaRules.rateTenths(far), 80, Component.literal("the same place in another world"));
			} finally {
				ManaTestUtil.done(p);
				ManaTestUtil.done(far);
			}
		});
		helper.succeed();
	}

	// An owner for the Hearth data of the test: the keeper is never read
	private static NameAndId fakeOwner() {
		return TestUtil.player();
	}

	// ----- Accrual

	// One second adds the rate; the fraction is carried; the cap is the reserve; a full flask adds nothing
	@GameTest
	public void accrualAndCap(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			FakePlayer p = ManaTestUtil.survivor(helper);
			try (ManaTestUtil.Rig rig = new ManaTestUtil.Rig()) {
				ManaService.set(p, 500);
				rig.second(p);
				helper.assertValueEqual(ManaService.centi(p), 508, Component.literal("8 hundredths in a second at reserve 10"));
				for (int i = 0; i < 9; i++) rig.second(p);
				helper.assertValueEqual(ManaService.centi(p), 580, Component.literal("ten seconds"));

				// Reserve 13: 8.9 a second; ten seconds are 89 hundredths, not 80 and not 90
				p.getInventory().setItem(1, ManaTestUtil.tiered(helper, "great_serpent", p.nameAndId(), 1, 1));
				ManaService.set(p, 500);
				for (int i = 0; i < 10; i++) rig.second(p);
				helper.assertValueEqual(ManaService.centi(p), 589, Component.literal("the carried fraction: 89 in ten seconds"));

				// The cap
				ManaService.set(p, 1295);
				rig.second(p);
				helper.assertValueEqual(ManaService.centi(p), 1300, Component.literal("the cap is the reserve"));
				rig.second(p);
				helper.assertValueEqual(ManaService.centi(p), 1300, Component.literal("full stays full"));

				// The regeneration pause hook
				ManaService.set(p, 100);
				ManaHooks.RegenPause before = ManaHooks.setRegenPause(player -> true);
				try {
					rig.second(p);
					helper.assertValueEqual(ManaService.centi(p), 100, Component.literal("paused"));
				} finally {
					ManaHooks.setRegenPause(before);
				}
				rig.second(p);
				helper.assertValueEqual(ManaService.centi(p), 108, Component.literal("running again: 8.9 a second, 8 whole"));
			} finally {
				ManaTestUtil.done(p);
			}
		}, "great_serpent");
		helper.succeed();
	}

	// The Hearth's factor reaches the accrual
	@GameTest
	public void hearthAccrual(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		TestUtil.withHearth(helper, () -> {
			BlockPos hearth = helper.absolutePos(new BlockPos(2, 2, 2));
			HearthData.get(server).set(GlobalPos.of(helper.getLevel().dimension(), hearth), Grant.of(fakeOwner()));
			FakePlayer p = ManaTestUtil.survivor(helper);
			try (ManaTestUtil.Rig rig = new ManaTestUtil.Rig()) {
				Vec3 centre = Vec3.atCenterOf(hearth);
				p.snapTo(centre.x + 3, centre.y, centre.z);
				ManaService.set(p, 100);
				rig.second(p);
				helper.assertValueEqual(ManaService.centi(p), 124, Component.literal("24 hundredths a second at the Hearth"));
			} finally {
				ManaTestUtil.done(p);
			}
		});
		helper.succeed();
	}

	/**
	 * A change of the rate alone is told: the flask is full and the reserve the same, and a step into the Hearth's 24 blocks
	 * moves the rate from 0.08 to 0.24 a second. The next pass sends one payload (not flagged spent) and then keeps quiet; the
	 * step out is told the same way, and a look between two passes (an equipment event) tells a change of the rate too.
	 */
	@GameTest
	public void rateChangeAloneIsTold(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		TestUtil.withHearth(helper, () -> {
			BlockPos hearth = helper.absolutePos(new BlockPos(2, 2, 2));
			HearthData.get(server).set(GlobalPos.of(helper.getLevel().dimension(), hearth), Grant.of(fakeOwner()));
			Vec3 centre = Vec3.atCenterOf(hearth);
			FakePlayer p = ManaTestUtil.survivor(helper);
			try (ManaTestUtil.Rig rig = new ManaTestUtil.Rig()) {
				p.snapTo(centre.x + 80.0, centre.y, centre.z);
				ManaService.fill(p);
				rig.clear();
				rig.second(p);
				helper.assertValueEqual(rig.payloads().size(), 0, Component.literal("a full flask far from the Hearth is quiet"));

				// Into the radius: the pass tells the new rate, once
				p.snapTo(centre.x + 3.0, centre.y, centre.z);
				rig.second(p);
				helper.assertValueEqual(rig.payloads(), List.of(new ManaPayload(1000, 1000, 24, (byte) 0, ManaPayload.FLAG_HEARTH)),
					Component.literal("the rate alone changed: one payload, not spent, the Hearth's flag on"));
				rig.second(p);
				rig.second(p);
				helper.assertValueEqual(rig.payloads().size(), 1, Component.literal("and then nothing"));

				// Out of it
				rig.clear();
				p.snapTo(centre.x + 80.0, centre.y, centre.z);
				rig.second(p);
				helper.assertValueEqual(rig.payloads(), List.of(new ManaPayload(1000, 1000, 8, (byte) 0, (byte) 0)),
					Component.literal("back to 0.08 a second"));

				// A look between passes
				rig.clear();
				p.snapTo(centre.x + 3.0, centre.y, centre.z);
				ManaService.refresh(p);
				helper.assertValueEqual(rig.payloads(), List.of(new ManaPayload(1000, 1000, 24, (byte) 0, ManaPayload.FLAG_HEARTH)),
					Component.literal("an equipment look tells the rate at once"));
				rig.second(p);
				helper.assertValueEqual(rig.payloads().size(), 1, Component.literal("the pass has nothing to add"));
			} finally {
				ManaTestUtil.done(p);
			}
		});
		helper.succeed();
	}

	// ----- The payloads

	// A spend tells the client at once, flagged spent, with the new value; a refused one tells nothing
	@GameTest
	public void spendSendsAPayload(GameTestHelper helper) {
		FakePlayer p = ManaTestUtil.survivor(helper);
		try (ManaTestUtil.Rig rig = new ManaTestUtil.Rig()) {
			helper.assertTrue(ManaService.spend(p, 600, BINDWEED), "paid");
			helper.assertValueEqual(rig.payloads(), List.of(new ManaPayload(400, 1000, 8, (byte) 0, ManaPayload.FLAG_SPENT)),
				Component.literal("one payload, spent"));
			rig.clear();
			helper.assertFalse(ManaService.spend(p, 401, BINDWEED), "not enough");
			helper.assertValueEqual(rig.payloads(), List.of(), Component.literal("a refused spend tells nothing"));
			helper.assertValueEqual(ManaService.centi(p), 400, Component.literal("and takes nothing"));
		} finally {
			ManaTestUtil.done(p);
		}
		helper.succeed();
	}

	// A full flask is quiet: no payload in ten seconds, nor in a minute
	@GameTest
	public void fullFlaskSendsNothing(GameTestHelper helper) {
		FakePlayer p = ManaTestUtil.survivor(helper);
		try (ManaTestUtil.Rig rig = new ManaTestUtil.Rig()) {
			ManaService.fill(p);
			rig.clear();
			for (int i = 0; i < 10; i++) rig.second(p);
			helper.assertValueEqual(rig.payloads().size(), 0, Component.literal("payloads in 10 s with a full flask"));
			for (int i = 0; i < 50; i++) rig.second(p);
			helper.assertValueEqual(rig.payloads().size(), 0, Component.literal("payloads in a minute"));
		} finally {
			ManaTestUtil.done(p);
		}
		helper.succeed();
	}

	/**
	 * Not full: a reminder every 100 ticks and no more, never flagged spent, and one more when the flask fills. Ten seconds
	 * from a first look at 5.00 give two reminders; the climb to the top gives one at the end.
	 */
	@GameTest
	public void regenerationRemindersAndTheLastOne(GameTestHelper helper) {
		FakePlayer p = ManaTestUtil.survivor(helper);
		try (ManaTestUtil.Rig rig = new ManaTestUtil.Rig()) {
			ManaService.set(p, 500);
			rig.clear();
			for (int i = 0; i < 10; i++) rig.second(p);
			helper.assertValueEqual(rig.sent.size(), 2, Component.literal("reminders in ten seconds: " + rig.sent));
			helper.assertTrue(rig.sent.stream().noneMatch(s -> s.payload().spent()), "a regeneration payload is not flagged spent");
			helper.assertTrue(rig.sent.get(1).tick() - rig.sent.get(0).tick() == 100, "100 ticks apart");

			rig.clear();
			ManaService.set(p, 995);
			rig.clear();
			rig.second(p);
			helper.assertValueEqual(rig.payloads(), List.of(new ManaPayload(1000, 1000, 8, (byte) 0, (byte) 0)), Component.literal("the fill is told"));
			rig.second(p);
			rig.second(p);
			helper.assertValueEqual(rig.payloads().size(), 1, Component.literal("and then nothing"));
		} finally {
			ManaTestUtil.done(p);
		}
		helper.succeed();
	}

	// ----- Lifecycle

	/**
	 * A first login: a full flask, a payload with the reserve and the rate, no zone and no flags. The attachment now holds
	 * the value.
	 */
	@GameTest
	public void firstLogin(GameTestHelper helper) {
		try (ManaTestUtil.Rig rig = new ManaTestUtil.Rig()) {
			TestUtil.Connected c = TestUtil.connect(helper);
			try {
				helper.assertValueEqual(rig.payloads().getFirst(), new ManaPayload(1000, 1000, 8, (byte) 0, (byte) 0), Component.literal("the login payload"));
				helper.assertValueEqual(c.player().getAttached(VeldarAttachments.MANA), new ManaState(1000), Component.literal("stored"));
				helper.assertTrue(rig.payloads().stream().noneMatch(ManaPayload::spent), "not flagged spent");
			} finally {
				c.leave();
			}
		}
		helper.succeed();
	}

	/**
	 * Logging out and in keeps the value and grows nothing offline, however long the player was away; the login tells the
	 * client what is kept. The first second after the login adds one second's worth.
	 */
	@GameTest
	public void relogKeepsTheValue(GameTestHelper helper) {
		try (ManaTestUtil.Rig rig = new ManaTestUtil.Rig()) {
			TestUtil.Connected first = TestUtil.connect(helper);
			TestUtil.Connected second = null;
			try {
				ManaService.set(first.player(), 300);
				first.sent();
				rig.advance(24_000 * 10);
				second = ManaTestUtil.relog(helper, first);
				helper.assertTrue(second.player() != first.player() && second.player().getUUID().equals(first.player().getUUID()), "a new entity, same UUID");
				helper.assertValueEqual(ManaService.centi(second.player()), 300, Component.literal("no growth while away"));
				helper.assertValueEqual(rig.payloads().getLast(), new ManaPayload(300, 1000, 8, (byte) 0, (byte) 0), Component.literal("the login payload"));
				rig.second(second.player());
				helper.assertValueEqual(ManaService.centi(second.player()), 308, Component.literal("one second's worth"));
			} finally {
				(second != null ? second : first).leave();
			}
		}
		helper.succeed();
	}

	/**
	 * Death: the Ether after the respawn is half the reserve rounded up (reserve 13: 7), the reserve is untouched, «Ложе
	 * греет» rides the payload for 60 seconds and then goes. A return from the End (alive) is no death: the value stays and
	 * the bed does not warm.
	 */
	@GameTest
	@SuppressWarnings("removal") // the mock player is the only ServerPlayer that PlayerList.respawn accepts here
	public void deathHalvesTheEther(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		GameRules rules = server.getGameRules();
		boolean before = rules.get(GameRules.KEEP_INVENTORY);
		TestUtil.withMasters(helper, () -> {
			ServerPlayer player = helper.makeMockServerPlayerInLevel();
			ServerPlayer fresh = null;
			ServerPlayer back = null;
			try (ManaTestUtil.Rig rig = new ManaTestUtil.Rig()) {
				rules.set(GameRules.KEEP_INVENTORY, true, server);
				player.getInventory().setItem(4, ManaTestUtil.tiered(helper, "great_serpent", player.nameAndId(), 1, 1));
				ManaService.fill(player);
				helper.assertValueEqual(ManaService.centi(player), 1300, Component.literal("full at reserve 13"));
				rig.clear();

				fresh = server.getPlayerList().respawn(player, false, Entity.RemovalReason.KILLED);
				helper.assertTrue(fresh != player, "a new entity");
				helper.assertValueEqual(ManaRules.reserve(fresh), 13, Component.literal("the reserve is untouched"));
				helper.assertValueEqual(ManaService.centi(fresh), 700, Component.literal("half of 13, rounded up"));
				ManaPayload told = rig.payloads().getLast();
				helper.assertValueEqual(told.centi(), 700, Component.literal("the payload value"));
				helper.assertValueEqual(told.maxCenti(), 1300, Component.literal("the payload reserve"));
				helper.assertTrue(told.bedWarm() && !told.spent(), "the bed warms, nothing was spent");

				rig.advance(ManaService.WARM_TICKS - 20);
				ManaService.pass(fresh);
				helper.assertTrue(rig.payloads().getLast().bedWarm(), "still warm just before the 60 seconds");
				rig.advance(40);
				ManaService.pass(fresh);
				helper.assertFalse(rig.payloads().getLast().bedWarm(), "cold after the 60 seconds");

				// The End: alive = true
				ManaService.set(fresh, 900);
				rig.clear();
				back = server.getPlayerList().respawn(fresh, true, Entity.RemovalReason.CHANGED_DIMENSION);
				fresh = null;
				helper.assertValueEqual(ManaService.centi(back), 900, Component.literal("a return from the End keeps the value"));
				helper.assertFalse(rig.payloads().getLast().bedWarm(), "and does not warm the bed");
				helper.assertValueEqual(rig.payloads().getLast().centi(), 900, Component.literal("the client is told"));
			} finally {
				rules.set(GameRules.KEEP_INVENTORY, before, server);
				ServerPlayer listed = back != null ? back : fresh != null ? fresh : player;
				listed.getInventory().clearContent();
				server.getPlayerList().remove(listed);
				ManaService.forget(listed);
			}
		}, "great_serpent");
		helper.succeed();
	}

	// A change of world tells the client; the value is the same
	@GameTest
	public void changeOfWorldTellsTheClient(GameTestHelper helper) {
		try (ManaTestUtil.Rig rig = new ManaTestUtil.Rig()) {
			TestUtil.Connected c = TestUtil.connect(helper);
			try {
				ManaService.set(c.player(), 420);
				rig.clear();
				ServerLevel nether = helper.getLevel().getServer().getLevel(Level.NETHER);
				ServerEntityLevelChangeEvents.AFTER_PLAYER_CHANGE_LEVEL.invoker().afterChangeLevel(c.player(), helper.getLevel(), nether);
				helper.assertValueEqual(rig.payloads(), List.of(new ManaPayload(420, 1000, 8, (byte) 0, (byte) 0)), Component.literal("one payload"));
				helper.assertValueEqual(ManaService.centi(c.player()), 420, Component.literal("the value is kept"));
			} finally {
				c.leave();
			}
		}
		helper.succeed();
	}

	// ----- Saving

	// The state encodes and decodes, the attachment is saved and copied on death, a saved player keeps the value
	@GameTest
	public void codecAndAttachment(GameTestHelper helper) {
		ManaState state = new ManaState(723);
		helper.assertValueEqual(TestUtil.nbtRoundTrip(helper, ManaState.CODEC, state), state, Component.literal("nbt round trip"));
		helper.assertValueEqual(TestUtil.nbtRoundTrip(helper, ManaState.CODEC, new ManaState(0)), new ManaState(0), Component.literal("zero"));
		helper.assertValueEqual(TestUtil.nbtRoundTrip(helper, ManaState.CODEC, new ManaState(12_000)), new ManaState(12_000), Component.literal("the code cap"));
		helper.assertTrue(VeldarAttachments.MANA.isPersistent(), "saved with the player");
		helper.assertTrue(VeldarAttachments.MANA.copyOnDeath(), "copied on death");
		helper.assertValueEqual(VeldarAttachments.MANA.identifier(), TestUtil.id("mana"), Component.literal("the attachment's id"));
		helper.succeed();
	}

	// ----- Sleep

	private static void setSleepCounter(Player player, int counter) {
		try {
			Field field = Player.class.getDeclaredField("sleepCounter");
			field.setAccessible(true);
			field.setInt(player, counter);
		} catch (ReflectiveOperationException e) {
			throw new IllegalStateException(e);
		}
	}

	// A bed at the test area: foot and head, placed without neighbour updates; returns the head, where the player sleeps
	private static BlockPos placeBed(GameTestHelper helper, Block block, BlockPos relativeHead) {
		ServerLevel level = helper.getLevel();
		BlockPos head = helper.absolutePos(relativeHead);
		BlockPos foot = head.south();
		BlockState bed = block.defaultBlockState().setValue(AbstractBedBlock.FACING, Direction.NORTH);
		level.setBlock(foot, bed.setValue(AbstractBedBlock.PART, BedPart.FOOT), Block.UPDATE_CLIENTS);
		level.setBlock(head, bed.setValue(AbstractBedBlock.PART, BedPart.HEAD), Block.UPDATE_CLIENTS);
		return head;
	}

	private static BlockPos placeBed(GameTestHelper helper) {
		return placeBed(helper, Blocks.BED.red(), new BlockPos(2, 1, 2));
	}

	private static void wake(GameTestHelper helper, ServerPlayer player, BlockPos bed, int counter, boolean skip) {
		helper.assertTrue(player.startSleeping(bed), "asleep");
		setSleepCounter(player, counter);
		if (skip) {
			// What ServerLevel.wakeUpAllPlayers does at the morning skip
			player.stopSleepInBed(false, false);
		} else {
			// What leaving the bed, a hit or a broken bed does
			player.stopSleeping();
		}
		helper.assertFalse(player.isSleeping(), "awake");
	}

	/**
	 * A real sleep until morning in a real bed fills the flask, at most once per 20 minutes of ticks. An early wake gives
	 * nothing, nor does leaving the bed in the night after a long sleep, nor a sleep on a block that is no bed. The
	 * sleeper's flag is read inside Fabric's STOP_SLEEPING, where the counter still holds, and the morning is judged at the
	 * end of the tick, when the sky is up to date.
	 */
	@GameTest
	public void sleepFillsOncePerTwentyMinutes(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		ServerLevel level = helper.getLevel();
		Holder<WorldClock> clock = level.dimensionType().defaultClock().orElseThrow();
		ServerClockManager clocks = server.clockManager();
		long saved = clocks.getInstance(clock).totalTicks();
		TestUtil.Connected c = TestUtil.connect(helper);
		try (ManaTestUtil.Rig rig = new ManaTestUtil.Rig()) {
			ServerPlayer p = c.player();
			BlockPos bed = placeBed(helper);
			ManaSleep.forget(p.getUUID());
			// The test world's time of day differs from run to run: the morning is set here, and put back in the end
			clocks.setTotalTicks(clock, 6_000);
			level.updateSkyBrightness();
			helper.assertFalse(level.isDarkOutside(), "daylight: the bed lets nobody sleep now, so a wake is a morning");

			// An early wake: the counter has not reached its limit
			ManaService.set(p, 300);
			wake(helper, p, bed, 50, false);
			ManaSleep.resolve(server);
			helper.assertValueEqual(ManaService.centi(p), 300, Component.literal("an early wake gives nothing"));

			// A long sleep, left in the night: the bed still lets one sleep
			clocks.setTotalTicks(clock, 18_000);
			level.updateSkyBrightness();
			try {
				helper.assertTrue(level.isDarkOutside(), "night");
				wake(helper, p, bed, 100, false);
				ManaSleep.resolve(server);
				helper.assertValueEqual(ManaService.centi(p), 300, Component.literal("left in the night: nothing"));
			} finally {
				clocks.setTotalTicks(clock, 6_000);
				level.updateSkyBrightness();
			}

			// The straw bed (the vanilla «соломенная постель») gives nothing; a block that is no bed cannot be slept on at all
			BlockPos straw = placeBed(helper, Blocks.STRAW_BED, new BlockPos(5, 1, 1));
			wake(helper, p, straw, 100, true);
			ManaSleep.resolve(server);
			helper.assertValueEqual(ManaService.centi(p), 300, Component.literal("a straw bed gives nothing"));
			helper.assertFalse(p.startSleeping(helper.absolutePos(new BlockPos(5, 1, 5))), "nothing but a bed can be slept on");

			// The real thing: a long sleep that ends in the morning
			wake(helper, p, bed, 100, true);
			ManaSleep.resolve(server);
			helper.assertValueEqual(ManaService.centi(p), 1000, Component.literal("a full flask in the morning"));
			helper.assertValueEqual(rig.payloads().getLast(), new ManaPayload(1000, 1000, 8, (byte) 0, (byte) 0), Component.literal("the client is told"));
			helper.assertValueEqual(ManaStats.incomeCenti(p.getUUID(), ManaStats.Income.SLEEP), 700L, Component.literal("the night's flask is income of the sleep"));

			// Again at once: not within 20 minutes
			ManaService.set(p, 200);
			wake(helper, p, bed, 100, true);
			ManaSleep.resolve(server);
			helper.assertValueEqual(ManaService.centi(p), 200, Component.literal("the second sleep within 20 minutes"));
			rig.advance(ManaSleep.COOLDOWN_TICKS - 1);
			wake(helper, p, bed, 100, true);
			ManaSleep.resolve(server);
			helper.assertValueEqual(ManaService.centi(p), 200, Component.literal("one tick short of 20 minutes"));
			rig.advance(1);
			wake(helper, p, bed, 100, true);
			ManaSleep.resolve(server);
			helper.assertValueEqual(ManaService.centi(p), 1000, Component.literal("after 20 minutes"));
			helper.assertValueEqual(ManaStats.incomeCenti(p.getUUID(), ManaStats.Income.SLEEP), 700L + 800L, Component.literal("and only the sleeps that filled are counted"));
			helper.assertValueEqual(ManaStats.incomeCenti(p.getUUID(), ManaStats.Income.REGEN), 0L, Component.literal("no regeneration here"));
		} finally {
			clocks.setTotalTicks(clock, saved);
			level.updateSkyBrightness();
			ManaSleep.forget(c.player().getUUID());
			c.leave();
		}
		helper.succeed();
	}

	// The wake is judged by the server tick itself, not by a call: the sleeper woken at the skip is filled by the end of the tick
	@GameTest
	public void sleepIsResolvedByTheTick(GameTestHelper helper) {
		ServerLevel level = helper.getLevel();
		Holder<WorldClock> clock = level.dimensionType().defaultClock().orElseThrow();
		ServerClockManager clocks = level.getServer().clockManager();
		long saved = clocks.getInstance(clock).totalTicks();
		TestUtil.Connected c = TestUtil.connect(helper);
		ServerPlayer p = c.player();
		BlockPos bed = placeBed(helper);
		ManaSleep.forget(p.getUUID());
		ManaService.set(p, 300);
		// Morning for the length of the test; the world's own time is put back in the last step
		clocks.setTotalTicks(clock, 6_000);
		level.updateSkyBrightness();
		wake(helper, p, bed, 100, true);
		helper.assertValueEqual(ManaService.centi(p), 300, Component.literal("not yet: the tick has not ended"));
		helper.runAfterDelay(2, () -> {
			try {
				helper.assertValueEqual(ManaService.centi(p), 1000, Component.literal("filled by the end of the tick"));
			} finally {
				clocks.setTotalTicks(clock, saved);
				level.updateSkyBrightness();
				ManaSleep.forget(p.getUUID());
				c.leave();
			}
			helper.succeed();
		});
	}

	// ----- The command

	private static CommandSourceStack admin(ServerPlayer player) {
		return player.createCommandSourceStack().withPermission(LevelBasedPermissionSet.GAMEMASTER);
	}

	/**
	 * /veldar mana: the status line, set (cut to the reserve), add (also negative, cut to 0), full, reserve, an offline
	 * name; each change reaches the client.
	 */
	@GameTest
	public void manaCommand(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		TestUtil.withMasters(helper, () -> {
			try (ManaTestUtil.Rig rig = new ManaTestUtil.Rig()) {
				// A name of its own: the server's name cache keeps the first profile it ever saw under a name
				String anya = TestUtil.player().name();
				TestUtil.Connected connected = TestUtil.connect(helper, anya);
				try {
					ServerPlayer p = connected.player();
					CommandSourceStack console = server.createCommandSourceStack();
					ManaService.set(p, 700);
					expect(helper, server, console, "veldar mana " + anya, "[Наследие] " + anya + ": эфир - 7 из 10, скорость 0,08 в секунду.");
					rig.clear();
					expect(helper, server, console, "veldar mana " + anya + " set 4", "[Наследие] " + anya + ": эфир - 4 из 10.");
					helper.assertValueEqual(ManaService.centi(p), 400, Component.literal("set"));
					helper.assertValueEqual(rig.payloads().getLast().centi(), 400, Component.literal("the client is told"));
					expect(helper, server, console, "veldar mana " + anya + " set 50", "[Наследие] " + anya + ": эфир - 10 из 10.");
					helper.assertValueEqual(ManaService.centi(p), 1000, Component.literal("set is cut to the reserve"));
					expect(helper, server, console, "veldar mana " + anya + " add -3", "[Наследие] " + anya + ": эфир - 7 из 10.");
					expect(helper, server, console, "veldar mana " + anya + " add -30", "[Наследие] " + anya + ": эфир - 0 из 10.");
					helper.assertValueEqual(ManaService.centi(p), 0, Component.literal("add is cut to 0"));
					expect(helper, server, console, "veldar mana " + anya + " add 2", "[Наследие] " + anya + ": эфир - 2 из 10.");
					// The numbers are units up to the code cap: units x 100 would wrap in an int, and 21474837 would empty the flask
					for (String bad : List.of("set 21474837", "add 21474837", "add -21474837", "set 121", "add 121", "add -121", "set -1")) {
						TestUtil.Reply refused = TestUtil.command(server, console, "veldar mana " + anya + " " + bad);
						helper.assertTrue(!refused.succeeded(), bad + " is refused: " + refused);
						helper.assertValueEqual(ManaService.centi(p), 200, Component.literal(bad + " changes nothing"));
					}
					expect(helper, server, console, "veldar mana " + anya + " add 120", "[Наследие] " + anya + ": эфир - 10 из 10.");
					expect(helper, server, console, "veldar mana " + anya + " add -120", "[Наследие] " + anya + ": эфир - 0 из 10.");
					expect(helper, server, console, "veldar mana " + anya + " set 120", "[Наследие] " + anya + ": эфир - 10 из 10.");
					expect(helper, server, console, "veldar mana " + anya + " full", "[Наследие] " + anya + ": эфир - 10 из 10.");
					expect(helper, server, console, "veldar mana " + anya + " reserve", "[Наследие] " + anya + ": резерв - 10 (основа 10, вещи 0, рост 0, залог 0).");
					p.getInventory().setItem(1, ManaTestUtil.tiered(helper, "great_serpent", p.nameAndId(), 1, 2));
					expect(helper, server, console, "veldar mana " + anya + " reserve", "[Наследие] " + anya + ": резерв - 16 (основа 10, вещи 6, рост 0, залог 0).");
					ManaService.set(p, 704);
					expect(helper, server, console, "veldar mana " + anya + "", "[Наследие] " + anya + ": эфир - 7,04 из 16, скорость 0,10 в секунду.");
					// The player themself, without a name; an admin of the player's own source
					expect(helper, server, admin(p), "veldar mana", "[Наследие] " + anya + ": эфир - 7,04 из 16, скорость 0,10 в секунду.");

					NameAndId gone = TestUtil.known(server);
					TestUtil.Reply offline = TestUtil.command(server, console, "veldar mana " + gone.name());
					helper.assertTrue(!offline.succeeded() && offline.lines().getFirst().equals("Игрок " + gone.name() + " не в сети."), "offline: " + offline);
					TestUtil.Reply console2 = TestUtil.command(server, console, "veldar mana");
					helper.assertTrue(!console2.succeeded() && console2.lines().getFirst().startsWith("Из консоли укажи ник:"), "console without a name: " + console2);
				} finally {
					connected.leave();
				}
			}
		}, "great_serpent");
		helper.succeed();
	}

	private static void expect(GameTestHelper helper, MinecraftServer server, CommandSourceStack source, String command, String... lines) {
		helper.assertValueEqual(TestUtil.command(server, source, command), new TestUtil.Reply(true, List.of(lines)), Component.literal(command));
	}

}
