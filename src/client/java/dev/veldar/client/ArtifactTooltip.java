package dev.veldar.client;

import java.util.ArrayList;
import java.util.Map;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Function;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponentGetter;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.Item;

import net.fabricmc.fabric.api.item.v1.ItemComponentTooltipProviderRegistry;

import dev.veldar.artifact.ArtifactData;
import dev.veldar.artifact.ArtifactMemory;
import dev.veldar.artifact.Grant;
import dev.veldar.artifact.Notch;
import dev.veldar.artifact.Notches;
import dev.veldar.artifact.Socket;
import dev.veldar.channel.PersonalAnchor;
import dev.veldar.item.VeldarComponents;
import dev.veldar.master.MasterDef;
import dev.veldar.master.MasterHints;
import dev.veldar.master.Masters;
import dev.veldar.memory.MemoryDef;
import dev.veldar.memory.MemoryRules;

/**
 * Tooltip lines of veldar:artifact and veldar:notches, placed after the lore (between the enchantments and the
 * attributes). Creative search trees build tooltips on a background thread, so this reads only the stack's immutable
 * components and the immutable registry view (ClientMasterView), and asks for Shift only on the client thread.
 */
public final class ArtifactTooltip {
	static final int VISIBLE_NOTCHES = 3;

	private ArtifactTooltip() {
	}

	public static void register() {
		ItemComponentTooltipProviderRegistry.addAfter(DataComponents.LORE, VeldarComponents.ARTIFACT,
			data -> (context, lines, flag, components) -> artifact(data, components, lines));
		// Notches on a stack that is not an artifact (0.4: smith notches on crafted gear); artifacts render their own
		ItemComponentTooltipProviderRegistry.addAfter(DataComponents.LORE, VeldarComponents.NOTCHES,
			notches -> (context, lines, flag, components) -> {
				if (components.get(VeldarComponents.ARTIFACT) == null) notches(notches, lines);
			});
	}

	static void artifact(ArtifactData data, DataComponentGetter components, Consumer<Component> lines) {
		// Masters use the live registry view when available. Player artifacts use their component.
		ClientMasterView.Status status = ClientMasterView.status(data);
		Optional<Grant> owner = data.owner();
		List<Grant> allowed = data.allowed();
		int stage = data.stage();
		boolean socketed = ClientMasterView.hasCompatibleOpal(data, components, status);
		if (status instanceof ClientMasterView.Issued issued) {
			owner = issued.entry().owner();
			allowed = issued.entry().allowed();
			stage = issued.entry().stage();
		}
		if (data.isMaster()) {
			lines.accept(Component.translatable("veldar.tooltip.master", stageName(stage)).withStyle(ChatFormatting.DARK_GRAY));
			if (socketed) {
				var opal = components.get(VeldarComponents.OPAL);
				lines.accept(Component.translatable("veldar.opal.in_socket", opal.name()
					.orElseGet(() -> Component.translatable("item.veldar.opal"))).withStyle(ChatFormatting.GRAY));
			}
		} else {
			lines.accept(Component.translatable("veldar.tooltip.artifact").withStyle(ChatFormatting.DARK_GRAY));
		}
		if (status instanceof ClientMasterView.Invalid) {
			lines.accept(Component.translatable("veldar.tooltip.invalid").withStyle(ChatFormatting.GRAY));
		} else {
			lines.accept(labelled("veldar.tooltip.owner", owner.map(ArtifactTooltip::name).orElseGet(ArtifactTooltip::nobody)));
			lines.accept(labelled("veldar.tooltip.allowed", names(allowed)));
		}

		Optional<MasterDef> master = data.master().flatMap(Masters::byId);
		if (master.isPresent() && master.get().descLines() > 0) {
			lines.accept(Component.empty());
			for (Component line : master.get().description(keyName())) lines.accept(line.copy().withStyle(ChatFormatting.GRAY));
			// Describe the powers an issued item has reached
			if (socketed) {
				for (Component line : MasterHints.lines(master.get(), stage, keyName())) lines.accept(line.copy().withStyle(ChatFormatting.DARK_AQUA));
			}
		}

		List<Component> body = new ArrayList<>();
		if (!data.sockets().isEmpty()) body.add(labelled("veldar.tooltip.sockets", sockets(data.sockets())));
		memory(components, body::add);
		// The player's own Ether, from the payload, once the server told it (the flask draws the same numbers)
		if (data.isMaster()) {
			ClientMana.View mana = ClientMana.get();
			if (mana != null) body.add(ClientMana.line(mana, ChatFormatting.GRAY));
		}
		if (!body.isEmpty()) {
			lines.accept(Component.empty());
			body.forEach(lines);
		}

		if (socketed && Minecraft.getInstance().isSameThread() && data.master().filter(PersonalAnchor.LODESTAR::equals).isPresent()) {
			lines.accept(Component.translatable("veldar.lodestar.hint", VeldarKeys.keyLabel(VeldarKeys.TRAVEL)).withStyle(ChatFormatting.GOLD));
		}
		var anchor = components.get(VeldarComponents.PERSONAL_ANCHOR);
		var viewer = Minecraft.getInstance().player;
		if (anchor != null && viewer != null && anchor.owner().equals(viewer.getUUID())) {
			lines.accept(Component.translatable("veldar.anchor.tooltip", anchor.label()).withStyle(ChatFormatting.DARK_AQUA));
		}
		Notches notches = components.get(VeldarComponents.NOTCHES);
		if (notches != null && !notches.isEmpty()) notches(notches, lines);
		if (stage >= 3 && !(status instanceof ClientMasterView.Invalid)) {
			var census = components.getOrDefault(VeldarComponents.CENSUS, Map.<Identifier, Integer>of());
			census.entrySet().stream().sorted(Map.Entry.<Identifier, Integer>comparingByValue().reversed()
				.thenComparing(Map.Entry.comparingByKey())).limit(3).forEach(entry -> {
					BuiltInRegistries.ENTITY_TYPE.get(entry.getKey()).ifPresent(type -> lines.accept(
						Component.translatable("veldar.tooltip.census", type.value().getDescription(), entry.getValue()).withStyle(ChatFormatting.GRAY)));
				});
		}

	}

