package dev.veldar.mana.reserve;

import net.minecraft.resources.Identifier;

/** A registered, permanent reserve contribution. The instance key makes each award idempotent. */
public record ReserveSource(Identifier id, int gain) {
	public ReserveSource {
		if (gain <= 0) throw new IllegalArgumentException("reserve source gain must be positive");
	}
}
