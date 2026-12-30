package dev.veldar.hearth;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.core.GlobalPos;
import net.minecraft.server.level.ServerPlayer;

import dev.veldar.channel.PersonalAnchor;
import dev.veldar.data.VeldarAttachments;
import dev.veldar.net.HearthNamePayload;

/** Private labels, scoped to the positions they describe. */
public record HearthNames(Optional<Label> home, List<Label> personal) {
	public static final int LIMIT = 20;
	public static final HearthNames EMPTY = new HearthNames(Optional.empty(), List.of());

	public record Label(GlobalPos point, String name) {
		static final Codec<Label> CODEC = RecordCodecBuilder.create(i -> i.group(
			GlobalPos.CODEC.fieldOf("point").forGetter(Label::point),
			Codec.STRING.fieldOf("name").forGetter(Label::name)
		).apply(i, Label::new));
	}

	public static final Codec<HearthNames> CODEC = RecordCodecBuilder.create(i -> i.group(
		Label.CODEC.optionalFieldOf("home").forGetter(HearthNames::home),
		Label.CODEC.listOf().optionalFieldOf("personal", List.of()).forGetter(HearthNames::personal),
		Label.CODEC.optionalFieldOf("second").forGetter(names -> Optional.empty())
	).apply(i, (home, personal, legacy) -> new HearthNames(home,
		personal.isEmpty() ? legacy.stream().toList() : personal)));

	public HearthNames {
		personal = List.copyOf(personal);
	}

	public String name(boolean isPersonal, GlobalPos point) {
		return (isPersonal ? personal.stream() : home.stream())
			.filter(label -> label.point().equals(point)).map(Label::name).filter(HearthNames::allowed).findFirst().orElse("");
	}

	public static boolean allowed(String name) {
		return name.length() <= LIMIT && name.codePoints().noneMatch(c -> c == '§' || Character.isISOControl(c)
			|| Character.getType(c) == Character.FORMAT || c == 0x2028 || c == 0x2029);
	}

	public static void rename(ServerPlayer player, HearthNamePayload request) {
		var server = player.level().getServer();
		if (!HearthRoutes.canView(player, request.instance()) || !allowed(request.name())
			|| !VeldarAttachments.runtime(player).admitAbilityRequest(server.getTickCount())) return;
		GlobalPos point = request.point();
		boolean registered = request.personal() ? PersonalAnchor.owned(player, point) != null
			: HearthService.point(server).filter(point::equals).isPresent();
		if (!registered || !(HearthService.status(server, point) instanceof HearthStatus.Valid)) return;
		var names = player.getAttachedOrElse(VeldarAttachments.HEARTH_NAMES, EMPTY);
		String text = request.name().strip();
		player.setAttached(VeldarAttachments.HEARTH_NAMES, names.withName(request.personal(), point, text));
	}

	static void forget(ServerPlayer player, GlobalPos point) {
		var names = player.getAttachedOrElse(VeldarAttachments.HEARTH_NAMES, EMPTY);
		if (!names.name(true, point).isEmpty()) {
			player.setAttached(VeldarAttachments.HEARTH_NAMES, names.withName(true, point, ""));
		}
	}

	private HearthNames withName(boolean isPersonal, GlobalPos point, String text) {
		Optional<Label> label = text.isBlank() ? Optional.empty() : Optional.of(new Label(point, text));
		if (!isPersonal) return new HearthNames(label, personal);
		List<Label> updated = new ArrayList<>(personal);
		updated.removeIf(old -> old.point().equals(point));
		label.ifPresent(updated::add);
		return new HearthNames(home, updated);
	}
}
