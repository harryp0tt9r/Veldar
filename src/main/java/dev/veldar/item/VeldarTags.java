package dev.veldar.item;

import net.minecraft.core.registries.Registries;
import net.minecraft.tags.TagKey;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;

import dev.veldar.Veldar;

public final class VeldarTags {
	// Frameable items (0.1 stand-in for the forge's «оправа»): EMPTY, EMPTY / EMPTY, EMPTY, DORMANT
	public static final TagKey<Item> FRAME_TWO = TagKey.create(Registries.ITEM, Veldar.id("frame/two_sockets"));
	public static final TagKey<Item> FRAME_THREE = TagKey.create(Registries.ITEM, Veldar.id("frame/three_sockets"));

	// Damage a dropped master or Hearth item ignores: fire, lava, explosions, lightning, cactus
	public static final TagKey<DamageType> ARTIFACT_IMMUNE = TagKey.create(Registries.DAMAGE_TYPE, Veldar.id("artifact_immune"));

	// Repair material of the masters' metal: empty, since masters are unbreakable and netherite must not repair them
	public static final TagKey<Item> REPAIRS_MASTER = TagKey.create(Registries.ITEM, Veldar.id("repairs_master"));
	public static final TagKey<Item> REPAIRS_VELADIUM = TagKey.create(Registries.ITEM, Veldar.id("repairs_veladium"));

	// The four bosses the offensive powers leave alone, and the «вставшие» (the risen) Был человек needs; vanilla has no
	// boss tag (CanAffect)
	public static final TagKey<EntityType<?>> BOSSES = TagKey.create(Registries.ENTITY_TYPE, Veldar.id("bosses"));
	public static final TagKey<EntityType<?>> RISEN = TagKey.create(Registries.ENTITY_TYPE, Veldar.id("risen"));

	// The ores the Сердце жилы pulls (every vanilla ore, deepslate forms, nether gold and quartz; not ancient debris), and the
	// two families whose vein has no heart left standing (diamond, emerald)
	public static final TagKey<Block> VEIN_ORES = TagKey.create(Registries.BLOCK, Veldar.id("vein_ores"));
	public static final TagKey<Block> VEIN_NO_HEART = TagKey.create(Registries.BLOCK, Veldar.id("vein_no_heart"));

	// What the shovel of the Гул Земли digs fast: the ground of the 3x3 digging and of the Ров (and later the Западня)
	public static final TagKey<Block> EARTHWORKS_GROUND = TagKey.create(Registries.BLOCK, Veldar.id("earthworks_ground"));

	public static final TagKey<Block> BLACKENS_TO_EARTH = TagKey.create(Registries.BLOCK, Veldar.id("blackens_to_earth"));
	public static final TagKey<Block> BLACKENS_TO_STONE = TagKey.create(Registries.BLOCK, Veldar.id("blackens_to_stone"));
	public static final TagKey<Block> DIG_GROUND = TagKey.create(Registries.BLOCK, Veldar.id("dig_ground"));

	// The blocks that look put there by hand (planks, bricks, glass...): the Ров stops at them with «постройка»
	public static final TagKey<Block> TRENCH_BUILT = TagKey.create(Registries.BLOCK, Veldar.id("trench_built"));

	// The blocks the game's own builders leave alone (a nether portal made for a traveller, the End's arrival platform): the Hearth
	// and the death obelisk, whose halves are one block
	public static final TagKey<Block> PORTAL_SPARED = TagKey.create(Registries.BLOCK, Veldar.id("portal_spared"));

	// The stone of the pillars of the first Ether rite's «кострище»: cobblestone and the stone bricks
	public static final TagKey<Block> RITE_PILLAR = TagKey.create(Registries.BLOCK, Veldar.id("rite_pillar"));

	private VeldarTags() {
	}
}
