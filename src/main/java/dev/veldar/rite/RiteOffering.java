package dev.veldar.rite;

import java.util.ArrayList;
import java.util.List;
import java.util.function.IntConsumer;
import java.util.function.Predicate;

import org.jspecify.annotations.Nullable;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.AABB;

/** An offering has two parts. All shards must be the same item, even if split across several stacks. */
public record RiteOffering(boolean inWater, TagKey<Item> ingots, int ingotCount, TagKey<Item> shards, int shardCount) {
	private static final Codec<TagKey<Item>> TAG = TagKey.hashedCodec(Registries.ITEM);
	public static final Codec<RiteOffering> CODEC = RecordCodecBuilder.create(i -> i.group(
		Codec.BOOL.fieldOf("in_water").forGetter(RiteOffering::inWater),
		TAG.fieldOf("ingots").forGetter(RiteOffering::ingots),
		Codec.intRange(1, 64).fieldOf("ingot_count").forGetter(RiteOffering::ingotCount),
		TAG.fieldOf("shards").forGetter(RiteOffering::shards),
		Codec.intRange(1, 64).fieldOf("shard_count").forGetter(RiteOffering::shardCount)
	).apply(i, RiteOffering::new));

	Component description() {
		return Component.translatable(inWater ? RiteTexts.WELL_OFFERING : RiteTexts.PIT_OFFERING, ingotCount, shardCount);
	}

	private record StackSource(ItemStack stack, IntConsumer take) {
	}

	@Nullable Runnable payment(ServerPlayer player, BlockPos centre) {
		List<StackSource> sources = inWater ? waterSources(player, centre) : inventorySources(player);
		List<Runnable> steps = new ArrayList<>();
		if (!collect(sources, stack -> stack.is(ingots), ingotCount, steps)) return null;
		List<Item> shardTypes = sources.stream().map(StackSource::stack)
			.filter(stack -> stack.is(shards) && !stack.is(ingots)).map(ItemStack::getItem).distinct().toList();
		for (Item type : shardTypes) {
			List<Runnable> shardSteps = new ArrayList<>();
			if (collect(sources, stack -> stack.is(type), shardCount, shardSteps)) {
				steps.addAll(shardSteps);
				return () -> steps.forEach(Runnable::run);
			}
		}
		return null;
	}

	private static boolean collect(List<StackSource> sources, Predicate<ItemStack> matches, int count, List<Runnable> steps) {
		for (StackSource source : sources) {
			if (!matches.test(source.stack())) continue;
			int take = Math.min(count, source.stack().getCount());
			steps.add(() -> source.take().accept(take));
			count -= take;
			if (count == 0) return true;
		}
		return false;
	}

	private static List<StackSource> inventorySources(ServerPlayer player) {
		Inventory inventory = player.getInventory();
		List<StackSource> sources = new ArrayList<>();
		for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
			ItemStack stack = inventory.getItem(slot);
			if (!stack.isEmpty()) sources.add(new StackSource(stack, stack::shrink));
		}
		return sources;
	}

	private static List<StackSource> waterSources(ServerPlayer player, BlockPos centre) {
		// Floating items bob above the fluid surface but still intersect the centre's block.
		AABB water = new AABB(centre);
		return player.level().getEntitiesOfClass(ItemEntity.class, water, entity -> entity.isAlive()
			&& entity.getX() >= water.minX && entity.getX() < water.maxX
			&& entity.getZ() >= water.minZ && entity.getZ() < water.maxZ)
			.stream().map(entity -> new StackSource(entity.getItem(), amount -> {
				ItemStack rest = entity.getItem().copy();
				rest.shrink(amount);
				if (rest.isEmpty()) entity.discard();
				else entity.setItem(rest);
			})).toList();
	}
}
