package dev.veldar.data;

import org.jspecify.annotations.Nullable;

import dev.veldar.power.Loadout;

/**
 * Per-player state that lives as long as the player entity and its respawns (attachment veldar:runtime: not saved,
 * copied on death, gone on relog). Mutable and server thread only. 0.1.9 holds the cached loadout; the press throttle,
 * hint timers and notices join in 0.1.10.
 */
public final class RuntimeState {
	private @Nullable Loadout loadout;
	private boolean loadoutDirty = true;
	// The registry generation the loadout was built at (LoadoutService)
	private long loadoutGeneration = -1;
	private int loadoutBuilds;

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
}
