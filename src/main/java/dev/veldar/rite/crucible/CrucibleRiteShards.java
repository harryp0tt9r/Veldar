package dev.veldar.rite.crucible;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.ItemStack;

import dev.veldar.crucible.CrucibleBlockEntity;
import dev.veldar.protect.Protection;
import dev.veldar.ritual.RitualShardCost;

/** A replacement stock prepared from detached copies, applied only after every debit passes preflight. */
record CrucibleRiteShards(List<ItemStack> remainder) {
	private static final CrucibleRiteShards NONE = new CrucibleRiteShards(List.of());

	static Optional<CrucibleRiteShards> plan(CrucibleBlockEntity crucible, UUID owner, List<RitualShardCost> costs,
			boolean penalty) {
		if (costs.isEmpty()) return Optional.of(NONE);
		List<ItemStack> stock = crucible.getStock(owner);
		for (RitualShardCost cost : costs) {
			var item = BuiltInRegistries.ITEM.get(cost.item()).orElseThrow().value();
			int due = penalty ? Math.ceilDiv(cost.count(), 2) : cost.count();
			for (ItemStack stack : stock) {
				if (!stack.is(item) || Protection.needsKeeping(stack)) continue;
				int taken = Math.min(due, stack.getCount());
				stack.shrink(taken);
				due -= taken;
				if (due == 0) break;
			}
			if (due != 0) return Optional.empty();
		}
		return Optional.of(new CrucibleRiteShards(stock));
	}

	void spend(CrucibleBlockEntity crucible, UUID owner) {
		if (this != NONE) crucible.setStock(owner, remainder);
	}
}
