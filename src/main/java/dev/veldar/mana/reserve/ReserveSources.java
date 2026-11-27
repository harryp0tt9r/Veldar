package dev.veldar.mana.reserve;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;

import dev.veldar.data.ManaGrowth;
import dev.veldar.data.VeldarAttachments;
import dev.veldar.mana.ManaService;

/** The common typed API for permanent reserve sources. Awards write only the growth attachment, never current Ether. */
public final class ReserveSources {
	public static final int CAMP_GAIN = 3;
	public static final int ANCHOR_GAIN = 5;

	private static final Map<Identifier, ReserveSource> SOURCES = new HashMap<>();

	private ReserveSources() {
	}

	public static void init() {
		ReserveRites.init();
	}

	/** Registers a source during mod initialisation. Repeating the same registration is harmless. */
	public static void register(ReserveSource source) {
		ReserveSource previous = SOURCES.putIfAbsent(source.id(), source);
		if (previous != null && !previous.equals(source)) {
			throw new IllegalArgumentException("conflicting reserve source " + source.id());
		}
	}

	/**
	 * Awards a registered source once for a genuine instance. Stage 2 uses the genuine master instance UUID as the key.
	 * A repeated award leaves the attachment untouched and returns UNCHANGED.
	 */
	public static ReserveChange award(ServerPlayer player, ReserveSource source, UUID instance) {
		ReserveSource registered = SOURCES.get(source.id());
		if (!source.equals(registered)) throw new IllegalArgumentException("unregistered reserve source " + source.id());
		ManaGrowth before = VeldarAttachments.growth(player);
		ManaGrowth after = before.withCredit(new ReserveCredit(source.id(), instance));
		return store(player, before, after);
	}

	public static ReserveChange awardCamp(ServerPlayer player, CampId camp) {
		ManaGrowth before = VeldarAttachments.growth(player);
		return store(player, before, before.withCamp(camp));
	}

	public static ReserveChange awardAnchor(ServerPlayer player) {
		ManaGrowth before = VeldarAttachments.growth(player);
		return store(player, before, before.withAnchor());
	}

	private static ReserveChange store(ServerPlayer player, ManaGrowth before, ManaGrowth after) {
		if (before == after) return ReserveChange.UNCHANGED;
		player.setAttached(VeldarAttachments.MANA_GROWTH, after);
		ManaService.reserveChanged(player);
		return ReserveChange.CHANGED;
	}

	/** Camps, the anchor and all registered typed credits. Unknown future credits remain saved but give nothing yet. */
	public static int growth(ManaGrowth growth) {
		int sum = CAMP_GAIN * growth.camps().size() + (growth.anchor() ? ANCHOR_GAIN : 0);
		for (ReserveCredit credit : growth.credits()) {
			ReserveSource source = SOURCES.get(credit.source());
			if (source != null) sum += source.gain();
		}
		return sum;
	}
}
