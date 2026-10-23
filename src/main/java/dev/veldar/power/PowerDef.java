package dev.veldar.power;

import java.util.Map;
import java.util.Optional;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.Identifier;

/**
 * What a power is: its stable id, its kind and its base parameters. How a source grants it is a PowerGrant. Ids are
 * stable once shipped: toggles are stored by them. Defined by data/veldar/veldar/power/&lt;path&gt;.json (the file's
 * path is the id, so the file body has no id field: fileCodec) and synced to clients inside the PowerTable (CODEC,
 * with the id).
 * <p>
 * property is the key of the strongest-wins rule among powers that touch one attribute (default: the power's own id)
 * and strength the parameter compared, silentInCombat silences the whole power while the holder's combat clock runs
 * (0.2.3). Attribute boosts are not in the codec yet: the first power that needs one adds them (0.2.9).
 */
public record PowerDef(Identifier id, PowerKind kind, Map<String, Float> params, Optional<Identifier> property, Optional<String> strength,
		boolean silentInCombat) {
	public static final Codec<PowerDef> CODEC = RecordCodecBuilder.create(i -> i.group(
		Identifier.CODEC.fieldOf("id").forGetter(PowerDef::id),
		PowerKind.CODEC.fieldOf("kind").forGetter(PowerDef::kind),
		Codec.unboundedMap(Codec.STRING, Codec.FLOAT).optionalFieldOf("params", Map.of()).forGetter(PowerDef::params),
		Identifier.CODEC.optionalFieldOf("property").forGetter(PowerDef::property),
		Codec.STRING.optionalFieldOf("strength").forGetter(PowerDef::strength),
		Codec.BOOL.optionalFieldOf("silent_in_combat", false).forGetter(PowerDef::silentInCombat)
	).apply(i, PowerDef::new));

	// The body of a power file: everything but the id
	private record Body(PowerKind kind, Map<String, Float> params, Optional<Identifier> property, Optional<String> strength, boolean silentInCombat) {
		static final Codec<Body> CODEC = RecordCodecBuilder.create(i -> i.group(
			PowerKind.CODEC.fieldOf("kind").forGetter(Body::kind),
			Codec.unboundedMap(Codec.STRING, Codec.FLOAT).optionalFieldOf("params", Map.of()).forGetter(Body::params),
			Identifier.CODEC.optionalFieldOf("property").forGetter(Body::property),
			Codec.STRING.optionalFieldOf("strength").forGetter(Body::strength),
			Codec.BOOL.optionalFieldOf("silent_in_combat", false).forGetter(Body::silentInCombat)
		).apply(i, Body::new));
	}

	// The codec of the file whose path gave this id
	public static Codec<PowerDef> fileCodec(Identifier id) {
		return Body.CODEC.xmap(body -> new PowerDef(id, body.kind(), body.params(), body.property(), body.strength(), body.silentInCombat()),
			def -> new Body(def.kind(), def.params(), def.property(), def.strength(), def.silentInCombat()));
	}

	public PowerDef {
		params = Map.copyOf(params);
	}

	public PowerDef(Identifier id, PowerKind kind, Map<String, Float> params) {
		this(id, kind, params, Optional.empty(), Optional.empty(), false);
	}

	// The strongest-wins key: the power's own id unless the file names another
	public Identifier propertyOrId() {
		return property.orElse(id);
	}

	public float param(String key, float fallback) {
		return params.getOrDefault(key, fallback);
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
