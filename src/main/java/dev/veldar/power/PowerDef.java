package dev.veldar.power;

import java.util.List;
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
 * <p>
 * drip holds the drop prices of a class П power (0.2.2): one entry per trigger, or one per-second entry; the file writes
 * a single entry as an object and several as a list. Empty for every power that is not class П.
 * <p>
 * defaultOn is the state a TOGGLE reads for a player who never flipped it (0.2.4; default_on in the file, true when
 * absent: the Skript rule «absent = on»). Подруб is off until the first press of H, Отвод is on. Other kinds ignore it.
 * skill makes a TOGGLE answer only H while sneaking (0.3.2).
 */
public record PowerDef(Identifier id, PowerKind kind, Map<String, Float> params, Optional<Identifier> property, Optional<String> strength,
		boolean silentInCombat, List<DripEntry> drip, boolean defaultOn, boolean skill) {
	// One entry or a list of them; always written as a list
	private static final Codec<List<DripEntry>> DRIP_CODEC = Codec.withAlternative(DripEntry.CODEC.listOf(), DripEntry.CODEC, List::of);

	public static final Codec<PowerDef> CODEC = RecordCodecBuilder.create(i -> i.group(
		Identifier.CODEC.fieldOf("id").forGetter(PowerDef::id),
		PowerKind.CODEC.fieldOf("kind").forGetter(PowerDef::kind),
		Codec.unboundedMap(Codec.STRING, Codec.FLOAT).optionalFieldOf("params", Map.of()).forGetter(PowerDef::params),
		Identifier.CODEC.optionalFieldOf("property").forGetter(PowerDef::property),
		Codec.STRING.optionalFieldOf("strength").forGetter(PowerDef::strength),
		Codec.BOOL.optionalFieldOf("silent_in_combat", false).forGetter(PowerDef::silentInCombat),
		DRIP_CODEC.optionalFieldOf("drip", List.of()).forGetter(PowerDef::drip),
		Codec.BOOL.optionalFieldOf("default_on", true).forGetter(PowerDef::defaultOn),
		Codec.BOOL.optionalFieldOf("skill", false).forGetter(PowerDef::skill)
	).apply(i, PowerDef::new));

	// The body of a power file: everything but the id
	private record Body(PowerKind kind, Map<String, Float> params, Optional<Identifier> property, Optional<String> strength, boolean silentInCombat,
			List<DripEntry> drip, boolean defaultOn, boolean skill) {
		static final Codec<Body> CODEC = RecordCodecBuilder.create(i -> i.group(
			PowerKind.CODEC.fieldOf("kind").forGetter(Body::kind),
			Codec.unboundedMap(Codec.STRING, Codec.FLOAT).optionalFieldOf("params", Map.of()).forGetter(Body::params),
			Identifier.CODEC.optionalFieldOf("property").forGetter(Body::property),
			Codec.STRING.optionalFieldOf("strength").forGetter(Body::strength),
			Codec.BOOL.optionalFieldOf("silent_in_combat", false).forGetter(Body::silentInCombat),
			DRIP_CODEC.optionalFieldOf("drip", List.of()).forGetter(Body::drip),
			Codec.BOOL.optionalFieldOf("default_on", true).forGetter(Body::defaultOn),
			Codec.BOOL.optionalFieldOf("skill", false).forGetter(Body::skill)
		).apply(i, Body::new));
	}

	// The codec of the file whose path gave this id
	public static Codec<PowerDef> fileCodec(Identifier id) {
		return Body.CODEC.xmap(body -> new PowerDef(id, body.kind(), body.params(), body.property(), body.strength(), body.silentInCombat(), body.drip(),
				body.defaultOn(), body.skill()),
			def -> new Body(def.kind(), def.params(), def.property(), def.strength(), def.silentInCombat(), def.drip(), def.defaultOn(), def.skill()));
	}

	public PowerDef {
		params = Map.copyOf(params);
		drip = List.copyOf(drip);
	}

	// The pre-0.3.2 shapes: no skill
	public PowerDef(Identifier id, PowerKind kind, Map<String, Float> params, Optional<Identifier> property, Optional<String> strength,
			boolean silentInCombat, List<DripEntry> drip, boolean defaultOn) {
		this(id, kind, params, property, strength, silentInCombat, drip, defaultOn, false);
	}

	public PowerDef(Identifier id, PowerKind kind, Map<String, Float> params, Optional<Identifier> property, Optional<String> strength,
			boolean silentInCombat, List<DripEntry> drip) {
		this(id, kind, params, property, strength, silentInCombat, drip, true);
	}

	public PowerDef(Identifier id, PowerKind kind, Map<String, Float> params, Optional<Identifier> property, Optional<String> strength,
			boolean silentInCombat) {
		this(id, kind, params, property, strength, silentInCombat, List.of(), true);
	}

	public PowerDef(Identifier id, PowerKind kind, Map<String, Float> params) {
		this(id, kind, params, Optional.empty(), Optional.empty(), false, List.of(), true);
	}

	// The same def with another state for a toggle nobody flipped
	public PowerDef withDefaultOn(boolean on) {
		return new PowerDef(id, kind, params, property, strength, silentInCombat, drip, on, skill);
	}

	// The drop this trigger pays, if the power names the trigger
	public Optional<DripEntry.Triggered> dripTrigger(String trigger) {
		for (DripEntry entry : drip) {
			if (entry instanceof DripEntry.Triggered triggered && triggered.trigger().equals(trigger)) return Optional.of(triggered);
		}
		return Optional.empty();
	}

	// The per-second price (Торная дорога), if the power has one
	public Optional<DripEntry.PerSecond> dripPerSecond() {
		for (DripEntry entry : drip) {
			if (entry instanceof DripEntry.PerSecond perSecond) return Optional.of(perSecond);
		}
		return Optional.empty();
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
