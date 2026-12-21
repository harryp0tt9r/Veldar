package dev.veldar.artifact;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import io.netty.buffer.ByteBuf;

import net.minecraft.core.UUIDUtil;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.players.NameAndId;
import net.minecraft.util.ExtraCodecs;

/**
 * One «Зарубка»: a line of item history. kind picks the text (veldar.notch.<kind>), args fill it, day is the overworld
 * day, who is the player the notch is about (names in args are display only), pinned notches survive eviction.
 */
public record Notch(String kind, List<String> args, int day, Optional<UUID> who, boolean pinned) {
	public static final int MAX_ARG = 32, MAX_ARGS = 3;
	public static final String ISSUED = "issued", FRAMED = "framed", UNKNOWN = "unknown";
	// The first Ether rite (0.2.5): its text carries the day itself, «Пробуждение: день N»
	public static final String AWAKENING = "awakening", SATURATION = "saturation", ABYSS = "abyss", ASCENSION = "ascension";
	public static final String SMITH = "smith";

	public static final Codec<Notch> CODEC = RecordCodecBuilder.create(i -> i.group(
		ArtifactMemory.KEY.fieldOf("kind").forGetter(Notch::kind),
		Codec.list(Codec.string(0, MAX_ARG), 0, MAX_ARGS).optionalFieldOf("args", List.of()).forGetter(Notch::args),
		ExtraCodecs.NON_NEGATIVE_INT.optionalFieldOf("day", 0).forGetter(Notch::day),
		UUIDUtil.CODEC.optionalFieldOf("who").forGetter(Notch::who),
		Codec.BOOL.optionalFieldOf("pinned", false).forGetter(Notch::pinned)
	).apply(i, Notch::new));

	public static final StreamCodec<ByteBuf, Notch> STREAM_CODEC = StreamCodec.composite(
		ByteBufCodecs.stringUtf8(ArtifactMemory.MAX_KEY), Notch::kind,
		ByteBufCodecs.stringUtf8(MAX_ARG).apply(ByteBufCodecs.list(MAX_ARGS)), Notch::args,
		ByteBufCodecs.VAR_INT, Notch::day,
		ByteBufCodecs.optional(UUIDUtil.STREAM_CODEC), Notch::who,
		ByteBufCodecs.BOOL, Notch::pinned,
		Notch::new);

	// Values written by code are trimmed to the codec limits, a bad kind from stream input becomes "unknown"
	public Notch {
		if (!ArtifactMemory.isValidKey(kind)) kind = UNKNOWN;
		List<String> trimmed = new ArrayList<>(Math.min(args.size(), MAX_ARGS));
		for (String arg : args) {
			if (trimmed.size() == MAX_ARGS) break;
			String s = arg == null ? "" : arg;
			trimmed.add(s.length() > MAX_ARG ? s.substring(0, MAX_ARG) : s);
		}
		args = List.copyOf(trimmed);
		day = Math.max(0, day);
	}

	public static Notch issued(NameAndId target, int day) {
		return new Notch(ISSUED, List.of(target.name()), day, Optional.of(target.id()), true);
	}

	public static Notch framed(NameAndId owner, int day) {
		return new Notch(FRAMED, List.of(owner.name()), day, Optional.of(owner.id()), true);
	}

	public static Notch smith(NameAndId crafter, int day) {
		return new Notch(SMITH, List.of(crafter.name()), day, Optional.of(crafter.id()), true);
	}

	// «Пробуждение: день N», N the world's day counted from 1; pinned. The day field keeps the zero-based day like every notch
	public static Notch awakening(NameAndId who, int dayNumber) {
		return etherRite(AWAKENING, who, dayNumber);
	}

	public static Notch etherRite(String kind, NameAndId who, int dayNumber) {
		return new Notch(kind, List.of(Integer.toString(dayNumber)), Math.max(0, dayNumber - 1), Optional.of(who.id()), true);
	}

	// Whether the text already says the day, so a tooltip line does not add «(день N)» to it
	public boolean selfDated() {
		return AWAKENING.equals(kind) || SATURATION.equals(kind) || ABYSS.equals(kind) || ASCENSION.equals(kind);
	}

	// Monotonic day number of the server: overworld game time / 24000
	public static int day(MinecraftServer server) {
		return (int) Math.min(Integer.MAX_VALUE, server.overworld().getGameTime() / 24000L);
	}

	public static String translationKey(String kind) {
		return "veldar.notch." + kind;
	}

	// An unknown kind (written by a later version or by data) still shows as its plain id
	public Component text() {
		return Component.translatableWithFallback(translationKey(kind), kind, args.toArray());
	}
}
