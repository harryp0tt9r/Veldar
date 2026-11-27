package dev.veldar.mana;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import net.minecraft.core.GlobalPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;

import dev.veldar.artifact.ArtifactData;
import dev.veldar.artifact.Artifacts;
import dev.veldar.combat.CombatClock;
import dev.veldar.data.HearthData;
import dev.veldar.data.MasterEntry;
import dev.veldar.data.MasterRegistry;
import dev.veldar.data.ManaGrowth;
import dev.veldar.data.VeldarAttachments;
import dev.veldar.memory.MemoryRules;
import dev.veldar.mana.reserve.ReserveSources;
import dev.veldar.power.table.PowerTables;
import dev.veldar.rite.EtherRites;

/**
 * The numbers of the Ether core (docs/MANA_CORE.md, «Резерв: откуда он берётся» and «Восстановление»), as pure rules:
 * the reserve of a player and the rate Ether returns at. Nothing here writes anything.
 * <p>
 * reserve = min(100, 10 + items + growth) - pledge. Items in 0.2 are the memory of the player's own master items: +3 per
 * tier 1-3, at most 9, taken from the best single item on the player (worn or in the inventory), never the sum; an item
 * the player only has access to (a guest's) raises nothing, nor does a twin or a blank. Growth is what
 * the Ether rites gave (step 0.2.5, the veldar:mana_growth attachment); the pledge (land a later power holds back) is a seam that
 * answers 0 until its step. Second wind (0.3.5) is not here.
 * <p>
 * rate = 0.05 + 0.003 x the full reserve per second, times 3 within 24 blocks of the lit Последний Очаг in the same
 * world; the places are silent during the combat clock and never multiply. Kept as whole tenths of a hundredth.
 */
public final class ManaRules {
	public static final int BASE_RESERVE = 10;
	public static final int TIER_STEP = 3;
	// Items give at most 3 tiers x 3
	public static final int ITEMS_CAP = 9;
	// The rule's ceiling of the reserve, and the code's, which a later step may raise the rule to
	public static final int RESERVE_CAP = 100;
	public static final int CODE_CAP = 120;
	// 0.05 + 0.003 x R per second, kept in tenths of a hundredth (50 + 3 x R) so the sums stay whole numbers
	public static final int RATE_BASE_TENTHS = 50;
	public static final int RATE_PER_RESERVE_TENTHS = 3;
	public static final int TENTHS_PER_UNIT = 1000;
	public static final int HEARTH_FACTOR = 3;
	public static final double HEARTH_RADIUS = 24.0;
	public static final int SECOND_WIND_THRESHOLD = 60;
	public static final int SECOND_WIND_NUMERATOR = 6;
	public static final int SECOND_WIND_DENOMINATOR = 5;
	public static final double SECOND_WIND_FILL_BELOW = 0.90;
	public static final int ZONE_WARM = 0;
	public static final int ZONE_CHILL = 1;
	public static final int ZONE_FROST = 2;
	public static final int ZONE_VOID = 3;

	// The parts a reserve is made of, for /veldar mana <player> reserve
	public record Reserve(int base, int items, int growth, int pledge) {
		// Before the pledge: the price of a drop and the rate use this one
		public int full() {
			return compose(items, growth);
		}

		public int total() {
			return Math.max(0, full() - pledge);
		}
	}

	private ManaRules() {
	}

	// min(100, 10 + items + growth): the reserve before the pledge
	public static int compose(int items, int growth) {
		return Math.min(RESERVE_CAP, Math.min(CODE_CAP, BASE_RESERVE + items + growth));
	}

	public static Reserve breakdown(ServerPlayer player) {
		return new Reserve(BASE_RESERVE, items(player), growth(player), pledge(player));
	}

	public static int reserve(ServerPlayer player) {
		return breakdown(player).total();
	}

	public static int fullReserve(ServerPlayer player) {
		return breakdown(player).full();
	}

