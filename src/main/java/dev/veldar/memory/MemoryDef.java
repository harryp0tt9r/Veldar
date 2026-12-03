package dev.veldar.memory;

/**
 * How an item remembers: the primary counter, the lang key of its unit, three thresholds and the prefix of the three
 * tier line keys (prefix + "." + tier).
 */
public record MemoryDef(String counter, String unitKey, int t1, int t2, int t3, String tierKeyPrefix) {
	public static final int MAX_TIER = 3;

	// Highest tier k with value >= t_k, 0 below the first threshold
	public int tier(int value) {
		if (value >= t3) return 3;
		if (value >= t2) return 2;
		if (value >= t1) return 1;
		return 0;
	}

	public int threshold(int tier) {
		return switch (tier) {
			case 1 -> t1;
			case 2 -> t2;
			case 3 -> t3;
			default -> 0;
		};
	}

	public String tierKey(int tier) {
		return tierKeyPrefix + "." + tier;
	}
}