	static void notches(Notches notches, Consumer<Component> lines) {
		List<Notch> all = notches.entries();
		boolean showAll = all.size() <= VISIBLE_NOTCHES || shiftDown();
		List<Notch> shown = showAll ? all : all.subList(all.size() - VISIBLE_NOTCHES, all.size());
		lines.accept(Component.translatable("veldar.tooltip.notches").withStyle(ChatFormatting.GRAY));
		for (Notch notch : shown) {
			// A notch whose text names the day itself (the first Ether rite) needs no «(день N)» after it
			Component text = notch.selfDated() ? notch.text() : Component.translatable("veldar.tooltip.notch_line", notch.text(), notch.day());
			lines.accept(Component.literal(" ").append(text).withStyle(ChatFormatting.WHITE));
		}
		if (!showAll) {
			lines.accept(Component.translatable("veldar.tooltip.notches_more", all.size() - VISIBLE_NOTCHES, Component.literal("Shift"))
				.withStyle(ChatFormatting.DARK_GRAY));
		}
	}

	// «Память: <n> <unit>» and one line per reached tier
	private static void memory(DataComponentGetter components, Consumer<Component> lines) {
		// Masters by their id, everything else by the item's group
		Optional<MemoryDef> def = MemoryRules.master(components)
			.or(() -> itemOf(components).flatMap(item -> MemoryRules.def(item, components)));
		if (def.isEmpty()) return;
		MemoryDef d = def.get();
		ArtifactMemory memory = components.getOrDefault(VeldarComponents.MEMORY, ArtifactMemory.EMPTY);
		int value = memory.get(d.counter());
		lines.accept(Component.translatable("veldar.tooltip.memory", value, Component.translatable(d.unitKey()))
			.withStyle(ChatFormatting.DARK_GRAY));
		int tier = d.tier(value);
		for (int k = 1; k <= tier; k++) {
			lines.accept(Component.translatable(d.tierKey(k)).withStyle(ChatFormatting.LIGHT_PURPLE));
		}
	}

	/**
	 * The provider sees the stack's components, not the stack. A vanilla base keeps its default item_model, which is
	 * its item id; a stack with a foreign model resolves to nothing and shows no memory line.
	 */
	private static Optional<Holder<Item>> itemOf(DataComponentGetter components) {
		Identifier model = components.get(DataComponents.ITEM_MODEL);
		if (model == null) return Optional.empty();
		return BuiltInRegistries.ITEM.get(model)
			.filter(holder -> model.equals(holder.value().components().get(DataComponents.ITEM_MODEL)))
			.map(holder -> holder);
	}

	private static boolean shiftDown() {
		Minecraft minecraft = Minecraft.getInstance();
		return minecraft.isSameThread() && minecraft.hasShiftDown();
	}

	// A registered key mapping resolves its key name through SDL: off the client thread show the mapping's name instead
	private static Function<String, Component> keyName() {
		return Minecraft.getInstance().isSameThread() ? Component::keybind : Component::translatable;
	}

	private static Component stageName(int stage) {
		return Component.translatableWithFallback(ArtifactData.stageKey(stage), Integer.toString(stage));
	}

	private static MutableComponent labelled(String key, Component value) {
		return Component.translatable(key, value.copy().withStyle(ChatFormatting.WHITE)).withStyle(ChatFormatting.GRAY);
	}

	private static Component name(Grant grant) {
		return Component.literal(grant.name());
	}

	private static Component nobody() {
		return Component.translatable("veldar.tooltip.nobody");
	}

	private static Component names(List<Grant> grants) {
		if (grants.isEmpty()) return nobody();
		List<String> names = new ArrayList<>(grants.size());
		for (Grant g : grants) names.add(g.name());
		return Component.literal(String.join(", ", names));
	}

	private static Component sockets(List<Socket> sockets) {
		MutableComponent out = Component.empty();
		for (int i = 0; i < sockets.size(); i++) {
			if (i > 0) out.append(", ");
			out.append(Component.translatable(sockets.get(i).state().translationKey()));
		}
		return out;
	}
}
