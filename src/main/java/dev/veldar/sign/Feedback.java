package dev.veldar.sign;

import java.util.HashMap;
import java.util.Map;

import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;

import dev.veldar.Veldar;

/** Transient outcomes share the existing HUD artwork but not the lifetime of another active ability. */
public enum Feedback {
	DONE("done", "bindweed_arrived"),
	REFUSED("refused", "bindweed_unavailable"),
	WAIT("wait", "bindweed_wait"),
	STOPPED("stopped", "bindweed_stopped"),
	EMPTY("missing", "bindweed_empty"),
	SECOND_WIND("second_wind", "waymarks"),
	RITE("rite", "guide_following"),
	RITE_CENTRE("rite_centre", "bindweed_unavailable"),
	RITE_PILLAR("rite_pillar", "earthworks"),
	RITE_TOPPER("rite_topper", "catch_fall"),
	OBKOP_GAPS("obkop_gaps", "earthworks");

	private static final Map<Identifier, Identifier> SPRITES = new HashMap<>();
	static {
		for (Feedback feedback : values()) SPRITES.put(feedback.id, feedback.sprite);
	}

	public final Identifier id;
	private final Identifier sprite;

	Feedback(String path, String sprite) {
		id = Veldar.id(path);
		this.sprite = Veldar.id("sign/" + sprite);
	}

	public static Identifier sprite(Identifier id, Identifier fallback) {
		return SPRITES.getOrDefault(id, fallback);
	}

	public void show(Player player) {
		if (player instanceof ServerPlayer serverPlayer) show(serverPlayer, Sign.NO_NUMBER);
	}

	public void show(ServerPlayer player, int number) {
		SignService.set(player, id, 30, 30, number);
	}
}
