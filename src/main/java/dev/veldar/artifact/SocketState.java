package dev.veldar.artifact;

import com.mojang.serialization.Codec;

import io.netty.buffer.ByteBuf;

import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.util.ByIdMap;
import net.minecraft.util.StringRepresentable;

// The only enum in a persisted item format: its serialized names are never removed or renamed
public enum SocketState implements StringRepresentable {
	EMPTY("empty"),
	DORMANT("dormant"),
	CRYSTAL("crystal");

	public static final Codec<SocketState> CODEC = StringRepresentable.fromEnum(SocketState::values);
	// A bad id from a creative client maps to EMPTY instead of throwing
	public static final StreamCodec<ByteBuf, SocketState> STREAM_CODEC = ByteBufCodecs.idMapper(
		ByIdMap.continuous(Enum::ordinal, values(), ByIdMap.OutOfBoundsStrategy.ZERO), Enum::ordinal);

	private final String name;

	SocketState(String name) {
		this.name = name;
	}

	@Override
	public String getSerializedName() {
		return name;
	}

	public String translationKey() {
		return "veldar.socket." + name;
	}
}
