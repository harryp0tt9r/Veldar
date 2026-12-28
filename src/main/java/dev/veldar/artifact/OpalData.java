package dev.veldar.artifact;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.core.component.DataComponents;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;

import dev.veldar.Veldar;
import dev.veldar.item.VeldarComponents;
import dev.veldar.item.VeldarItems;

/** A transferable core. Names use the ordinary anvil component on the loose item. */
public record OpalData(Optional<Identifier> type, List<Identifier> tuning, int charge, Optional<Component> name) {
	public static final int FULL = 100;
	public static final OpalData CLEAN = new OpalData(Optional.empty(), List.of(), 0, Optional.empty());
	public static final Codec<OpalData> CODEC = RecordCodecBuilder.create(i -> i.group(
		Identifier.CODEC.optionalFieldOf("type").forGetter(OpalData::type),
		Identifier.CODEC.listOf().optionalFieldOf("tuning", List.of()).forGetter(OpalData::tuning),
		Codec.intRange(0, FULL).optionalFieldOf("charge", 0).forGetter(OpalData::charge),
		ComponentSerialization.CODEC.optionalFieldOf("name").forGetter(OpalData::name)
	).apply(i, OpalData::new));

	public static final StreamCodec<RegistryFriendlyByteBuf, OpalData> STREAM_CODEC = StreamCodec.composite(
		ByteBufCodecs.optional(Identifier.STREAM_CODEC), OpalData::type,
		Identifier.STREAM_CODEC.apply(ByteBufCodecs.list()), OpalData::tuning,
		ByteBufCodecs.VAR_INT, OpalData::charge,
		ByteBufCodecs.optional(ComponentSerialization.TRUSTED_STREAM_CODEC), OpalData::name,
		OpalData::new);

	public OpalData {
		tuning = tuning.stream().distinct().sorted(Comparator.comparing(Identifier::toString)).toList();
		charge = Math.clamp(charge, 0, FULL);
	}

	public static OpalData fromItem(ItemStack stack) {
		OpalData core = stack.getOrDefault(VeldarComponents.OPAL, CLEAN);
		return new OpalData(core.type, core.tuning, core.charge, Optional.ofNullable(stack.get(DataComponents.CUSTOM_NAME)));
	}

	public ItemStack toItem() {
		ItemStack stack = new ItemStack(VeldarItems.OPAL);
		stack.set(VeldarComponents.OPAL, new OpalData(type, tuning, charge, Optional.empty()));
		name.ifPresent(component -> stack.set(DataComponents.CUSTOM_NAME, component));
		return stack;
	}

	public OpalData charged() {
		return new OpalData(type, tuning, FULL, name);
	}

	public OpalData withTuning(Identifier itemType, Identifier node) {
		List<Identifier> next = new ArrayList<>(tuning);
		next.add(node);
		return new OpalData(Optional.of(itemType), next, charge, name);
	}

	public boolean fits(Identifier itemType) {
		return type.map(itemType::equals).orElse(tuning.isEmpty());
	}

	public static Optional<Identifier> typeOfMaster(Identifier master) {
		if (!master.getNamespace().equals(Veldar.MOD_ID)) return Optional.empty();
		String type = switch (master.getPath()) {
			case "dry_wind" -> "sword";
			case "snake_tongue" -> "bow";
			case "great_serpent" -> "pickaxe";
			case "windfall" -> "axe";
			case "earth_rumble" -> "shovel";
			case "night_hag" -> "helmet";
			case "iron_heart" -> "chestplate";
			case "storm_petrel" -> "leggings";
			case "starfall" -> "boots";
			case "lodestar" -> "compass";
			default -> null;
		};
		return Optional.ofNullable(type).map(Veldar::id);
	}
}
