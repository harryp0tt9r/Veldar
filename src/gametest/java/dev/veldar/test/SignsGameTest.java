package dev.veldar.test;

import java.util.List;

import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.entity.event.v1.ServerEntityLevelChangeEvents;
import net.fabricmc.fabric.api.gametest.v1.GameTest;

import dev.veldar.net.SignsPayload;
import dev.veldar.sign.Sign;
import dev.veldar.sign.SignIds;
import dev.veldar.sign.SignService;
import dev.veldar.starfall.CatchFall;
import dev.veldar.trail.Mark;
import dev.veldar.trail.TrailMemory;

/**
 * The signs row's server side (0.2.5, docs/MASTER_POWERS.md «Свои знаки», docs/dev/MANA_CORE.md «Sign row»): what hangs on a
 * player, in the order it came, told to his own client alone in one payload on every change, at login, after a respawn and
 * after a change of world, and dropped when he leaves. The ring counts its time from the clock of the signs; a ring that ran
 * out is taken off by the sweep. The owners' signs (the Набат edge, «Выручаю», «Долг Ложа») are in TocsinGameTest, the
 * «Падучих: N» in CatchFallGameTest and here.
 */
public class SignsGameTest {
	private static final Identifier A = TestUtil.id("test_sign_a");
	private static final Identifier B = TestUtil.id("test_sign_b");

	/** A sign is added in arrival order, set again in place, changed by number alone and taken off; a set that changes nothing sends nothing. */
	@GameTest
	public void signsKeepTheirOrderAndNothingIsSentTwice(GameTestHelper helper) {
		long[] now = {1000};
		try (SignTestUtil.Rig rig = new SignTestUtil.Rig(server -> now[0])) {
			TestUtil.Connected c = TestUtil.connect(helper);
			ServerPlayer p = c.player();
			try {
				rig.clear();
				helper.assertTrue(SignService.set(p, A, 160, 160, 7), "the first sign is new");
				helper.assertValueEqual(rig.row(p), List.of(new Sign(A, 160, 160, 7)), Component.literal("the row after the first"));
				helper.assertTrue(SignService.set(p, B, 3), "the second");
				helper.assertValueEqual(rig.row(p), List.of(new Sign(A, 160, 160, 7), new Sign(B, 0, 0, 3)), Component.literal("in the order they came"));

				int payloads = rig.to(p).size();
				helper.assertFalse(SignService.set(p, A, 160, 160, 7), "the same again");
				helper.assertFalse(SignService.set(p, B, 3), "and the same, no ring");
				helper.assertValueEqual(rig.to(p).size(), payloads, Component.literal("nothing was sent for them"));

				helper.assertTrue(SignService.number(p, A, 11), "a new number");
				helper.assertValueEqual(rig.row(p), List.of(new Sign(A, 160, 160, 11), new Sign(B, 0, 0, 3)), Component.literal("A keeps its place and its ring"));
				helper.assertFalse(SignService.number(p, A, 11), "the same number");
				helper.assertFalse(SignService.number(p, TestUtil.id("not_there"), 5), "a sign that is not on");

				// A sign set again keeps its place even when it changes
				helper.assertTrue(SignService.set(p, A, 160, 100, Sign.NO_NUMBER), "A changed");
				helper.assertValueEqual(rig.row(p).stream().map(Sign::id).toList(), List.of(A, B), Component.literal("still first"));
				helper.assertFalse(rig.row(p).getFirst().hasNumber(), "without a number now");

				helper.assertTrue(SignService.remove(p, A), "A taken off");
				helper.assertValueEqual(rig.row(p), List.of(new Sign(B, 0, 0, 3)), Component.literal("B is first now"));
				helper.assertFalse(SignService.remove(p, A), "and not twice");
				SignService.set(p, A, 5);
				helper.assertValueEqual(rig.row(p).stream().map(Sign::id).toList(), List.of(B, A), Component.literal("a sign that comes back is last"));
				SignService.clear(p);
				helper.assertValueEqual(rig.row(p), List.of(), Component.literal("cleared"));
			} finally {
				c.leave();
			}
		}
		helper.succeed();
	}

