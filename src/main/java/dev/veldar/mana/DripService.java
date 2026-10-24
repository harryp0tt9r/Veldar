package dev.veldar.mana;

import java.util.List;
import java.util.function.LongSupplier;

import org.jspecify.annotations.Nullable;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;

import dev.veldar.Veldar;
import dev.veldar.power.DripEntry;
import dev.veldar.power.LoadoutEntry;
import dev.veldar.power.LoadoutService;
import dev.veldar.power.ManaClass;
import dev.veldar.power.PowerDef;
import dev.veldar.power.Powers;
import dev.veldar.power.table.PowerRules;
import dev.veldar.power.table.PowerTables;
import dev.veldar.text.Texts;

/**
 * Class П: passives pay by the drop (docs/dev/MANA_CORE.md, «Drops»). A passive calls drip when it does its paid act
 * (a hit, a landing, a vein block); the answer is PAID, and the act goes at full strength, or WEAK, and the passive works
 * at half strength and nothing was taken. The price is a share of the full reserve (before the pledge); the line is the
 * larger of drip.line_share of the effective reserve and the remainder rule. A drop is paid only if the Ether left stays
 * at or above the line. Each power has a flag, full or weak, with hysteresis: it goes weak at the first refused drop and is
 * full again once the Ether reaches the line plus drip.wake_share of the reserve, so a passive hovering at the line does
 * not flicker. Never a refusal, never a cooldown, never cold; creative and spectator pay nothing and stay full; a drop
 * never posts a noise event (there is no noise bus yet: when the Ищейка comes, drops stay silent for it).
 * <p>
 * The flags are server memory, recomputed on login and after a death. Торная дорога pays by the second: perSecond.
 */
public final class DripService {
	// «ниже черты, вполсилы» goes out once per real hour per power
	public static final long WEAK_NOTICE_WINDOW_MILLIS = 3_600_000L;

	// The part of the road bonus that is free: Торная дорога pays for what is above +10% (a fraction, 0.10)
	public static final double ROAD_FREE_BONUS = 0.10;

	public enum Result {
		PAID,
		WEAK
	}

	private static volatile LongSupplier wallClock = System::currentTimeMillis;

	private DripService() {
	}

	// Replaces the wall clock of the hourly line, for tests; returns the one that was there
	public static LongSupplier setWallClock(@Nullable LongSupplier replacement) {
		LongSupplier before = wallClock;
		wallClock = replacement != null ? replacement : System::currentTimeMillis;
		return before;
	}

	// ----- The drops

	/**
	 * One paid act of the power at this trigger. A power or trigger the table does not know is a programming error: it is
	 * logged and the act goes at full strength for nothing.
	 */
	static Result drip(ServerPlayer player, Identifier power, String trigger) {
		DripEntry.Triggered entry = Powers.def(power).flatMap(def -> def.dripTrigger(trigger)).orElse(null);
		if (entry == null) {
			Veldar.LOGGER.error("[Veldar] капля: у силы {} нет платы за {}", power, trigger);
			return Result.PAID;
		}
		return settle(player, power, hundredths(entry.share() * ManaRules.fullReserve(player)));
	}

	/**
	 * One second of a power that pays by the second (Торная дорога): share x R x (bonus - 0.10) / scale of Ether per
	 * second; at a bonus of +10% or less it costs nothing and the passive is not asked about its line. bonus is a
	 * fraction: 0.30 is +30%. Settled once a second, with the same line and flag as the drops.
	 */
	static Result perSecond(ServerPlayer player, Identifier power, double bonus) {
		DripEntry.PerSecond entry = Powers.def(power).flatMap(PowerDef::dripPerSecond).orElse(null);
		if (entry == null) {
			Veldar.LOGGER.error("[Veldar] капля: у силы {} нет платы за секунду", power);
			return Result.PAID;
		}
		double excess = bonus - ROAD_FREE_BONUS;
		if (excess <= 0) return Result.PAID;
		return settle(player, power, hundredths(entry.share() * ManaRules.fullReserve(player) * excess / entry.scale()));
	}

	// The price in hundredths, from a number of units
	private static int hundredths(double units) {
		return (int) Math.round(units * 100.0);
	}

