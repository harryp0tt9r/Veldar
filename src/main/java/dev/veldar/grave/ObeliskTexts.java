package dev.veldar.grave;

import java.util.List;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;

import dev.veldar.text.Texts;

/**
 * The words of the death obelisk that the main mod says (0.2.7): the
 * death compass's name, the refusal of a creative break and the admin report of a removal. The block's own name and the
 * title of its view are the module's keys (veldar_graves lang files).
 */
public final class ObeliskTexts {
	// The name of the death compass
	public static final String COMPASS = "veldar.obelisk.compass";
	// A creative player who is no admin tried to break an obelisk
	public static final String BREAK_REFUSED = "veldar.obelisk.break_refused";
	// Admin report: an obelisk was removed by an admin's break
	public static final String ADMIN_REMOVED = "veldar.admin.obelisk_removed";

	public static final List<String> KEYS = List.of(COMPASS, BREAK_REFUSED, ADMIN_REMOVED);

	private ObeliskTexts() {
	}

	// «120 64 -35 Верхний мир»: for the admin's report and the log
	public static Component spot(Identifier world, BlockPos pos) {
		return Component.literal(pos.getX() + " " + pos.getY() + " " + pos.getZ() + " ").append(dimension(world));
	}

	// «Верхний мир»: the dimension by its id as the record keeps it
	public static Component dimension(Identifier world) {
		return Texts.dimension(ResourceKey.create(net.minecraft.core.registries.Registries.DIMENSION, world));
	}
}