	/** The ring counts down on the clock of the signs: the remaining ticks follow it, and a set with the same end sends nothing. */
	@GameTest
	public void theRingFollowsTheClock(GameTestHelper helper) {
		long[] now = {5000};
		try (SignTestUtil.Rig rig = new SignTestUtil.Rig(server -> now[0])) {
			TestUtil.Connected c = TestUtil.connect(helper);
			ServerPlayer p = c.player();
			try {
				rig.clear();
				SignService.set(p, A, 100, 100, 4);
				now[0] += 40;
				helper.assertValueEqual(SignService.signs(p).getFirst().remaining(), 60, Component.literal("60 left after 40 ticks"));
				helper.assertFalse(SignService.set(p, A, 100, 60, 4), "the owner says the same end: nothing sent");
				helper.assertFalse(SignService.set(p, A, 100, 59, 4), "within two ticks it is the same sign");
				helper.assertTrue(SignService.set(p, A, 100, 80, 4), "the end moved: told");
				helper.assertValueEqual(rig.row(p).getFirst().remaining(), 80, Component.literal("with the time left now"));
				helper.assertTrue(SignService.set(p, A, 200, 80, 4), "another whole time is another ring");
				// More left than the whole is cut to the whole
				SignService.set(p, B, 50, 500, Sign.NO_NUMBER);
				helper.assertValueEqual(SignService.signs(p).get(1).remaining(), 50, Component.literal("cut to the whole"));
			} finally {
				c.leave();
			}
		}
		helper.succeed();
	}

	/** A ring that ran out is taken off by the sweep, and the client told once; a sign with no ring stays. */
	@GameTest
	public void aRunOutRingIsTakenOff(GameTestHelper helper) {
		long[] now = {9000};
		try (SignTestUtil.Rig rig = new SignTestUtil.Rig(server -> now[0])) {
			TestUtil.Connected c = TestUtil.connect(helper);
			ServerPlayer p = c.player();
			try {
				SignService.set(p, A, 40, 40, Sign.NO_NUMBER);
				SignService.set(p, B, 7);
				rig.clear();
				now[0] += 39;
				SignService.sweep(helper.getLevel().getServer());
				helper.assertTrue(SignService.has(p, A), "one tick left: still on");
				helper.assertValueEqual(rig.to(p).size(), 0, Component.literal("nothing told"));
				now[0] += 1;
				SignService.sweep(helper.getLevel().getServer());
				helper.assertFalse(SignService.has(p, A), "run out: off");
				helper.assertTrue(SignService.has(p, B), "the one with no ring stays");
				helper.assertValueEqual(rig.row(p), List.of(new Sign(B, 0, 0, 7)), Component.literal("the client is told"));
				helper.assertValueEqual(rig.to(p).size(), 1, Component.literal("once"));
			} finally {
				c.leave();
			}
		}
		helper.succeed();
	}

	/**
	 * The sweep on the real scheduler and the real clock, with no rig and nothing called by hand: a sign with a ring of 20 ticks is taken
	 * off by the scheduler's own round within two seconds of its end, and a sign with no ring stays. Deleting the task, or slowing it
	 * to a round every few seconds, leaves the sign on. In the batch of its own with the other real-clock tests (EtherRiteGameTest): the
	 * tests of this class sweep on clocks of their own, one step at a time, and would take this sign off early.
	 */
	@GameTest(maxTicks = 80, environment = "veldar-test:real_clock")
	public void theSweepRunsOnTheRealScheduler(GameTestHelper helper) {
		TestUtil.Connected c = TestUtil.connect(helper);
		ServerPlayer p = c.player();
		SignService.set(p, A, 20, 20, Sign.NO_NUMBER);
		SignService.set(p, B, 7);
		helper.assertTrue(SignService.has(p, A) && SignService.has(p, B), "both are on");
		helper.runAfterDelay(45, () -> {
			try {
				helper.assertFalse(SignService.has(p, A), "the ring ran out and the scheduler's sweep took the sign off");
				helper.assertTrue(SignService.has(p, B), "the sign with no ring stays");
				helper.assertValueEqual(SignService.signs(p), List.of(new Sign(B, 0, 0, 7)), Component.literal("what is left"));
			} finally {
				SignService.clear(p);
				c.leave();
			}
			helper.succeed();
		});
	}

