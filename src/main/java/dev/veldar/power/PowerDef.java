package dev.veldar.power;

import java.util.Map;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.Identifier;

/**
 * What a power is: its stable id, its kind and its base parameters. How a source grants it is a PowerGrant. Ids are
 * stable once shipped: toggles are stored by them. JSON (data/veldar/power/*.json) in 0.2.
 */
public record PowerDef(Identifier id, PowerKind kind, Map<String, Float> params) {
	public static final Codec<PowerDef> CODEC = RecordCodecBuilder.create(i -> i.group(
		Identifier.CODEC.fieldOf("id").forGetter(PowerDef::id),
		PowerKind.CODEC.fieldOf("kind").forGetter(PowerDef::kind),
		Codec.unboundedMap(Codec.STRING, Codec.FLOAT).optionalFieldOf("params", Map.of()).forGetter(PowerDef::params)
	).apply(i, PowerDef::new));

	public PowerDef {
		params = Map.copyOf(params);
	}

	public static String nameKey(Identifier power) {
		return power.getNamespace() + ".power." + power.getPath();
	}

	// The in-game name, veldar.power.<path>; an id without a lang entry shows as itself
	public static MutableComponent name(Identifier power) {
		return Component.translatableWithFallback(nameKey(power), power.toString());
	}

	public MutableComponent name() {
		return name(id);
	}
}
