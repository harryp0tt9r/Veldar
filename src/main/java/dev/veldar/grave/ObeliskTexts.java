package dev.veldar.grave;

import java.util.List;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;

import dev.veldar.text.Texts;

/**
 * The words of the death obelisk that the main mod says (0.2.7): the
 * death compass's name and the admin report of a removal (the refusal of a creative break is the REFUSE cue). The block's own name and the
 * title of its view are the module's keys (veldar_graves lang files).
 */
public final class ObeliskTexts {
	// The name of the death compass
	public static final String COMPASS = "veldar.obelisk.compass";
	// Admin report: an obelisk was removed by an admin's break
	public static final String ADMIN_REMOVED = "veldar.admin.obelisk_removed";

	public static final List<String> KEYS = List.of(COMPASS, ADMIN_REMOVED);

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
