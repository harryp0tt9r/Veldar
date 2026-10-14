package dev.veldar.artifact;

import java.util.Optional;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import io.netty.buffer.ByteBuf;

import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.Identifier;

// One socket of an artifact: a crystal id is present exactly when the state is CRYSTAL
public record Socket(SocketState state, Optional<Identifier> crystal) {
	public static final Socket EMPTY = new Socket(SocketState.EMPTY, Optional.empty());
	public static final Socket DORMANT = new Socket(SocketState.DORMANT, Optional.empty());

	public static final Codec<Socket> CODEC = RecordCodecBuilder.<Socket>create(i -> i.group(
		SocketState.CODEC.fieldOf("state").forGetter(Socket::state),
		Identifier.CODEC.optionalFieldOf("crystal").forGetter(Socket::crystal)
	).apply(i, Socket::new)).validate(Socket::check);

	// Stream input comes from creative clients too: repair instead of failing
	public static final StreamCodec<ByteBuf, Socket> STREAM_CODEC = StreamCodec.composite(
		SocketState.STREAM_CODEC, Socket::state,
		ByteBufCodecs.optional(Identifier.STREAM_CODEC), Socket::crystal,
		Socket::sanitized);

	public static Socket crystal(Identifier id) {
		return new Socket(SocketState.CRYSTAL, Optional.of(id));
	}

	public boolean holdsCrystal() {
		return state == SocketState.CRYSTAL;
	}

	private static DataResult<Socket> check(Socket socket) {
		return socket.crystal.isPresent() == socket.holdsCrystal()
			? DataResult.success(socket)
			: DataResult.error(() -> "Socket crystal must be present exactly when the state is crystal: " + socket);
	}

	private static Socket sanitized(SocketState state, Optional<Identifier> crystal) {
		if (state == SocketState.CRYSTAL) return crystal.isPresent() ? new Socket(state, crystal) : EMPTY;
		return state == SocketState.DORMANT ? DORMANT : EMPTY;
	}
}
