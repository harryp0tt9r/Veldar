package dev.veldar.net;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import net.minecraft.core.UUIDUtil;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.EquipmentSlot;

import dev.veldar.Veldar;
import dev.veldar.power.PowerKey;
import dev.veldar.power.PowerPreferences;
import dev.veldar.power.PowerPreferences.Choice;

/** The requesting player's own equipment and available actions, resolved on the server. */
public record AbilityViewPayload(List<Artifact> artifacts, PowerPreferences preferences, boolean rejected) implements CustomPacketPayload {
	public static final int MAX_ACTIONS = 256;
	public static final Type<AbilityViewPayload> TYPE = new Type<>(Veldar.id("ability_view"));

	public record Action(Identifier power, PowerKey key, boolean assignable, boolean sneak) {
		private static final StreamCodec<RegistryFriendlyByteBuf, Action> CODEC = StreamCodec.composite(
			Identifier.STREAM_CODEC, Action::power,
			ByteBufCodecs.STRING_UTF8, action -> action.key().getSerializedName(),
			ByteBufCodecs.BOOL, Action::assignable,
			ByteBufCodecs.BOOL, Action::sneak,
			(power, key, assignable, sneak) -> new Action(power, PowerKey.byName(key), assignable, sneak));
	}

	public record Artifact(EquipmentSlot slot, UUID instance, Component name, List<Action> actions) {
		private static final StreamCodec<RegistryFriendlyByteBuf, Artifact> CODEC = StreamCodec.composite(
			EquipmentSlot.STREAM_CODEC, Artifact::slot,
			UUIDUtil.STREAM_CODEC, Artifact::instance,
			ComponentSerialization.TRUSTED_STREAM_CODEC, Artifact::name,
			Action.CODEC.apply(ByteBufCodecs.list(MAX_ACTIONS)), Artifact::actions,
			Artifact::new);

		public Artifact {
			actions = List.copyOf(actions);
		}
	}

	public static final StreamCodec<RegistryFriendlyByteBuf, AbilityViewPayload> STREAM_CODEC = StreamCodec.composite(
		Artifact.CODEC.apply(ByteBufCodecs.list(6)), AbilityViewPayload::artifacts,
		ByteBufCodecs.optional(Choice.STREAM_CODEC), view -> view.preference(PowerKey.X),
		ByteBufCodecs.optional(Choice.STREAM_CODEC), view -> view.preference(PowerKey.Z),
		ByteBufCodecs.optional(Choice.STREAM_CODEC), view -> view.preference(PowerKey.H),
		ByteBufCodecs.BOOL, AbilityViewPayload::rejected,
		(list, x, z, h, rejected) -> new AbilityViewPayload(list,
			PowerPreferences.EMPTY.with(PowerKey.X, x).with(PowerKey.Z, z).with(PowerKey.H, h), rejected));

	public AbilityViewPayload {
		artifacts = List.copyOf(artifacts);
	}

	public Optional<Choice> preference(PowerKey key) {
		return Optional.ofNullable(preferences.choices().get(key));
	}

	@Override
	public Type<AbilityViewPayload> type() {
		return TYPE;
	}
}
