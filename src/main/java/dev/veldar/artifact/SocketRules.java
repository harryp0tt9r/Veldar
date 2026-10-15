package dev.veldar.artifact;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.world.item.ItemStack;

import dev.veldar.item.VeldarTags;

/**
 * Socket shape of player artifacts, from the concept list (A52 adds hoes and spears): netherite gear 3 (the third sleeps
 * until memory tier 1), diamond gear, bow, crossbow and spyglass 2. Masters keep no sockets in 0.1.
 */
public final class SocketRules {
	private SocketRules() {
	}

	// Number of sockets the item's rule gives: 3, 2, or 0 when the item cannot be framed
	public static int shape(ItemStack stack) {
		if (stack.is(VeldarTags.FRAME_THREE)) return 3;
		if (stack.is(VeldarTags.FRAME_TWO)) return 2;
		return 0;
	}

	public static boolean isFrameable(ItemStack stack) {
		return shape(stack) > 0;
	}

	public static List<Socket> initial(ItemStack stack) {
		return normalise(stack, List.of(), 0);
	}

	/**
	 * Brings the sockets up to the item's rule. Pure and idempotent: appends missing sockets, never removes one, never
	 * touches a crystal; on a three-socket item the third socket sleeps while the memory tier is below 1.
	 */
	public static List<Socket> normalise(ItemStack stack, List<Socket> sockets, int memoryTier) {
		int shape = shape(stack);
		List<Socket> out = new ArrayList<>(sockets);
		while (out.size() < shape) out.add(Socket.EMPTY);
		if (shape == 3 && !out.get(2).holdsCrystal()) out.set(2, memoryTier < 1 ? Socket.DORMANT : Socket.EMPTY);
		return List.copyOf(out);
	}
}
