package dev.veldar.memory;

// Keys of veldar:memory counters. Stored as plain strings: never rename a shipped key.
public final class MemoryCounter {
	// Group defaults of player artifacts
	public static final String KILLS = "kills";
	public static final String BLOCKS_MINED = "blocks_mined";
	public static final String HITS_TAKEN = "hits_taken";
	public static final String USES = "uses";

	// Master units (Skript memory)
	public static final String MINUTES_WORN = "minutes_worn";
	public static final String MINUTES_TRAVELLED = "minutes_travelled";
	public static final String FALLS_ABSORBED = "falls_absorbed";
	public static final String ARROWS_LANDED = "arrows_landed";
	public static final String ORES_MINED = "ores_mined";
	public static final String TREES_FELLED = "trees_felled";
	public static final String GROUND_DUG = "ground_dug";
	public static final String JOURNEYS = "journeys";

	private MemoryCounter() {
	}
}
