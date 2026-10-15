package dev.veldar.data;

import net.minecraft.server.level.ServerPlayer;

import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;

import dev.veldar.Veldar;

/**
 * Player attachments (§2.7 with A57): the toggles are saved and copied on death; the runtime state is copied on death
 * only. Cooldowns are no attachment at all: CooldownService keeps them in server memory by player UUID.
 */
public final class VeldarAttachments {
	public static final AttachmentType<PowerToggles> TOGGLES = AttachmentRegistry.create(Veldar.id("toggles"),
		builder -> builder.persistent(PowerToggles.CODEC).copyOnDeath());
	public static final AttachmentType<RuntimeState> RUNTIME = AttachmentRegistry.create(Veldar.id("runtime"),
		builder -> builder.initializer(RuntimeState::new).copyOnDeath());

	private VeldarAttachments() {
	}

	// Loads the class, registering the attachment types
	public static void init() {
	}

	public static RuntimeState runtime(ServerPlayer player) {
		return player.getAttachedOrCreate(RUNTIME);
	}

	public static PowerToggles toggles(ServerPlayer player) {
		return player.getAttachedOrElse(TOGGLES, PowerToggles.EMPTY);
	}
}
