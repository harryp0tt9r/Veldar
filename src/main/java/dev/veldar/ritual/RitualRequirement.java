package dev.veldar.ritual;

import java.util.Set;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.raid.Raid;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;
import net.minecraft.world.item.component.WrittenBookContent;

public record RitualRequirement(Identifier item, int count, boolean signedByOwner, boolean poison,
		boolean weakness, boolean ominous) {
	public static final Set<String> FIELDS = Set.of("item", "count", "signed_by_owner", "poison", "weakness", "ominous");
	public static final Codec<RitualRequirement> CODEC = RecordCodecBuilder.create(i -> i.group(
		Identifier.CODEC.fieldOf("item").forGetter(RitualRequirement::item),
		Codec.intRange(1, 64).fieldOf("count").forGetter(RitualRequirement::count),
		Codec.BOOL.optionalFieldOf("signed_by_owner", false).forGetter(RitualRequirement::signedByOwner),
		Codec.BOOL.optionalFieldOf("poison", false).forGetter(RitualRequirement::poison),
		Codec.BOOL.optionalFieldOf("weakness", false).forGetter(RitualRequirement::weakness),
		Codec.BOOL.optionalFieldOf("ominous", false).forGetter(RitualRequirement::ominous)
	).apply(i, RitualRequirement::new));

	public RitualRequirement(Identifier item, int count, boolean signedByOwner, boolean poison) {
		this(item, count, signedByOwner, poison, false, false);
	}

	public RitualRequirement single() {
		return new RitualRequirement(item, 1, signedByOwner, poison, weakness, ominous);
	}

	public boolean matches(ItemStack stack, Player owner) {
		if (!stack.is(BuiltInRegistries.ITEM.get(item).orElseThrow().value()) || stack.getCount() < count) return false;
		if (signedByOwner) {
			WrittenBookContent content = stack.get(DataComponents.WRITTEN_BOOK_CONTENT);
			if (content == null || !content.author().equals(owner.getGameProfile().name())) return false;
		}
		if (poison) {
			PotionContents contents = stack.get(DataComponents.POTION_CONTENTS);
			if (contents == null || !contents.is(Potions.POISON)) return false;
		}
		if (weakness) {
			PotionContents contents = stack.get(DataComponents.POTION_CONTENTS);
			if (contents == null || !contents.is(Potions.WEAKNESS) && !contents.is(Potions.LONG_WEAKNESS)) return false;
		}
		if (ominous) {
			ItemStack banner = Raid.getOminousBannerInstance(owner.registryAccess().lookupOrThrow(Registries.BANNER_PATTERN));
			return java.util.Objects.equals(stack.get(DataComponents.BANNER_PATTERNS), banner.get(DataComponents.BANNER_PATTERNS));
		}
		return true;
	}

	public boolean validShape() {
		return signedByOwner == item.equals(BuiltInRegistries.ITEM.getKey(Items.WRITTEN_BOOK))
			&& (!poison || item.equals(BuiltInRegistries.ITEM.getKey(Items.TIPPED_ARROW)))
			&& (!weakness || item.equals(BuiltInRegistries.ITEM.getKey(Items.SPLASH_POTION)))
			&& (!ominous || item.equals(Identifier.withDefaultNamespace("white_banner")));
	}
}
