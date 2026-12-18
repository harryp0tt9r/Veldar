package dev.veldar.fx;

import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.world.level.block.SoundType;

import dev.veldar.Veldar;

/** Registered before blocks and item components capture their sound holders. */
public enum VeldarSound {
	ADDER_BITE("adder.bite"),
	ADDER_CRAWL("adder.crawl"),
	ADDER_RELEASE("adder.release"),
	ADDER_TIMEOUT("adder.timeout"),
	BASALT_BREAK("basalt.break"),
	BASALT_PLACE("basalt.place"),
	BASALT_STEP("basalt.step"),
	BASALT_TAP("basalt.tap"),
	BINDWEED_ARRIVE("bindweed.arrive"),
	BINDWEED_START("bindweed.start"),
	BINDWEED_WALL("bindweed.wall"),
	BRONZE_BREAK("bronze.break"),
	BRONZE_PLACE("bronze.place"),
	BRONZE_STEP("bronze.step"),
	BRONZE_TAP("bronze.tap"),
	CHASE_MARK("chase.mark"),
	CHASE_STEER("chase.steer"),
	CRUCIBLE_DRAW("crucible.draw"),
	CRUCIBLE_FAIL("crucible.fail"),
	CRUCIBLE_FINISH("crucible.finish"),
	CRUCIBLE_FOCUS("crucible.focus"),
	CRUCIBLE_IGNITE("crucible.ignite"),
	CRUCIBLE_OFFER("crucible.offer"),
	CRYSTAL_BREAK("crystal.break"),
	CRYSTAL_PLACE("crystal.place"),
	CRYSTAL_STEP("crystal.step"),
	CRYSTAL_TAP("crystal.tap"),
	CUE_ACK("cue.ack"),
	CUE_DONE("cue.done"),
	CUE_EMPTY("cue.empty"),
	CUE_INTERRUPT("cue.interrupt"),
	CUE_REFUSE("cue.refuse"),
	DROUGHT_CENSUS("drought.census"),
	DROUGHT_WHEEZE("drought.wheeze"),
	ETHER_CRITICAL("ether.critical"),
	ETHER_DRINK("ether.drink"),
	ETHER_SHARD("ether.shard"),
	ETHER_VOID_ENTRY("ether.void_entry"),
	FACELESS_KNOCK("faceless.knock"),
	CRAWLER_OPEN("crawler.open"),
	GEAR_MASTER("gear.master"),
	GEAR_VELADIUM("gear.veladium"),
	GRAVE_CANDLE("grave.candle"),
	HEARTH_APPROACH("hearth.approach"),
	HEARTH_ARRIVE("hearth.arrive"),
	HEARTH_BIND("hearth.bind"),
	HEARTH_CANCEL("hearth.cancel"),
	HEARTH_CHARGE("hearth.charge"),
	HEARTH_DEPART("hearth.depart"),
	HEARTH_FLARE("hearth.flare"),
	HERB_BREAK("herb.break"),
	HERB_PLACE("herb.place"),
	HERB_STEP("herb.step"),
	HERB_TAP("herb.tap"),
	IRON_ABSORB("iron.absorb"),
	IRON_EXHAUST("iron.exhaust"),
	IRON_RAISE("iron.raise"),
	IRON_RESCUE("iron.rescue"),
	IRON_SNAP("iron.snap"),
	IRON_STRIKE("iron.strike"),
	IRON_SURETY("iron.surety"),
	IRON_TOCSIN("iron.tocsin"),
	IRON_TRANSFER("iron.transfer"),
	MEMORY_RISE("memory.rise"),
	OBELISK_DRAIN("obelisk.drain"),
	PATROL_START("patrol.start"),
	PATROL_WICKET("patrol.wicket"),
	RECALL_CALL("recall.call"),
	RECALL_RETURN("recall.return"),
	RESIN_RELEASE("resin.release"),
	RESIN_ROAR("resin.roar"),
	RESIN_SWEEP("resin.sweep"),
	RITE_FINISH("rite.finish"),
	RITE_START("rite.start"),
	STAR_BOUNCE("star.bounce"),
	STAR_CRASH("star.crash"),
	STAR_LAND("star.land"),
	STAR_LEAP("star.leap"),
	STATION_CHARGED("station.charged"),
	STATION_FORGE("station.forge"),
	STATION_INSERT("station.insert"),
	STATION_TAKE("station.take"),
	STATION_WEAVE("station.weave"),
	TRENCH_COLUMN("trench.column"),
	TRENCH_PRESS("trench.press"),
	VEIN_DROP("vein.drop"),
	VEIN_NOTE("vein.note"),
	WIND_WAYMARKS("wind.waymarks"),
	WOOD_BREAK("wood.break"),
	WOOD_PLACE("wood.place"),
	WOOD_STEP("wood.step"),
	WOOD_TAP("wood.tap");

	public static final SoundType BASALT = material(0.92F, 0.84F, BASALT_BREAK, BASALT_STEP, BASALT_PLACE, BASALT_TAP);
	public static final SoundType BRONZE = material(0.84F, 0.96F, BRONZE_BREAK, BRONZE_STEP, BRONZE_PLACE, BRONZE_TAP);
	public static final SoundType CRYSTAL = material(0.76F, 1.12F, CRYSTAL_BREAK, CRYSTAL_STEP, CRYSTAL_PLACE, CRYSTAL_TAP);
	public static final SoundType WOOD = material(0.86F, 1F, WOOD_BREAK, WOOD_STEP, WOOD_PLACE, WOOD_TAP);
	public static final SoundType HERB = material(0.7F, 1.08F, HERB_BREAK, HERB_STEP, HERB_PLACE, HERB_TAP);

	private final Holder.Reference<SoundEvent> holder;
	private final SoundEvent event;

	VeldarSound(String path) {
		Identifier id = Veldar.id(path);
		event = SoundEvent.createVariableRangeEvent(id);
		holder = Registry.registerForHolder(BuiltInRegistries.SOUND_EVENT, id, event);
	}

	private static SoundType material(float volume, float pitch, VeldarSound crush, VeldarSound step, VeldarSound place, VeldarSound hit) {
		return new SoundType(volume, pitch, crush.event(), step.event(), place.event(), hit.event(), place.event());
	}

	public Holder<SoundEvent> holder() {
		return holder;
	}

	public SoundEvent event() {
		return event;
	}

	public Identifier id() {
		return event().location();
	}

	public static void init() {
	}
}
