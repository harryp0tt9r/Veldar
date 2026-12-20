package dev.veldar.data;

import com.mojang.serialization.Codec;

import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;

import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentSyncPredicate;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;

import dev.veldar.Veldar;
import dev.veldar.hearth.HearthNames;
import dev.veldar.power.PowerPreferences;
import dev.veldar.rumble.EarthworksArea;
import dev.veldar.windfall.OnceHumanApples.DailyDrops;

/**
 * Player attachments (§2.7 with A57): the toggles and the Ether (0.2.2) are saved and copied on death; the runtime state
 * is copied on death only. The Набат edge and «Долг Ложа» (0.2.6) are saved and not copied on death: a new life starts
 * standing and owing nothing. Cooldowns are no attachment at all: CooldownService keeps them in server memory by player
 * UUID, and so does ManaService what it only needs while the player is online.
 */
public final class VeldarAttachments {
	public static final AttachmentType<HearthNames> HEARTH_NAMES = AttachmentRegistry.create(Veldar.id("hearth_names"),
		builder -> builder.persistent(HearthNames.CODEC).copyOnDeath()
			.syncWith(ByteBufCodecs.fromCodec(HearthNames.CODEC), AttachmentSyncPredicate.targetOnly()));
	public static final AttachmentType<PowerToggles> TOGGLES = AttachmentRegistry.create(Veldar.id("toggles"),
		builder -> builder.persistent(PowerToggles.CODEC).copyOnDeath());
	public static final AttachmentType<PowerPreferences> POWER_PREFERENCES = AttachmentRegistry.create(Veldar.id("power_preferences"),
		builder -> builder.persistent(PowerPreferences.CODEC).copyOnDeath());
	public static final AttachmentType<String> BINDWEED_TARGET = AttachmentRegistry.create(Veldar.id("bindweed_target"),
		builder -> builder.persistent(Codec.STRING).copyOnDeath());
	public static final AttachmentType<EarthworksArea> EARTHWORKS_AREA = AttachmentRegistry.create(Veldar.id("earthworks_area"),
		builder -> builder.persistent(EarthworksArea.CODEC).copyOnDeath());
	// Not synced with Fabric's attachment sync: ManaPayload carries the value, the reserve and the rate in one message
	public static final AttachmentType<ManaState> MANA = AttachmentRegistry.create(Veldar.id("mana"),
		builder -> builder.persistent(ManaState.CODEC).copyOnDeath());
	// The Ether rites done and the other sources of the reserve (0.2.5): saved and kept through death, the reserve grows for good
	public static final AttachmentType<ManaGrowth> MANA_GROWTH = AttachmentRegistry.create(Veldar.id("mana_growth"),
		builder -> builder.persistent(ManaGrowth.CODEC).copyOnDeath());
	// Shared consumable window. Sync only to its owner for the infusion tooltip.
	public static final AttachmentType<Oskomina> OSKOMINA = AttachmentRegistry.create(Veldar.id("oskomina"),
		builder -> builder.persistent(Oskomina.CODEC).copyOnDeath()
			.syncWith(ByteBufCodecs.fromCodec(Oskomina.CODEC), AttachmentSyncPredicate.targetOnly()));
	// The edge and the debt of the Lodge: saved so that a crash or a stop on the edge is found and cleaned up at login
	public static final AttachmentType<EdgeState> EDGE = AttachmentRegistry.create(Veldar.id("edge"),
		builder -> builder.persistent(EdgeState.CODEC));
	public static final AttachmentType<LodgeDebtState> LODGE_DEBT = AttachmentRegistry.create(Veldar.id("lodge_debt"),
		builder -> builder.persistent(LodgeDebtState.CODEC));
	public static final AttachmentType<Long> SOUL_RETURN_END = AttachmentRegistry.create(Veldar.id("soul_return_end"),
		builder -> builder.persistent(Codec.LONG).copyOnDeath());
	public static final AttachmentType<DailyDrops> WINDFALL_APPLES = AttachmentRegistry.create(Veldar.id("windfall_apples"),
		builder -> builder.persistent(DailyDrops.CODEC).copyOnDeath());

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

	public static ManaGrowth growth(ServerPlayer player) {
		return player.getAttachedOrElse(MANA_GROWTH, ManaGrowth.EMPTY);
	}

	public static Oskomina oskomina(Player player) {
		return player.getAttachedOrElse(OSKOMINA, Oskomina.EMPTY);
	}

	public static PowerPreferences preferences(ServerPlayer player) {
		return player.getAttachedOrElse(POWER_PREFERENCES, PowerPreferences.EMPTY);
	}

	public static PowerToggles toggles(ServerPlayer player) {
		return player.getAttachedOrElse(TOGGLES, PowerToggles.EMPTY);
	}
}
