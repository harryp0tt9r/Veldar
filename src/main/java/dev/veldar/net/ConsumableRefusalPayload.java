package dev.veldar.net;

import net.minecraft.core.registries.Registries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.Item;

import dev.veldar.Veldar;

/** Cancels only the owner's prediction for the item and hand the server refused. */
public record ConsumableRefusalPayload(InteractionHand hand, Item item) implements CustomPacketPayload {
	public static final Type<ConsumableRefusalPayload> TYPE = new Type<>(Veldar.id("consumable_refusal"));
	public static final StreamCodec<RegistryFriendlyByteBuf, ConsumableRefusalPayload> STREAM_CODEC = StreamCodec.composite(
		InteractionHand.STREAM_CODEC, ConsumableRefusalPayload::hand,
		ByteBufCodecs.registry(Registries.ITEM), ConsumableRefusalPayload::item,
		ConsumableRefusalPayload::new);

	@Override
	public Type<ConsumableRefusalPayload> type() {
		return TYPE;
	}
}