	// +3 per memory tier of the best master item the player owns and carries, at most 9
	public static int items(ServerPlayer player) {
		MasterRegistry registry = MasterRegistry.get(player.level().getServer());
		UUID who = player.getUUID();
		int best = 0;
		Inventory inventory = player.getInventory();
		for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
			ItemStack stack = inventory.getItem(slot);
			if (stack.isEmpty() || !ownGenuineMaster(stack, registry, who)) continue;
			best = Math.max(best, MemoryRules.tier(stack));
		}
		return Math.min(ITEMS_CAP, TIER_STEP * best);
	}

	// The master stacks the player owns (genuine instance, his own) on him: worn or in the inventory, in slot order
	public static List<ItemStack> ownMasters(ServerPlayer player) {
		MasterRegistry registry = MasterRegistry.get(player.level().getServer());
		UUID who = player.getUUID();
		List<ItemStack> out = new ArrayList<>();
		Inventory inventory = player.getInventory();
		for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
			ItemStack stack = inventory.getItem(slot);
			if (!stack.isEmpty() && ownGenuineMaster(stack, registry, who)) out.add(stack);
		}
		return out;
	}

	// A master stack that is the registry's genuine instance and whose owner is this player (not merely allowed)
	private static boolean ownGenuineMaster(ItemStack stack, MasterRegistry registry, UUID who) {
		ArtifactData data = Artifacts.data(stack);
		if (data == null || data.master().isEmpty()) return false;
		MasterEntry entry = registry.entry(data.master().get());
		return entry != null && entry.instance().equals(data.instance()) && entry.isOwner(who);
	}

	// Ordered Ether rites plus camps, the anchor and registered permanent source credits.
	public static int growth(ServerPlayer player) {
		ManaGrowth growth = VeldarAttachments.growth(player);
		int sum = ReserveSources.growth(growth);
		for (int order = 1; order <= ManaGrowth.RITES; order++) {
			if (growth.counts(order)) sum += EtherRites.gain(order);
		}
		return sum;
	}

	// Later: land a power holds back from the reserve
	public static int pledge(ServerPlayer player) {
		return 0;
	}

	// The lit Hearth's point, the player in the same world within 24 blocks of it
	public static boolean nearHearth(ServerPlayer player) {
		Optional<GlobalPos> point = HearthData.get(player.level().getServer()).point();
		if (point.isEmpty() || !point.get().dimension().equals(player.level().dimension())) return false;
		return player.position().distanceToSqr(Vec3.atCenterOf(point.get().pos())) <= HEARTH_RADIUS * HEARTH_RADIUS;
	}

	// The places' factor: 3 at the Hearth, silent during the combat clock; places never multiply. 0.3.5: the second wind
	// takes the larger of the two
	public static int placeFactor(ServerPlayer player) {
		return nearHearth(player) && !CombatClock.inCombat(player) ? HEARTH_FACTOR : 1;
	}

	public static boolean secondWindOpen(ServerPlayer player) {
		return fullReserve(player) >= PowerTables.server().rules().secondWindThreshold();
	}

	public static boolean secondWindActive(ServerPlayer player) {
		int max = ManaService.maxCenti(player);
		return secondWindOpen(player) && ManaService.centi(player) < Math.ceil(max * PowerTables.server().rules().secondWindFillBelow());
	}

	public static int coldZone(int centi, int maxCenti) {
		if (centi < 100) return ZONE_VOID;
		if (centi * 100 < maxCenti * 10) return ZONE_FROST;
		if (centi * 100 < maxCenti * 30) return ZONE_CHILL;
		return ZONE_WARM;
	}

	public static double coldStrength(ServerPlayer player) {
		return Math.max(0.0, Math.min(1.0, (fullReserve(player) - 15.0) / 35.0)) * PowerTables.server().rules().chillScale();
	}

	// Ether per second in tenths of a hundredth: the largest of the place and second-wind factors, never their product
	public static int rateTenths(ServerPlayer player) {
		int base = RATE_BASE_TENTHS + RATE_PER_RESERVE_TENTHS * fullReserve(player);
		double factor = Math.max(placeFactor(player), secondWindActive(player) ? PowerTables.server().rules().secondWindMultiplier() : 1.0);
		return (int) Math.round(base * factor);
	}

	// Ether per second in units: 0.05 + 0.003 x the full reserve, times the place's factor
	public static double rate(ServerPlayer player) {
		return rateTenths(player) / (double) TENTHS_PER_UNIT;
	}

	// The same in hundredths, rounded, as the payload carries it
	public static int rateCenti(ServerPlayer player) {
		return (int) Math.round(rateTenths(player) / 10.0);
	}
}
