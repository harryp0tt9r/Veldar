package dev.veldar.crafting;

import java.io.IOException;

import com.google.gson.JsonParser;
import com.mojang.serialization.Codec;
import com.mojang.serialization.JsonOps;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.fabricmc.fabric.api.resource.v1.DataResourceLoader;

import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimplePreparableReloadListener;
import net.minecraft.util.profiling.ProfilerFiller;

import dev.veldar.Veldar;
import dev.veldar.mana.ManaRules;

record CrystalChargerSettings(int chargeTicks, int etherCenti, int opalChargeTicks) {
	static final int MAX_TICKS = 32_767;
	private static final Identifier FILE = Veldar.id("veldar/crystal_charger.json");
	private static final CrystalChargerSettings DEFAULT = new CrystalChargerSettings(200, 0, 200);
	private static final Codec<CrystalChargerSettings> CODEC = RecordCodecBuilder.create(instance -> instance.group(
		Codec.intRange(1, MAX_TICKS).fieldOf("charge_ticks").forGetter(CrystalChargerSettings::chargeTicks),
		Codec.intRange(0, ManaRules.CODE_CAP * 100).fieldOf("ether_centi").forGetter(CrystalChargerSettings::etherCenti),
		Codec.intRange(1, MAX_TICKS).optionalFieldOf("opal_charge_ticks", DEFAULT.opalChargeTicks())
			.forGetter(CrystalChargerSettings::opalChargeTicks)
	).apply(instance, CrystalChargerSettings::new));

	private static volatile CrystalChargerSettings current = DEFAULT;

	static CrystalChargerSettings current() {
		return current;
	}

	static void register() {
		DataResourceLoader.get().registerReloadListener(Veldar.id("crystal_charger"), registries -> new Loader());
	}

	private static final class Loader extends SimplePreparableReloadListener<CrystalChargerSettings> {
		@Override
		protected CrystalChargerSettings prepare(ResourceManager manager, ProfilerFiller profiler) {
			var resource = manager.getResource(FILE);
			if (resource.isEmpty()) return DEFAULT;
			try (var reader = resource.orElseThrow().openAsReader()) {
				return CODEC.parse(JsonOps.INSTANCE, JsonParser.parseReader(reader)).getOrThrow();
			} catch (IOException | RuntimeException error) {
				throw new IllegalArgumentException("Invalid charger settings " + FILE, error);
			}
		}

		@Override
		protected void apply(CrystalChargerSettings next, ResourceManager manager, ProfilerFiller profiler) {
			current = next;
		}
	}
}
