package dev.veldar.rite.crucible;

import java.util.function.IntSupplier;

enum CrucibleFlaw {
	DROP,
	SENSITIVES,
	BLIGHT,
	SPOILED_OPAL,
	NONE;

	static final int ROLL_BOUND = 10_000;

	static CrucibleFlaw roll(CrucibleRiteCatalog.Definition definition, int stability, IntSupplier random) {
		boolean tuning = definition.tuning() != null;
		int threshold = tuning ? 85 : definition.requiredStage() == 1 ? 60 : 75;
		int chance = Math.ceilDiv(Math.max(0, threshold - stability), 4);
		if (chance == 0) return NONE;
		int roll = random.getAsInt();
		if (roll >= chance * 100) return NONE;
		int outcome = roll % 100;
		if (threshold == 60) return outcome < 50 ? DROP : SENSITIVES;
		if (!tuning) return outcome < 34 ? DROP : outcome < 67 ? SENSITIVES : BLIGHT;
		if (outcome >= 95) return SPOILED_OPAL;
		return outcome < 32 ? DROP : outcome < 64 ? SENSITIVES : BLIGHT;
	}
}
