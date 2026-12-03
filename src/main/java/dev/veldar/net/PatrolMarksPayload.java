package dev.veldar.net;

import java.util.List;

import io.netty.buffer.ByteBuf;

import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

import dev.veldar.Veldar;

/**
 * Clientbound play veldar:patrol_marks (docs/dev/powers/night_hag.md, «Обход»): the mobs one Обход session shows its viewer. The
 * client keeps the ids for ticksLeft ticks and outlines those entities for the viewer alone, through walls (a client mixin on
 * the glowing check: never the Glowing effect or the shared flag, so nobody else sees them). One payload replaces what the same
 * session sent before; an empty list ends it. session numbers the session, so a viewer of two sessions keeps both.
 */
public record PatrolMarksPayload(int session, int ticksLeft, List<Entry> marks) implements CustomPacketPayload {
	public static final Type<PatrolMarksPayload> TYPE = new Type<>(Veldar.id("patrol_marks"));

	// A kind of mark: an enemy mob of the Обход (the moon), the Warden (dark: only seen, no power touches it)
	public static final byte ENEMY = 1;
	public static final byte WARDEN = 2;
	// 12 enemies and the wardens round them; a payload that claims more is refused
	public static final int MAX_MARKS = 32;

	public record Entry(int entity, byte kind) {
		public static final StreamCodec<ByteBuf, Entry> STREAM_CODEC = StreamCodec.composite(
			ByteBufCodecs.VAR_INT, Entry::entity,
			ByteBufCodecs.BYTE, Entry::kind,
			Entry::new);
	}

	public static final StreamCodec<ByteBuf, PatrolMarksPayload> STREAM_CODEC = StreamCodec.composite(
		ByteBufCodecs.VAR_INT, PatrolMarksPayload::session,
		ByteBufCodecs.VAR_INT, PatrolMarksPayload::ticksLeft,
		Entry.STREAM_CODEC.apply(ByteBufCodecs.list(MAX_MARKS)), PatrolMarksPayload::marks,
		PatrolMarksPayload::new);

	public PatrolMarksPayload {
		marks = List.copyOf(marks);
	}

	@Override
	public Type<PatrolMarksPayload> type() {
		return TYPE;
	}
}
