package dev.veldar.channel;

import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import io.netty.buffer.ByteBuf;

import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.ItemStack;


import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;

import dev.veldar.Veldar;
import dev.veldar.access.AccessService;
import dev.veldar.artifact.Artifacts;
import dev.veldar.data.HearthData;
import dev.veldar.data.MasterEntry;
import dev.veldar.data.MasterRegistry;
import dev.veldar.item.VeldarBlocks;
import dev.veldar.item.VeldarComponents;
import dev.veldar.item.VeldarItems;
import dev.veldar.sign.Sign;
import dev.veldar.sign.SignService;
import dev.veldar.upgrade.Upgrades;

public final class PersonalAnchor {
	public static final Identifier TUNING = Veldar.id("lodestar_anchor");
	public static final Identifier LODESTAR = Veldar.id("lodestar");
	private static final Identifier EARLY = Veldar.id("personal_anchor_bind");

	public record Binding(UUID owner, GlobalPos point) {
		public static final Codec<Binding> CODEC = RecordCodecBuilder.create(i -> i.group(
			UUIDUtil.CODEC.fieldOf("owner").forGetter(Binding::owner),
			GlobalPos.CODEC.fieldOf("point").forGetter(Binding::point)
		).apply(i, Binding::new));

		public static final StreamCodec<ByteBuf, Binding> STREAM_CODEC = StreamCodec.composite(
			UUIDUtil.STREAM_CODEC, Binding::owner, GlobalPos.STREAM_CODEC, Binding::point, Binding::new);

		public Component label() {
			return PersonalAnchor.label(point);
		}
	}

	public static Component label(GlobalPos point) {
		BlockPos pos = point.pos();
		Component dimension = switch (point.dimension().identifier().toString()) {
			case "minecraft:overworld" -> Component.translatable("veldar.anchor.overworld");
			case "minecraft:the_nether" -> Component.translatable("veldar.anchor.nether");
			case "minecraft:the_end" -> Component.translatable("veldar.anchor.end");
			default -> Component.literal(point.dimension().identifier().toString());
		};
		return Component.translatable("veldar.anchor.point", dimension, pos.getX(), pos.getY(), pos.getZ());
	}

	private PersonalAnchor() {
	}

	static void init() {
		UseBlockCallback.EVENT.addPhaseOrdering(EARLY, Event.DEFAULT_PHASE);
		UseBlockCallback.EVENT.register(EARLY, (player, level, hand, hit) -> {
			ItemStack stack = player.getItemInHand(hand);
			BlockPos pos = hit.getBlockPos();
			if (hand != InteractionHand.MAIN_HAND || !player.isShiftKeyDown() || player.isSpectator() || !player.isAlive()
				|| !stack.is(VeldarItems.LODESTAR) || !level.getBlockState(pos).is(VeldarBlocks.LAST_HEARTH)) {
				return InteractionResult.PASS;
			}
			if (level.isClientSide()) return InteractionResult.SUCCESS;
			ServerPlayer owner = (ServerPlayer) player;
			Binding binding = new Binding(owner.getUUID(), GlobalPos.of(level.dimension(), pos.immutable()));
			if (!available(owner, stack) || !owner.level().mayInteract(owner, pos) || !registered(owner, binding)) {
				SignService.set(owner, HearthPath.POWER.withSuffix("_refused"), 30, 30, Sign.NO_NUMBER);
				return InteractionResult.FAIL;
			}
			bind(owner, stack, binding);
			return InteractionResult.SUCCESS;
		});
	}

	public static @Nullable Binding owned(ServerPlayer owner, GlobalPos point) {
		return HearthData.get(owner.level().getServer()).at(point)
			.filter(binding -> binding.owner().equals(owner.getUUID())).orElse(null);
	}

	private static boolean registered(ServerPlayer owner, Binding binding) {
		return binding.equals(owned(owner, binding.point()));
	}

	public static void bind(ServerPlayer owner, ItemStack star, Binding binding) {
		star.set(VeldarComponents.PERSONAL_ANCHOR, binding);
		SignService.set(owner, Veldar.id("hearth_bound"), 36, 36, Sign.NO_NUMBER);
	}

	// Old respawn-anchor coordinates remain readable but can never become travel targets.
	public static void refresh(ServerPlayer owner, ItemStack stack) {
		var current = stack.get(VeldarComponents.PERSONAL_ANCHOR);
		if (current != null && current.owner().equals(owner.getUUID())) {
			if (registered(owner, current)) return;
			stack.remove(VeldarComponents.PERSONAL_ANCHOR);
		}
		if (!available(owner, stack)) return;
		HearthData.get(owner.level().getServer()).onlyPersonal(owner.getUUID())
			.ifPresent(binding -> stack.set(VeldarComponents.PERSONAL_ANCHOR, binding));
	}

	public static void refreshInventory(ServerPlayer owner) {
		var inventory = owner.getInventory();
		for (int i = 0; i < inventory.getContainerSize(); i++) {
			var stack = inventory.getItem(i);
			if (stack.is(VeldarItems.LODESTAR)) refresh(owner, stack);
		}
	}

	public static boolean available(ServerPlayer player, ItemStack stack) {
		var data = Artifacts.data(stack);
		if (!stack.is(VeldarItems.LODESTAR) || data == null || data.master().filter(LODESTAR::equals).isEmpty()) return false;
		MasterEntry entry = AccessService.originalMasterEntry(stack, data, MasterRegistry.get(player.level().getServer()));
		return entry != null && entry.isOwner(player.getUUID()) && entry.stage() >= 2
			&& Upgrades.table().hasTuning(LODESTAR, entry, TUNING);
	}

	static @Nullable Binding selected(ServerPlayer player, ItemStack stack) {
		Binding binding = stack.get(VeldarComponents.PERSONAL_ANCHOR);
		return binding != null && registered(player, binding) && available(player, stack) ? binding : null;
	}
}
