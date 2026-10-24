package dev.veldar.test;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.players.NameAndId;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.entity.FakePlayer;
import net.fabricmc.fabric.api.gametest.v1.GameTest;

import dev.veldar.artifact.Grant;
import dev.veldar.combat.CombatClock;
import dev.veldar.data.HearthData;
import dev.veldar.mana.ManaService;
import dev.veldar.net.ManaPayload;

/**
 * The flags of the Ether payload that the flask draws from (0.2.5): the drop's tick (only the coalesced message of the drops,
 * never a press and never a regeneration reminder), the Hearth's x3 (a state: on while it applies, off when the player steps
 * out or the combat clock silences it, told by the once-a-second pass), the bed's warmth as before, and the second wind's bit
 * that nothing sets until 0.3.5 but the flask already reads. A spend carries no drip flag; no flag leaks into the state bits.
 */
public class ManaFlagsGameTest {
	private static final Identifier HEAVY_HIT = TestUtil.id("heavy_hit");
	private static final String HIT = "hit_taken";

	private static NameAndId fakeOwner() {
		return TestUtil.player();
	}

	/** The drops' message is flagged spent and drip; a press's is spent only; a reminder of the regeneration is neither. */
	@GameTest
	public void onlyTheDropsCarryTheDripFlag(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			FakePlayer p = ManaTestUtil.survivor(helper);
			p.setItemSlot(EquipmentSlot.CHEST, TestUtil.master(helper, "iron_heart", p.nameAndId(), 1));
			try (ManaTestUtil.Rig rig = new ManaTestUtil.Rig()) {
				ManaService.fill(p);
				rig.advance(40);
				rig.clear();
				ManaService.drip(p, HEAVY_HIT, HIT);
				helper.assertValueEqual(rig.sent.size(), 1, Component.literal("the drop is told"));
				ManaPayload drop = rig.sent.getFirst().payload();
				helper.assertTrue(drop.spent() && drop.drip(), "spent and drip: " + drop);
				helper.assertValueEqual(drop.flags(), (byte) (ManaPayload.FLAG_SPENT | ManaPayload.FLAG_DRIP), Component.literal("and nothing else"));

				// The drops that wait for the second go out flagged the same way
				for (int i = 0; i < 3; i++) ManaService.drip(p, HEAVY_HIT, HIT);
				rig.clear();
				rig.second(p);
				helper.assertValueEqual(rig.sent.size(), 1, Component.literal("the rest in the next second"));
				helper.assertTrue(rig.sent.getFirst().payload().drip() && rig.sent.getFirst().payload().spent(), "the waiting ones: spent and drip");

				// A press' spend is spent and not drip
				rig.clear();
				ManaService.spend(p, 100, HEAVY_HIT);
				helper.assertValueEqual(rig.sent.getFirst().payload().flags(), ManaPayload.FLAG_SPENT, Component.literal("a spend is only spent"));
				helper.assertFalse(rig.sent.getFirst().payload().drip(), "no drip on a press");

				// The reminder every 100 ticks while the flask is not full, and a command: neither
				rig.clear();
				rig.advance(120);
				ManaService.pass(p);
				helper.assertValueEqual(rig.sent.size(), 1, Component.literal("the reminder"));
				helper.assertValueEqual(rig.sent.getFirst().payload().flags(), (byte) 0, Component.literal("plain"));
				rig.clear();
				ManaService.set(p, 300);
				helper.assertValueEqual(rig.sent.getFirst().payload().flags(), (byte) 0, Component.literal("a command is plain too"));
			} finally {
				ManaTestUtil.done(p);
			}
		}, "iron_heart");
		helper.succeed();
	}

	/** The Hearth's x3 is a flag that follows the place: on inside the 24 blocks, off outside, off while the combat clock runs. */
	@GameTest
	public void theHearthFlagFollowsThePlaceAndTheCombatClock(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		TestUtil.withHearth(helper, () -> {
			BlockPos hearth = helper.absolutePos(new BlockPos(2, 2, 2));
			HearthData.get(server).set(GlobalPos.of(helper.getLevel().dimension(), hearth), Grant.of(fakeOwner()));
			Vec3 centre = Vec3.atCenterOf(hearth);
			Map<UUID, Long> combat = CombatClock.snapshot();
			FakePlayer p = ManaTestUtil.survivor(helper);
			try (ManaTestUtil.Rig rig = new ManaTestUtil.Rig()) {
				p.snapTo(centre.x + 80.0, centre.y, centre.z);
				ManaService.fill(p);
				rig.clear();
				rig.second(p);
				helper.assertTrue(rig.sent.isEmpty(), "far from the Hearth with a full flask: quiet");

				p.snapTo(centre.x + 3.0, centre.y, centre.z);
				rig.second(p);
				helper.assertValueEqual(rig.sent.size(), 1, Component.literal("a step into the Hearth is told"));
				helper.assertTrue(rig.sent.getFirst().payload().hearth() && rig.sent.getFirst().payload().rateCentiPerSec() == 24, "the flag, with the rate: " + rig.sent.getFirst().payload());
				rig.second(p);
				helper.assertValueEqual(rig.sent.size(), 1, Component.literal("and then nothing"));

				// The combat clock silences the places: the rate falls back and so does the flag
				CombatClock.start(p);
				rig.second(p);
				helper.assertValueEqual(rig.sent.size(), 2, Component.literal("combat is told"));
				helper.assertFalse(rig.sent.getLast().payload().hearth(), "no x3 in combat: " + rig.sent.getLast().payload());
				CombatClock.clear(p);
				rig.second(p);
				helper.assertTrue(rig.sent.getLast().payload().hearth(), "and back when the clock is out");

				p.snapTo(centre.x + 80.0, centre.y, centre.z);
				rig.second(p);
				helper.assertFalse(rig.sent.getLast().payload().hearth(), "out of the 24 blocks: off");
				helper.assertValueEqual(rig.sent.getLast().payload().flags(), (byte) 0, Component.literal("a plain payload again"));
			} finally {
				CombatClock.restore(combat);
				ManaTestUtil.done(p);
			}
		});
		helper.succeed();
	}

	/** The flags are distinct bits: the second wind's is reserved for 0.3.5 and set by nothing now. */
	@GameTest
	public void flagsAreDistinctBitsAndTheSecondWindIsNotSet(GameTestHelper helper) {
		List<Byte> bits = List.of(ManaPayload.FLAG_SPENT, ManaPayload.FLAG_BED_WARM, ManaPayload.FLAG_SECOND_WIND, ManaPayload.FLAG_DRIP, ManaPayload.FLAG_HEARTH);
		int all = 0;
		for (byte bit : bits) {
			helper.assertTrue(Integer.bitCount(bit) == 1 && (all & bit) == 0, "one bit each, none shared: " + bits);
			all |= bit;
		}
		ManaPayload everything = new ManaPayload(1, 2, 3, (byte) 0, (byte) all);
		helper.assertTrue(everything.spent() && everything.bedWarm() && everything.secondWind() && everything.drip() && everything.hearth(), "every reader sees its bit");
		ManaPayload none = new ManaPayload(1, 2, 3, (byte) 0, (byte) 0);
		helper.assertFalse(none.spent() || none.bedWarm() || none.secondWind() || none.drip() || none.hearth(), "and none when nothing is set");
		helper.assertValueEqual(TestUtil.streamRoundTrip(ManaPayload.STREAM_CODEC, everything), everything, Component.literal("all of them survive the wire"));
		helper.succeed();
	}
}
