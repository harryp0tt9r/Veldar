package dev.veldar.upgrade;

import java.util.List;

import org.jspecify.annotations.Nullable;

import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;

import dev.veldar.data.MasterEntry;
import dev.veldar.data.MasterRegistry;

/** The one published upgrade snapshot and the small API consumed by POWER and COMMAND. */
public final class Upgrades {
	private static volatile UpgradeTable table = UpgradeTable.EMPTY;
	private static volatile @Nullable MinecraftServer server;

	private Upgrades() {
	}

	public static UpgradeTable table() {
		return table;
	}

	public static UpgradeAdditions additions(MasterEntry entry) {
		MinecraftServer running = server;
		if (running == null) return UpgradeAdditions.EMPTY;
		for (MasterRegistry.Instance candidate : MasterRegistry.get(running).instances()) {
			if (candidate.entry().instance().equals(entry.instance())) return additions(candidate.master(), entry);
		}
		return UpgradeAdditions.EMPTY;
	}

	public static UpgradeAdditions additions(Identifier master, MasterEntry entry) {
		return table.additions(master, entry);
	}

	public static List<Identifier> availableTuning(Identifier master) {
		return table.availableTuning(master);
	}

	public static synchronized UpgradeTable publish(UpgradeTable next) {
		table = new UpgradeTable(next.stages(), next.tuning(), table.revision() + 1);
		return table;
	}

	public static synchronized void restore(UpgradeTable snapshot) {
		table = snapshot;
	}

	static void starting(MinecraftServer started) {
		server = started;
	}

	static void stopped() {
		server = null;
		table = UpgradeTable.EMPTY;
	}
}