	/** The payload goes to the one whose signs they are, and to nobody else. */
	@GameTest
	public void payloadGoesOnlyToTheOwner(GameTestHelper helper) {
		try (SignTestUtil.Rig rig = new SignTestUtil.Rig()) {
			TestUtil.Connected owner = TestUtil.connect(helper);
			TestUtil.Connected other = TestUtil.connect(helper);
			try {
				rig.clear();
				SignService.set(owner.player(), A, 60, 60, 2);
				helper.assertValueEqual(rig.to(owner.player()).size(), 1, Component.literal("the owner is told"));
				helper.assertValueEqual(rig.to(other.player()).size(), 0, Component.literal("the other one is not"));
				helper.assertValueEqual(rig.sent.size(), 1, Component.literal("nobody else was told either"));
				helper.assertTrue(rig.row(other.player()).isEmpty() && SignService.signs(other.player()).isEmpty(), "and has no signs");
			} finally {
				owner.leave();
				other.leave();
			}
		}
		helper.succeed();
	}

	/**
	 * The row is told at login (also an empty one), after a respawn (a death sheds every sign, a return from the End keeps them) and
	 * after a change of world, and dropped when the player leaves.
	 */
	@GameTest
	@SuppressWarnings("removal") // the mock player is the only ServerPlayer that PlayerList.respawn accepts here
	public void loginRespawnWorldChangeAndLeave(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		try (SignTestUtil.Rig rig = new SignTestUtil.Rig()) {
			TestUtil.Connected c = TestUtil.connect(helper);
			ServerPlayer p = c.player();
			helper.assertValueEqual(rig.to(p), List.of(new SignsPayload(List.of())), Component.literal("login: an empty row is told"));
			ServerPlayer fresh = null;
			ServerPlayer back = null;
			ServerPlayer mock = helper.makeMockServerPlayerInLevel();
			try {
				SignService.set(p, A, 80, 80, 1);
				rig.clear();
				ServerLevel nether = server.getLevel(Level.NETHER);
				ServerEntityLevelChangeEvents.AFTER_PLAYER_CHANGE_LEVEL.invoker().afterChangeLevel(p, helper.getLevel(), nether);
				helper.assertValueEqual(rig.to(p).size(), 1, Component.literal("a change of world tells the row"));
				helper.assertValueEqual(rig.row(p), List.of(new Sign(A, 80, 80, 1)), Component.literal("the same signs"));

				SignService.set(mock, B, 5);
				rig.clear();
				fresh = server.getPlayerList().respawn(mock, false, Entity.RemovalReason.KILLED);
				helper.assertValueEqual(rig.row(fresh), List.of(), Component.literal("a death sheds every sign"));
				helper.assertFalse(SignService.has(fresh, B), "and the server forgot them");
				SignService.set(fresh, B, 6);
				rig.clear();
				back = server.getPlayerList().respawn(fresh, true, Entity.RemovalReason.CHANGED_DIMENSION);
				fresh = null;
				helper.assertValueEqual(rig.row(back), List.of(new Sign(B, 0, 0, 6)), Component.literal("a return from the End keeps them and tells them"));
			} finally {
				ServerPlayer listed = back != null ? back : fresh != null ? fresh : mock;
				listed.getInventory().clearContent();
				server.getPlayerList().remove(listed);
				helper.assertFalse(SignService.has(listed, B), "a player who left has no signs");
			}
			SignService.set(p, A, 3);
			c.leave();
			helper.assertFalse(SignService.has(p, A), "the leave drops his signs");
			helper.assertTrue(SignService.signs(p).isEmpty(), "nothing is kept for him");
		}
		helper.succeed();
	}

