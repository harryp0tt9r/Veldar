package dev.veldar.data;

import java.util.EnumMap;
import java.util.Map;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import dev.veldar.power.DispatchReport;
import dev.veldar.power.Loadout;
import dev.veldar.protect.ProtectionNotice;
import dev.veldar.serpent.Bindweed;
import dev.veldar.text.Cues;

/**
 * Per-player state that lives as long as the player entity and its respawns (attachment veldar:runtime: not saved,
 * copied on death, gone on relog). Mutable and server thread only: the cached loadout (0.1.9), the key press throttle,
 * the admin deny hint timer and the last dispatch (0.1.10), the protection notice throttle (0.1.12), the cue rate limit, the last hit as the
 * end of the damage chain saw it and the lock of the heavy-hit rider (0.2.6). Times are server
 * tick counts, which start over from 0 when an integrated server is reopened in the same JVM, so a time in the future
 * counts as long past.
 */
public final class RuntimeState {
	private @Nullable Loadout loadout;
	private boolean loadoutDirty = true;
	// The registry generation the loadout was built at (LoadoutService)
	private long loadoutGeneration = -1;
	private int loadoutBuilds;

	// Key presses: the start of the throttle window, the presses in it, every press let through (tests)
	private long pressWindowStart;
	private int pressesInWindow;
	private int pressesAccepted;
	private static final int ABILITY_BURST = 6;
	private int abilityBudget = ABILITY_BURST;
	private int lastAbilityRequest;
	// When the admin deny hint went out last, -1 before the first
	private long denyHintTick = -1;
	private @Nullable DispatchReport lastReport;
	// Protection notices: when the last one went out (-1 before the first), its kind and how many went out (tests)
	private long noticeTick = -1;
	private ProtectionNotice.@Nullable Kind lastNotice;
	private int noticesSent;
	// When each cue went to the player last (Cues): the window of its rate limit
	private final Map<Cues.Cue, Long> cueTicks = new EnumMap<>(Cues.Cue.class);
	// The last hit the damage chain finished with (Tocsin.observe): the damage that will be taken and the health and
	// absorption it meets; taken once by the death node, so a stale hit never gives a debt to a later death
	private boolean strikePending;
	private float strikeDealt;
	private float strikeLife;
	// The server tick the heavy-hit rider is locked until; 0 before the first cut
	private long heavyHitLockEnd;
	private Bindweed.@Nullable Session bindweed;
	private int adderChargeEnd;
	private @Nullable UUID adderSession;

	public @Nullable UUID adderSession() {
		return adderSession;
	}

	public UUID getOrCreateAdderSession() {
		if (adderSession == null) adderSession = UUID.randomUUID();
		return adderSession;
	}

	public void invalidateAdderSession() {
		adderSession = null;
		adderChargeEnd = 0;
	}

	public int adderChargeEnd() {
		return adderChargeEnd;
	}

	public void adderChargeEnd(int end) {
		this.adderChargeEnd = end;
	}

	public Bindweed.@Nullable Session bindweed() {
		return bindweed;
	}

	public void bindweed(Bindweed.@Nullable Session session) {
		this.bindweed = session;
	}

	public @Nullable Loadout loadout() {
		return loadout;
	}

	public boolean loadoutStale(long generation) {
		return loadout == null || loadoutDirty || loadoutGeneration != generation;
	}

	public void markLoadoutDirty() {
		loadoutDirty = true;
	}

	public void setLoadout(Loadout loadout, long generation) {
		this.loadout = loadout;
		this.loadoutGeneration = generation;
		this.loadoutDirty = false;
		this.loadoutBuilds++;
	}

	// How many times the loadout was built for this state (tests)
	public int loadoutBuilds() {
		return loadoutBuilds;
	}

	/**
	 * Lets a press through unless max presses already went through in the window that started at most window ticks ago;
	 * a press past the window opens a new one. True when let through.
	 */
	public boolean admitPress(long now, int window, int max) {
		if (pressesInWindow == 0 || now < pressWindowStart || now - pressWindowStart >= window) {
			pressWindowStart = now;
			pressesInWindow = 0;
		}
		if (pressesInWindow >= max) return false;
		pressesInWindow++;
		pressesAccepted++;
		return true;
	}

	// Opening and clicking can share a tick. Refill one request per tick, independently of power presses.
	public boolean admitAbilityRequest(int tick) {
		int elapsed = tick - lastAbilityRequest;
		lastAbilityRequest = tick;
		abilityBudget += Math.clamp(elapsed, 0, ABILITY_BURST - abilityBudget);
		if (abilityBudget == 0) return false;
		abilityBudget--;
		return true;
	}

	public int pressesAccepted() {
		return pressesAccepted;
	}

	// True (and the timer restarted) when no hint went out in the last window ticks
	public boolean takeDenyHint(long now, int window) {
		if (denyHintTick >= 0 && now >= denyHintTick && now - denyHintTick < window) return false;
		denyHintTick = now;
		return true;
	}

	public @Nullable DispatchReport lastReport() {
		return lastReport;
	}

	public void setLastReport(DispatchReport report) {
		this.lastReport = report;
	}

	// True (and the notice recorded) when no protection notice went out in the last window ticks
	public boolean takeNotice(long now, int window, ProtectionNotice.Kind kind) {
		if (noticeTick >= 0 && now >= noticeTick && now - noticeTick < window) return false;
		noticeTick = now;
		lastNotice = kind;
		noticesSent++;
		return true;
	}

	public ProtectionNotice.@Nullable Kind lastNotice() {
		return lastNotice;
	}

	public int noticesSent() {
		return noticesSent;
	}

	// True (and the tick recorded) when this cue did not go to the player in the last window ticks
	public boolean takeCue(Cues.Cue cue, long now, int window) {
		Long last = cueTicks.get(cue);
		if (last != null && now >= last && now - last < window) return false;
		cueTicks.put(cue, now);
		return true;
	}

	public void noteStrike(float dealt, float life) {
		this.strikePending = true;
		this.strikeDealt = dealt;
		this.strikeLife = life;
	}

	/**
	 * What the hit noted last took beyond the health and absorption the player had, 0 when it left some or when no hit was
	 * noted since the last call; the note is used up.
	 */
	public float takeStrikeExcess() {
		float excess = strikePending ? Math.max(0.0F, strikeDealt - strikeLife) : 0.0F;
		strikePending = false;
		return excess;
	}

	public long heavyHitLockEnd() {
		return heavyHitLockEnd;
	}

	public void lockHeavyHit(long until) {
		this.heavyHitLockEnd = until;
	}
}
