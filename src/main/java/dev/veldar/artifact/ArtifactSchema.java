package dev.veldar.artifact;

/**
 * Format version of veldar:artifact ("v"). Adding an optional field needs no bump; changing the meaning or shape of a
 * field bumps CURRENT and adds a step here. Reconcile runs upgrade on every touched stack (0.1.8).
 */
public final class ArtifactSchema {
	public static final int CURRENT = 2;

	private ArtifactSchema() {
	}

	// Older data is brought up to CURRENT step by step; data from a newer version is left as it is
	public static ArtifactData upgrade(ArtifactData data) {
		if (data.schema() >= CURRENT) return data;
		// Schema 1 had no selected upgrades. Reconciler then projects an original master's saved choices.
		return data.withSchema(CURRENT);
	}
}
