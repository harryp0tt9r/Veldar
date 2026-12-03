package dev.veldar.artifact;

import java.util.UUID;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import io.netty.buffer.ByteBuf;

import net.minecraft.core.UUIDUtil;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.server.players.NameAndId;
import net.minecraft.world.entity.player.Player;

// A player named in an owner or allowed list: the UUID decides, the name is display only
public record Grant(UUID id, String name) {
	public static final int MAX_NAME = 16;

	public static final Codec<Grant> CODEC = RecordCodecBuilder.create(i -> i.group(
		UUIDUtil.CODEC.fieldOf("id").forGetter(Grant::id),
		Codec.string(0, MAX_NAME).fieldOf("name").forGetter(Grant::name)
	).apply(i, Grant::new));

	public static final StreamCodec<ByteBuf, Grant> STREAM_CODEC = StreamCodec.composite(
		UUIDUtil.STREAM_CODEC, Grant::id,
		ByteBufCodecs.stringUtf8(MAX_NAME), Grant::name,
		Grant::new);

	public Grant {
		if (name == null) name = "";
		if (name.length() > MAX_NAME) name = name.substring(0, MAX_NAME);
	}

	public static Grant of(NameAndId who) {
		return new Grant(who.id(), who.name());
	}

	public static Grant of(Player player) {
		return of(player.nameAndId());
	}

	public NameAndId nameAndId() {
		return new NameAndId(id, name);
	}
}
