package dev.veldar.test;

import java.util.List;
import java.util.Map;

import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.gamerules.GameRules;

import net.fabricmc.fabric.api.entity.FakePlayer;
import net.fabricmc.fabric.api.gametest.v1.GameTest;

import dev.veldar.data.ManaGrowth;
import dev.veldar.data.VeldarAttachments;
import dev.veldar.mana.ManaRules;
import dev.veldar.mana.ManaService;
import dev.veldar.rite.EtherRite;
import dev.veldar.rite.EtherRites;

/**
 * What the rites leave on the player (0.2.5, docs/dev/MANA_CORE.md, «Storage, calculation, packets», the Growth row): the
 * four flags in their fixed order, each once, each needing the one before it; the codec that reads data saved by an earlier
 * version and by a later one; the reserve they add to (min(100, 10 + items + rites)); the attachment saved with the player and
 * kept through a death.
 */
public class ManaGrowthGameTest {
	/** The rites go in order, once each; a flag set by hand on a later rite counts for nothing without the earlier ones. */
	@GameTest
	public void ritesGoInOrderAndOnce(GameTestHelper helper) {
		ManaGrowth none = ManaGrowth.EMPTY;
		helper.assertTrue(none.canDo(1) && !none.canDo(2) && !none.canDo(3) && !none.canDo(4), "only the first one at the start");
		helper.assertFalse(none.canDo(0) || none.canDo(5), "there are four");
		helper.assertTrue(none.with(2) == none && none.with(4) == none, "a rite out of order changes nothing");
		ManaGrowth first = none.with(1);
		helper.assertTrue(first.awakening() && !first.saturation(), "the first is set");
		helper.assertFalse(first.canDo(1), "and not twice");
		helper.assertTrue(first.with(1) == first, "the same again changes nothing");
		helper.assertTrue(first.canDo(2) && !first.canDo(3), "the second is next");
		ManaGrowth all = first.with(2).with(3).with(4);
		helper.assertValueEqual(all, new ManaGrowth(true, true, true, true), Component.literal("in order, all four"));
		helper.assertValueEqual(all.done(), 4, Component.literal("four done"));
		helper.assertValueEqual(first.done(), 1, Component.literal("one done"));
		// A flag left on a later rite alone
		ManaGrowth stray = new ManaGrowth(false, true, false, true);
		helper.assertFalse(stray.counts(2) || stray.counts(4), "a later flag without the earlier does not count");
		helper.assertValueEqual(stray.done(), 0, Component.literal("none done"));
		helper.assertTrue(stray.canDo(1) && !stray.canDo(2), "the rite 1 is open, the rite 2 is done by his flag and is no more asked");
		helper.assertTrue(new ManaGrowth(true, false, true, false).counts(1) && !new ManaGrowth(true, false, true, false).counts(3), "a gap cuts the later ones");
		helper.succeed();
	}

	/**
	 * The codec: only the flags that are set are written; data with fewer fields (an earlier version) or more (a later one:
	 * camps, the anchor...) loads, and the later ones are simply not known yet.
	 */
	@GameTest
	public void codecRoundTripsAndToleratesOtherVersions(GameTestHelper helper) {
		for (ManaGrowth growth : List.of(ManaGrowth.EMPTY, new ManaGrowth(true, false, false, false), new ManaGrowth(true, true, true, true), new ManaGrowth(false, true, false, true))) {
			helper.assertValueEqual(TestUtil.nbtRoundTrip(helper, ManaGrowth.CODEC, growth), growth, Component.literal("nbt round trip of " + growth));
		}
		helper.assertValueEqual(ManaGrowth.CODEC.encodeStart(JsonOps.INSTANCE, ManaGrowth.EMPTY).getOrThrow().toString(), "{}", Component.literal("nothing set: nothing written"));
		helper.assertValueEqual(ManaGrowth.CODEC.encodeStart(JsonOps.INSTANCE, new ManaGrowth(true, false, false, false)).getOrThrow().toString(), "{\"awakening\":true}",
			Component.literal("only what is set is written"));
		helper.assertValueEqual(ManaGrowth.CODEC.parse(JsonOps.INSTANCE, JsonParser.parseString("{}")).getOrThrow(), ManaGrowth.EMPTY, Component.literal("an old file with no fields"));
		helper.assertValueEqual(ManaGrowth.CODEC.parse(JsonOps.INSTANCE, JsonParser.parseString("{\"awakening\":true,\"camps\":[1,2],\"anchor\":true,\"particles\":7}")).getOrThrow(),
			new ManaGrowth(true, false, false, false), Component.literal("a later version's fields do not stop an earlier one"));
		helper.succeed();
	}

