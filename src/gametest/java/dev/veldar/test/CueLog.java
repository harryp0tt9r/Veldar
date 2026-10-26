package dev.veldar.test;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.ToLongFunction;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import dev.veldar.text.Cues;
import dev.veldar.text.Cues.Cue;

/**
 * The cues that were played while it was open, as (player, cue) in order: a recorder on Cues. A cue the rate limit held back
 * is not recorded, as it is not heard. open() keeps the real clock (the game tick), so the limit applies as in play; free()
 * moves the clock on by a whole window at every look, so nothing is held back and a test can ask for the same cue twice in
 * one tick. Close it (try-with-resources) to put back the recorder and the clock that were there.
 */
public final class CueLog implements AutoCloseable {
	public record Played(ServerPlayer player, Cue cue) {
	}

	private final List<Played> played = new ArrayList<>();
	private final BiConsumer<ServerPlayer, Cue> beforeRecorder;
	private final ToLongFunction<MinecraftServer> beforeClock;
	private long free;

	private CueLog(boolean unlimited) {
		this.beforeRecorder = Cues.setRecorder((player, cue) -> played.add(new Played(player, cue)));
		this.beforeClock = Cues.setClock(unlimited ? server -> free += Cues.WINDOW : null);
	}

	private static CueLog global;

	/**
	 * The log every test shares, opened on first use and never closed: a free-running clock, so a test that asks for the same
	 * cue twice in a tick hears both. A test that wants the rate limit, or a log of its own, opens its own (it takes over
	 * the recorder while it is open and gives it back).
	 */
	public static CueLog global() {
		if (global == null) global = new CueLog(true);
		return global;
	}

	// What this player heard since the last call to this method for him, in order; forgets it
	public static List<Cue> heard(ServerPlayer player) {
		CueLog log = global();
		List<Cue> out = log.of(player);
		log.played.removeIf(p -> p.player() == player);
		return out;
	}

	// Real clock: the rate limit applies
	public static CueLog open() {
		global();
		return new CueLog(false);
	}

	// A free-running clock: the rate limit never holds a cue back
	public static CueLog free() {
		global();
		return new CueLog(true);
	}

	public List<Played> all() {
		return List.copyOf(played);
	}

	// The cues this player heard, in order
	public List<Cue> of(ServerPlayer player) {
		return played.stream().filter(p -> p.player() == player).map(Played::cue).toList();
	}

	public long count(ServerPlayer player, Cue cue) {
		return of(player).stream().filter(c -> c == cue).count();
	}

	public void clear() {
		played.clear();
	}

	@Override
	public void close() {
		Cues.setRecorder(beforeRecorder);
		Cues.setClock(beforeClock);
	}
}
