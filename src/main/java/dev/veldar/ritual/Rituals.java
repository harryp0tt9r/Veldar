package dev.veldar.ritual;

import net.minecraft.resources.Identifier;

public final class Rituals {
	private static volatile RitualTable table = RitualTable.EMPTY;

	private Rituals() {
	}

	public static RitualTable table() {
		return table;
	}

	public static java.util.Optional<RitualStep> stage2(Identifier master) {
		return table.stage2(master);
	}

	public static java.util.Optional<RitualStep> stage3(Identifier master) {
		return table.stage3(master);
	}

	static void publish(RitualTable next) {
		table = next;
	}

	public static void restore(RitualTable snapshot) {
		table = snapshot;
	}

	static void stopped() {
		table = RitualTable.EMPTY;
	}
}
