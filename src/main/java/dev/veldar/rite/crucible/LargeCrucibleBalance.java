package dev.veldar.rite.crucible;

import java.util.List;

import net.minecraft.world.item.ItemStack;

import dev.veldar.crucible.CrucibleLayout;

/** Opposite positions are paired by a half turn in the clockwise layout. */
record LargeCrucibleBalance(int stability, int duration) {
	static LargeCrucibleBalance measure(List<ItemStack> slots, int stabilizers, int baseDuration) {
		int half = CrucibleLayout.LARGE.pedestals().size() / 2;
		int occupied = 0;
		int paired = 0;
		for (int i = 0; i < half; i++) {
			boolean near = !slots.get(i).isEmpty();
			boolean far = !slots.get(i + half).isEmpty();
			if (near) occupied++;
			if (far) occupied++;
			if (near && far) paired += 2;
		}
		int symmetry = occupied == 0 ? 0 : 60 * paired / occupied;
		int stability = symmetry + 10 * stabilizers;
		int duration = (int) Math.min(Integer.MAX_VALUE, ((long) baseDuration * (8 - stabilizers) + 3) / 4);
		return new LargeCrucibleBalance(stability, duration);
	}
}