	// The payload on the wire: ring, number, order; more than sixteen are cut
	@GameTest
	public void payloadSurvivesTheWire(GameTestHelper helper) {
		SignsPayload six = new SignsPayload(List.of(new Sign(SignIds.TOCSIN, 160, 120, 12), new Sign(SignIds.TOCSIN_RESCUE, 40, 40, Sign.NO_NUMBER),
			new Sign(SignIds.LODGE_DEBT, 12000, 11990, 2), new Sign(SignIds.CATCH_FALL, 0, 0, 3), new Sign(A, 0, 0, 0), new Sign(B, 5, 0, Sign.NO_NUMBER)));
		helper.assertValueEqual(TestUtil.streamRoundTrip(SignsPayload.STREAM_CODEC, six), six, Component.literal("six signs"));
		helper.assertValueEqual(TestUtil.streamRoundTrip(SignsPayload.STREAM_CODEC, new SignsPayload(List.of())), new SignsPayload(List.of()), Component.literal("none"));
		List<Sign> many = new java.util.ArrayList<>();
		for (int i = 0; i < 20; i++) many.add(new Sign(TestUtil.id("many_" + i), 0, 0, i));
		helper.assertValueEqual(new SignsPayload(many).signs().size(), SignsPayload.MAX_SIGNS, Component.literal("cut to the most the wire takes"));
		helper.assertValueEqual(new Sign(A, 100, 500, -9), new Sign(A, 100, 100, Sign.NO_NUMBER), Component.literal("the sign keeps itself in bounds"));
		helper.succeed();
	}

	// The sprite and the name of a sign come from its id: any power's sign follows the same path
	@GameTest
	public void spriteAndNameComeFromTheId(GameTestHelper helper) {
		Sign bell = new Sign(SignIds.TOCSIN, 160, 160, 1);
		helper.assertValueEqual(bell.sprite(), Identifier.fromNamespaceAndPath("veldar", "sign/tocsin"), Component.literal("the sprite"));
		helper.assertValueEqual(bell.nameKey(), "sign.veldar.tocsin", Component.literal("the name's key"));
		helper.assertValueEqual(new Sign(Identifier.fromNamespaceAndPath("other", "thing"), 0, 0, 1).sprite(), Identifier.fromNamespaceAndPath("other", "sign/thing"),
			Component.literal("a sign of another namespace"));
		helper.assertValueEqual(Component.translatable(bell.nameKey()).getString(), "Набат", Component.literal("named in Russian"));
		helper.assertValueEqual(Component.translatable(new Sign(SignIds.CATCH_FALL, 0, 0, 1).nameKey()).getString(), "Падучих", Component.literal("the star"));
		helper.succeed();
	}

	/**
	 * «Падучих: N» follows the marks: N when they are placed, one less when one fades, off at none; a mark that runs out by itself
	 * is noticed by the pass of every second (the real clock here), so the sign never says three of a star that is gone.
	 */
	@GameTest(maxTicks = 120)
	public void theStarSignFollowsTheMarks(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		TestUtil.Connected c = TestUtil.connect(helper);
		ServerPlayer p = c.player();
		List<Mark> saved = TrailMemory.snapshot();
		Vec3 at = helper.absoluteVec(new Vec3(6.5, 1, 6.5));
		Mark first = CatchFall.place(p, at, false);
		Mark second = CatchFall.place(p, at.add(3, 0, 0), true);
		helper.assertValueEqual(SignService.signs(p), List.of(new Sign(SignIds.CATCH_FALL, 0, 0, 2)), Component.literal("two stars"));
		TrailMemory.fade(first);
		CatchFall.syncSign(p);
		helper.assertValueEqual(SignService.signs(p), List.of(new Sign(SignIds.CATCH_FALL, 0, 0, 1)), Component.literal("one fewer"));
		TrailMemory.fade(second);
		CatchFall.syncSign(p);
		helper.assertTrue(SignService.signs(p).isEmpty(), "none: no sign");
		// A short-lived star: only the pass of every second can notice it going
		TrailMemory.place(helper.getLevel(), p.getUUID(), SignIds.CATCH_FALL, "small", at, 10);
		CatchFall.syncSign(p);
		helper.assertValueEqual(SignService.signs(p).size(), 1, Component.literal("the short star shows"));
		helper.runAfterDelay(45, () -> {
			try {
				helper.assertTrue(CatchFall.marksOf(p).isEmpty(), "the mark ran out");
				helper.assertFalse(SignService.has(p, SignIds.CATCH_FALL), "and the sign went with it, with no placing to tell it");
			} finally {
				TrailMemory.restore(saved);
				c.leave();
			}
			helper.succeed();
		});
	}
}
