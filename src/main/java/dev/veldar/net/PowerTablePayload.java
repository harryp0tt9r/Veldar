package dev.veldar.net;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

import dev.veldar.Veldar;
import dev.veldar.power.table.PowerTable;

/**
 * Clientbound play veldar:power_table: the whole power table as the server published it. Sent on join and after every
 * /reload (the data pack sync event); the client replaces its copy (ClientPowerTable) and drops it on disconnect. A few
 * kilobytes: about 35 definitions and 30 grants.
 */
public record PowerTablePayload(PowerTable table) implements CustomPacketPayload {
	public static final Type<PowerTablePayload> TYPE = new Type<>(Veldar.id("power_table"));

	public static final StreamCodec<RegistryFriendlyByteBuf, PowerTablePayload> STREAM_CODEC = PowerTable.STREAM_CODEC
		.map(PowerTablePayload::new, PowerTablePayload::table);

	@Override
	public Type<PowerTablePayload> type() {
		return TYPE;
	}
}
