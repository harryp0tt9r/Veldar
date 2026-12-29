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

import dev.veldar.access.AccessService;
import dev.veldar.accessory.Accessories;
import dev.veldar.artifact.ArtifactData;
import dev.veldar.artifact.ArtifactGroup;
import dev.veldar.artifact.Artifacts;
import dev.veldar.combat.CombatClock;
import dev.veldar.data.HearthData;
import dev.veldar.data.MasterEntry;
import dev.veldar.data.MasterRegistry;
import dev.veldar.data.ManaGrowth;
import dev.veldar.data.VeldarAttachments;
import dev.veldar.item.VeldarItems;
import dev.veldar.mana.reserve.ReserveSources;
import dev.veldar.master.MasterDef;
import dev.veldar.master.Masters;
import dev.veldar.memory.MemoryRules;
import dev.veldar.power.PowerSlot;
import dev.veldar.power.table.PowerTables;
import dev.veldar.rite.EtherRites;

/**
 * The numbers of the Ether core (docs/MANA_CORE.md, «Резерв: откуда он берётся» and «Восстановление»), as pure rules:
 * the reserve of a player and the rate Ether returns at. Nothing here writes anything.
 * <p>
 * reserve = min(100, 10 + items + growth) - pledge. Items give +3 per tier of the best owned master item carried
 * (up to 9) and +3 per worn veladium piece (up to 12). An owned master in its armor slot counts as a veladium piece.
 * Growth comes from permanent sources in the veldar:mana_growth attachment; the pledge (land a later power holds
 * back) is a seam that answers 0 until its step.
 * <p>
 * rate = 0.05 + 0.003 x the full reserve per second, times the greater of the Hearth and second-wind factors. The Hearth
 * applies within 24 blocks of the lit Последний Очаг in the same world and is silent during the combat clock. Kept as whole
 * tenths of a hundredth.
 */
public final class ManaRules {
	public static final int BASE_RESERVE = 10;
	public static final int TIER_STEP = 3;
	// Memory gives at most 3 tiers x 3.
	public static final int ITEMS_CAP = 9;
	private static final int VELADIUM_PIECE_GAIN = 3;
	private static final List<PowerSlot> ARMOR_SLOTS = List.of(PowerSlot.HEAD, PowerSlot.CHEST, PowerSlot.LEGS, PowerSlot.FEET);
	// The rule's ceiling of the reserve, and the code's, which a later step may raise the rule to
	public static final int RESERVE_CAP = 100;
	public static final int CODE_CAP = 120;
	// 0.05 + 0.003 x R per second, kept in tenths of a hundredth (50 + 3 x R) so the sums stay whole numbers
	public static final int RATE_BASE_TENTHS = 50;
	public static final int RATE_PER_RESERVE_TENTHS = 3;
	public static final int TENTHS_PER_UNIT = 1000;
	// Initial playtest balance. Renewal applies to the rate after the existing place and Second Wind rule.
	private static final double RENEWAL_FACTOR = 1.25;
	public static final int HEARTH_FACTOR = 3;
	public static final double HEARTH_RADIUS = 24.0;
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
		int itemGain = items(player) + VELADIUM_PIECE_GAIN * veladiumPieces(player);
		return new Reserve(BASE_RESERVE, itemGain, growth(player), pledge(player));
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
			if (stack.isEmpty() || !ownsMaster(stack, registry, who)) continue;
			best = Math.max(best, MemoryRules.tier(stack));
		}
		return Math.min(ITEMS_CAP, TIER_STEP * best);
	}

	// At most one piece per worn slot. Access as a guest is enough for powers, but the bonus follows ownership.
	public static int veladiumPieces(ServerPlayer player) {
		MasterRegistry registry = MasterRegistry.get(player.level().getServer());
		UUID who = player.getUUID();
		int pieces = 0;
		for (PowerSlot slot : ARMOR_SLOTS) {
			ItemStack stack = player.getItemBySlot(slot.equipmentSlot());
			if (stack.isEmpty() || PowerSlot.of(stack) != slot) continue;
			if (countsAsVeladium(stack, registry, who)) pieces++;
		}
		return pieces;
	}

	private static boolean countsAsVeladium(ItemStack stack, MasterRegistry registry, UUID who) {
		ArtifactData data = Artifacts.data(stack);
		if (VeldarItems.isVeladiumArmor(stack)) {
			return data == null || (!data.isMaster() && data.isOwner(who));
		}
		if (data == null || !data.isMaster()) return false;
		MasterDef master = Masters.byItem(stack.getItem()).orElse(null);
		return master != null && master.group() == ArtifactGroup.ARMOR
			&& data.master().filter(master.id()::equals).isPresent() && ownsMaster(data, registry, who);
	}

	// The master stacks the player owns (genuine instance, his own) on him: worn or in the inventory, in slot order
	public static List<ItemStack> ownMasters(ServerPlayer player) {
		MasterRegistry registry = MasterRegistry.get(player.level().getServer());
		UUID who = player.getUUID();
		List<ItemStack> out = new ArrayList<>();
		Inventory inventory = player.getInventory();
		for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
			ItemStack stack = inventory.getItem(slot);
			if (!stack.isEmpty() && ownsMaster(stack, registry, who)) out.add(stack);
		}
		return out;
	}

	// An issued master owned by this player
	private static boolean ownsMaster(ItemStack stack, MasterRegistry registry, UUID who) {
		ArtifactData data = Artifacts.data(stack);
		return data != null && ownsMaster(data, registry, who);
	}

	private static boolean ownsMaster(ArtifactData data, MasterRegistry registry, UUID who) {
		MasterEntry entry = AccessService.masterEntry(data, registry);
		return entry != null && entry.isOwner(who);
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
		if (!secondWindOpen(player)) return false;
		int max = ManaService.maxCenti(player);
		int centi = ManaService.centi(player);
		double fillBelow = PowerTables.server().rules().secondWindFillBelow();
		if (fillBelow == 0.90) return (long) centi * 100 < (long) max * 90;
		return centi < Math.ceil(max * fillBelow);
	}

	public static int coldZone(int centi, int maxCenti) {
		if (centi < 100) return ZONE_VOID;
		if ((long) centi * 100 < (long) maxCenti * 10) return ZONE_FROST;
		if ((long) centi * 100 < (long) maxCenti * 30) return ZONE_CHILL;
		return ZONE_WARM;
	}

	public static double coldStrength(ServerPlayer player) {
		return Math.max(0.0, Math.min(1.0, (fullReserve(player) - 15.0) / 35.0));
	}

	// Ether per second in tenths of a hundredth, including any Renewal bonus.
	public static int rateTenths(ServerPlayer player) {
		int base = RATE_BASE_TENTHS + RATE_PER_RESERVE_TENTHS * fullReserve(player);
		double factor = Math.max(placeFactor(player), secondWindActive(player) ? PowerTables.server().rules().secondWindMultiplier() : 1.0);
		if (Accessories.hasRenewal(player) && !ManaService.isFull(player)) factor *= RENEWAL_FACTOR;
		return (int) Math.min(Integer.MAX_VALUE, Math.round(base * factor));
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