	/**
	 * The reserve is min(100, 10 + items + rites): 10 and 18 with the rite, 27 with a tier-3 master (9), the cap of 100 stays, and
	 * the rites that count are those in order whose data has a gain (a rite the data does not have adds nothing, a flag out of
	 * order adds nothing).
	 */
	@GameTest
	public void theReserveAddsTheRites(GameTestHelper helper) {
		Map<Integer, EtherRite> shipped = Map.copyOf(EtherRites.all());
		TestUtil.withMasters(helper, () -> {
			FakePlayer p = ManaTestUtil.survivor(helper);
			try {
				helper.assertValueEqual(ManaRules.reserve(p), 10, Component.literal("the birth reserve"));
				p.setAttached(VeldarAttachments.MANA_GROWTH, new ManaGrowth(true, false, false, false));
				helper.assertValueEqual(ManaRules.reserve(p), 18, Component.literal("10 + 8"));
				helper.assertValueEqual(ManaRules.breakdown(p).growth(), 8, Component.literal("in the breakdown too"));
				p.getInventory().setItem(20, ManaTestUtil.tiered(helper, "dry_wind", p.nameAndId(), 1, 3));
				helper.assertValueEqual(ManaRules.reserve(p), 27, Component.literal("10 + 9 of the memory + 8"));

				// Later rites in the data: each adds its gain when it is in order, the cap holds
				EtherRite one = EtherRites.byOrder(1).orElseThrow();
				EtherRites.publish(Map.of(1, one, 2, copy(one, 2, 6), 3, copy(one, 3, 6), 4, copy(one, 4, 90)));
				helper.assertValueEqual(ManaRules.reserve(p), 27, Component.literal("a rite not done adds nothing"));
				p.setAttached(VeldarAttachments.MANA_GROWTH, new ManaGrowth(true, true, true, false));
				helper.assertValueEqual(ManaRules.reserve(p), 10 + 9 + 8 + 6 + 6, Component.literal("three in order"));
				p.setAttached(VeldarAttachments.MANA_GROWTH, new ManaGrowth(true, false, true, true));
				helper.assertValueEqual(ManaRules.reserve(p), 10 + 9 + 8, Component.literal("a flag out of order counts for nothing"));
				p.setAttached(VeldarAttachments.MANA_GROWTH, new ManaGrowth(true, true, true, true));
				helper.assertValueEqual(ManaRules.reserve(p), 100, Component.literal("the cap of 100: 10 + 9 + 8 + 6 + 6 + 90 is more"));
				EtherRites.publish(Map.of());
				helper.assertValueEqual(ManaRules.reserve(p), 19, Component.literal("no rite in the data: no growth"));
				helper.assertValueEqual(Math.round(ManaRules.rate(p) * 1000.0), 107L, Component.literal("and the rate follows the reserve: 0.05 + 0.003 x 19"));
			} finally {
				EtherRites.publish(shipped);
				p.removeAttached(VeldarAttachments.MANA_GROWTH);
				ManaTestUtil.done(p);
			}
		}, "dry_wind");
		helper.succeed();
	}

	private static EtherRite copy(EtherRite rite, int order, int gain) {
		return new EtherRite(TestUtil.id("test_" + order), order, gain, rite.holdTicks(), rite.breakDistance(), rite.pattern());
	}

	/** The attachment is saved with the player and kept through a death: the reserve is still 18 after the respawn. */
	@GameTest
	@SuppressWarnings("removal") // the mock player is the only ServerPlayer that PlayerList.respawn accepts here
	public void theFlagSurvivesDeath(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		GameRules rules = server.getGameRules();
		boolean before = rules.get(GameRules.KEEP_INVENTORY);
		helper.assertTrue(VeldarAttachments.MANA_GROWTH.isPersistent(), "saved with the player");
		helper.assertTrue(VeldarAttachments.MANA_GROWTH.copyOnDeath(), "copied on death");
		helper.assertValueEqual(VeldarAttachments.MANA_GROWTH.identifier(), TestUtil.id("mana_growth"), Component.literal("its id"));
		ServerPlayer player = helper.makeMockServerPlayerInLevel();
		ServerPlayer fresh = null;
		try (ManaTestUtil.Rig rig = new ManaTestUtil.Rig()) {
			rules.set(GameRules.KEEP_INVENTORY, true, server);
			player.setAttached(VeldarAttachments.MANA_GROWTH, new ManaGrowth(true, false, false, false));
			helper.assertValueEqual(ManaRules.reserve(player), 18, Component.literal("18 before"));
			fresh = server.getPlayerList().respawn(player, false, Entity.RemovalReason.KILLED);
			helper.assertTrue(fresh != player, "a new entity");
			helper.assertTrue(VeldarAttachments.growth(fresh).awakening(), "the flag came over to the new one");
			helper.assertValueEqual(ManaRules.reserve(fresh), 18, Component.literal("the reserve is untouched by the death"));
			helper.assertValueEqual(ManaService.centi(fresh), 900, Component.literal("the Ether is half the reserve, rounded up"));
		} finally {
			rules.set(GameRules.KEEP_INVENTORY, before, server);
			ServerPlayer listed = fresh != null ? fresh : player;
			listed.getInventory().clearContent();
			listed.removeAttached(VeldarAttachments.MANA_GROWTH);
			server.getPlayerList().remove(listed);
			ManaService.forget(listed);
		}
		helper.succeed();
	}

	/** A player who relogs keeps the rite: the data written at leave is what is read at the next login. */
	@GameTest
	public void theFlagSurvivesARelog(GameTestHelper helper) {
		try (ManaTestUtil.Rig rig = new ManaTestUtil.Rig()) {
			TestUtil.Connected c = TestUtil.connect(helper);
			c.player().setAttached(VeldarAttachments.MANA_GROWTH, new ManaGrowth(true, false, false, false));
			TestUtil.Connected back = ManaTestUtil.relog(helper, c);
			try {
				helper.assertTrue(VeldarAttachments.growth(back.player()).awakening(), "the flag is there after the relog");
				helper.assertValueEqual(ManaRules.reserve(back.player()), 18, Component.literal("and so is the reserve"));
			} finally {
				back.player().removeAttached(VeldarAttachments.MANA_GROWTH);
				back.leave();
			}
		}
		helper.succeed();
	}
}
