package dev.veldar.rite.crucible;

import java.util.UUID;

import net.minecraft.server.level.ServerPlayer;

/** Adapter for the shared typed reserve-source API supplied by mana.reserve. */
public final class CrucibleRiteReserve {
	public interface Source {
		boolean canAward(ServerPlayer owner, UUID instance);

		void award(ServerPlayer owner, UUID instance);
	}

	private static volatile Source source;

	private CrucibleRiteReserve() {
	}

	public static void bind(Source reserveSource) {
		source = reserveSource;
	}

	public static void unbind() {
		source = null;
	}

	static boolean available(ServerPlayer owner, UUID instance) {
		Source current = source;
		return current != null && current.canAward(owner, instance);
	}

	static void award(ServerPlayer owner, UUID instance) {
		Source current = source;
		if (current == null) throw new IllegalStateException("crucible reserve source is not bound");
		current.award(owner, instance);
	}
}
