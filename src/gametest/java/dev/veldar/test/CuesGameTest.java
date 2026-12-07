package dev.veldar.test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.resources.Identifier;

import net.fabricmc.fabric.api.gametest.v1.GameTest;

import dev.veldar.power.Ambience;
import dev.veldar.text.Cues;
import dev.veldar.text.Cues.Cue;

// The cues that took the place of the one-line notices (27.10): the sounds, the rate limit, the one-player delivery
public class CuesGameTest {
	// The sound each cue plays: a registered id, a volume and a pitch (the table of the report)
	@GameTest
	public void cuesResolveRegisteredSounds(GameTestHelper helper) {
		Set<Identifier> seen = new HashSet<>();
		for (Cue cue : Cue.values()) {
			Ambience.Sound sound = cue.sound();
			helper.assertTrue(Ambience.resolve(sound.id()).isPresent(), "the sound of " + cue + " exists in the game: " + sound.id());
			helper.assertTrue(sound.volume() > 0.0F && sound.volume() <= 1.0F, "the volume of " + cue + " is a quiet one: " + sound.volume());
			helper.assertTrue(seen.add(sound.id()), "a cue of its own sound: " + cue);
		}
		helper.assertValueEqual(Cue.values().length, 6, Component.literal("the cues"));
		helper.succeed();
	}

	// At most once per WINDOW ticks per player per cue: the tenth tick is a new window, the ninth is not
	@GameTest
	public void rateLimitIsPerPlayerPerCue(GameTestHelper helper) {
		TestUtil.Connected a = TestUtil.connect(helper);
		TestUtil.Connected b = TestUtil.connect(helper);
		long[] now = {1_000};
		try (CueLog log = CueLog.open()) {
			Cues.setClock(server -> now[0]);
			helper.assertTrue(Cues.play(a.player(), Cue.REFUSE), "the first cue is heard");
			helper.assertFalse(Cues.play(a.player(), Cue.REFUSE), "the same cue in the same tick is held back");
			now[0] += Cues.WINDOW - 1;
			helper.assertFalse(Cues.play(a.player(), Cue.REFUSE), "and still at the end of the window");
			helper.assertTrue(Cues.play(b.player(), Cue.REFUSE), "another player is not held back by the first");
			helper.assertTrue(Cues.play(a.player(), Cue.NOT_ENOUGH), "another cue of the same player is not held back");
			now[0] += 1;
			helper.assertTrue(Cues.play(a.player(), Cue.REFUSE), "the window is over");
			helper.assertValueEqual(log.of(a.player()), List.of(Cue.REFUSE, Cue.NOT_ENOUGH, Cue.REFUSE), Component.literal("what a heard"));
			helper.assertValueEqual(log.of(b.player()), List.of(Cue.REFUSE), Component.literal("what b heard"));
			// A clock that goes back (an integrated server reopened) is a new window, not a lasting silence
			now[0] = 5;
			helper.assertTrue(Cues.play(a.player(), Cue.REFUSE), "a clock gone back");
		} finally {
			a.leave();
			b.leave();
		}
		helper.succeed();
	}

	// The sound goes to the one player as a packet of his own connection, at his place, and to nobody else
	@GameTest
	public void cueReachesOnlyThePlayer(GameTestHelper helper) {
		TestUtil.Connected a = TestUtil.connect(helper);
		TestUtil.Connected b = TestUtil.connect(helper);
		try (CueLog log = CueLog.free()) {
			a.sent();
			b.sent();
			for (Cue cue : Cue.values()) {
				helper.assertTrue(Cues.play(a.player(), cue), "played " + cue);
				List<ClientboundSoundPacket> heard = TestUtil.Connected.only(a.sent(), ClientboundSoundPacket.class);
				helper.assertValueEqual(heard.size(), 1, Component.literal("one packet for " + cue));
				ClientboundSoundPacket packet = heard.getFirst();
				helper.assertValueEqual(packet.getSound().value().location(), cue.sound().id(), Component.literal("sound of " + cue));
				helper.assertValueEqual(packet.getVolume(), cue.sound().volume(), Component.literal("volume of " + cue));
				helper.assertValueEqual(packet.getPitch(), cue.sound().pitch(), Component.literal("pitch of " + cue));
				helper.assertTrue(Math.abs(packet.getX() - a.player().getX()) < 1.0, "at the player, " + cue + ": " + packet.getX() + " against " + a.player().getX());
				helper.assertTrue(TestUtil.Connected.only(b.sent(), ClientboundSoundPacket.class).isEmpty(), "nothing for the other player: " + cue);
			}
			helper.assertValueEqual(log.of(a.player()).size(), Cue.values().length, Component.literal("recorded for a"));
			helper.assertTrue(log.of(b.player()).isEmpty(), "nothing recorded for b");
		} finally {
			a.leave();
			b.leave();
		}
		helper.succeed();
	}

	@GameTest
	public void heldBackCueSendsNothing(GameTestHelper helper) {
		TestUtil.Connected a = TestUtil.connect(helper);
		try (CueLog log = CueLog.open()) {
			Cues.play(a.player(), Cue.INTERRUPT);
			a.sent();
			helper.assertFalse(Cues.play(a.player(), Cue.INTERRUPT), "held back");
			helper.assertTrue(TestUtil.Connected.only(a.sent(), ClientboundSoundPacket.class).isEmpty(), "no packet for a cue held back");
			helper.assertValueEqual(log.of(a.player()).size(), 1, Component.literal("one recorded"));
		} finally {
			a.leave();
		}
		helper.succeed();
	}
}