	private static Result settle(ServerPlayer player, Identifier power, int price) {
		PowerRules rules = PowerTables.server().rules();
		ManaRuntime runtime = ManaService.runtime(player);
		if (!rules.dripEnabled() || player.isCreative() || player.isSpectator()) {
			runtime.weak.remove(power);
			return Result.PAID;
		}
		recomputeIfDue(player, runtime);
		int line = line(player);
		int centi = ManaService.centi(player);
		if (runtime.weak.contains(power)) {
			// Weak passives pay nothing until the Ether has climbed back over the line by the wake margin
			if (centi < line + wakeMargin(player)) return Result.WEAK;
			runtime.weak.remove(power);
		}
		if (centi - price >= line) {
			ManaService.chargeDrop(player, price, power);
			return Result.PAID;
		}
		runtime.weak.add(power);
		tellWeak(player, power);
		return Result.WEAK;
	}

	// ----- The line and the flags

	/**
	 * The line L in hundredths: drip.line_share of the effective reserve, or the remainder rule when that is more. Under
	 * L a passive is weak; with the rule off it is the share alone.
	 */
	public static int line(ServerPlayer player) {
		double share = PowerTables.server().rules().dripLineShare();
		int line = hundredths(share * ManaRules.reserve(player));
		ManaService.Remainder remainder = ManaService.remainder(player);
		return remainder == null ? line : Math.max(line, remainder.centi());
	}

	// How far above the line the Ether must climb before a weak passive is full again: drip.wake_share of the reserve
	public static int wakeMargin(ServerPlayer player) {
		return hundredths(PowerTables.server().rules().dripWakeShare() * ManaRules.reserve(player));
	}

	// The flag as it stands now, worked out first when a login or a respawn left it to be (the road asks this every pass)
	public static boolean isWeak(ServerPlayer player, Identifier power) {
		ManaRuntime runtime = ManaService.runtime(player);
		recomputeIfDue(player, runtime);
		return runtime.weak.contains(power);
	}

	// Login and respawn only mark the flags to be worked out: the loadout is looked at when it is first needed
	static void markRecompute(ManaRuntime runtime) {
		runtime.weak.clear();
		runtime.recompute = true;
	}

	private static void recomputeIfDue(ServerPlayer player, ManaRuntime runtime) {
		if (runtime.recompute) recompute(player, runtime);
	}

	/**
	 * Login and respawn: every class П power the player carries that sounds is weak when the Ether is under the line,
	 * else full. The flags are not saved.
	 */
	static void recompute(ServerPlayer player, ManaRuntime runtime) {
		runtime.recompute = false;
		runtime.weak.clear();
		if (!PowerTables.server().rules().dripEnabled() || player.isCreative() || player.isSpectator()) return;
		if (ManaService.centi(player) >= line(player)) return;
		for (Identifier power : carried(player)) runtime.weak.add(power);
	}

	/**
	 * The once-per-second look: a weak passive whose Ether climbed over the line by the wake margin is full again with no
	 * drop needed, and a passive that stays weak is counted for another second (the accounting of /veldar mana stats).
	 */
	static void pass(ServerPlayer player, ManaRuntime runtime) {
		recomputeIfDue(player, runtime);
		if (runtime.weak.isEmpty()) return;
		if (player.isCreative() || player.isSpectator()) {
			runtime.weak.clear();
			return;
		}
		int threshold = line(player) + wakeMargin(player);
		int centi = ManaService.centi(player);
		List<Identifier> carried = carried(player);
		for (Identifier power : List.copyOf(runtime.weak)) {
			if (centi >= threshold) {
				runtime.weak.remove(power);
			} else if (carried.contains(power)) {
				ManaStats.weak(player.getUUID(), power, ManaService.PASS_PERIOD);
			}
		}
	}

	// The class П powers of the player's loadout that sound
	private static List<Identifier> carried(ServerPlayer player) {
		return LoadoutService.verified(player).entries().stream()
			.filter(entry -> entry.sounding() && isDrip(entry))
			.map(entry -> entry.power().id())
			.distinct()
			.toList();
	}

	private static boolean isDrip(LoadoutEntry entry) {
		return entry.grant().manaClass().orElse(null) == ManaClass.DRIP;
	}

	// The first fall into weak per power per real hour: one action bar line
	private static void tellWeak(ServerPlayer player, Identifier power) {
		if (!ManaStats.takeWeakNotice(player.getUUID(), power, wallClock.getAsLong(), WEAK_NOTICE_WINDOW_MILLIS)) return;
		player.sendOverlayMessage(Texts.prefixed(Component.translatable(Texts.DRIP_WEAK, PowerDef.name(power).withStyle(ChatFormatting.AQUA))
			.withStyle(ChatFormatting.GRAY)));
	}
}
