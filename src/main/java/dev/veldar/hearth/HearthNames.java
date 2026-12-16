package dev.veldar.hearth;

import java.util.Optional;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.core.GlobalPos;
import net.minecraft.server.level.ServerPlayer;

import dev.veldar.access.AccessService;
import dev.veldar.artifact.Artifacts;
import dev.veldar.channel.PersonalAnchor;
import dev.veldar.data.HearthData;
import dev.veldar.data.VeldarAttachments;
import dev.veldar.item.VeldarItems;
import dev.veldar.net.HearthNamePayload;

/** Two private labels, scoped to the actual positions so moving a Hearth cannot mislabel a destination. */
public record HearthNames(Optional<Label> home, Optional<Label> second) {
	public static final int LIMIT = 20;
	public static final HearthNames EMPTY = new HearthNames(Optional.empty(), Optional.empty());
	public record Label(GlobalPos point, String name) {
		static final Codec<Label> CODEC = RecordCodecBuilder.create(i -> i.group(
			GlobalPos.CODEC.fieldOf("point").forGetter(Label::point),
			Codec.STRING.fieldOf("name").forGetter(Label::name)
		).apply(i, Label::new));
	}

	public static final Codec<HearthNames> CODEC = RecordCodecBuilder.create(i -> i.group(
		Label.CODEC.optionalFieldOf("home").forGetter(HearthNames::home),
		Label.CODEC.optionalFieldOf("second").forGetter(HearthNames::second)
	).apply(i, HearthNames::new));

	public String name(boolean personal, GlobalPos point) {
		return (personal ? second : home).filter(label -> label.point().equals(point)).map(Label::name).orElse("");
	}

	public static boolean allowed(String name) {
		return name.length() <= LIMIT && name.codePoints().noneMatch(c -> c == '§' || Character.isISOControl(c)
			|| Character.getType(c) == Character.FORMAT || c == 0x2028 || c == 0x2029);
	}

	public static void rename(ServerPlayer player, HearthNamePayload request) {
		var server = player.level().getServer();
		if (!player.isAlive() || player.isSpectator() || !VeldarAttachments.runtime(player).admitAbilityRequest(server.getTickCount())) return;
		var stack = player.getMainHandItem();
		var data = Artifacts.data(stack);
		if (!stack.is(VeldarItems.LODESTAR) || data == null || !data.instance().equals(request.instance())
				|| !AccessService.canUse(player, stack).granted() || !allowed(request.name())) return;
		boolean personal = request.personal();
		if (personal && !PersonalAnchor.available(player, stack)) return;
		var current = personal ? HearthData.get(server).personal(player.getUUID()).map(PersonalAnchor.Binding::point)
			: HearthService.point(server);
		if (current.isEmpty() || !current.get().equals(request.point())) return;
		var names = player.getAttachedOrElse(VeldarAttachments.HEARTH_NAMES, EMPTY);
		String text = request.name().strip();
		Optional<Label> label = text.isBlank() ? Optional.empty() : Optional.of(new Label(current.get(), text));
		player.setAttached(VeldarAttachments.HEARTH_NAMES, personal ? new HearthNames(names.home, label) : new HearthNames(label, names.second));
	}
}
