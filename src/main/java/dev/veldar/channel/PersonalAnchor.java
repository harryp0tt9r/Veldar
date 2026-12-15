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
import net.minecraft.world.level.block.RespawnAnchorBlock;

import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;

import dev.veldar.Veldar;
import dev.veldar.access.AccessService;
import dev.veldar.artifact.Artifacts;
import dev.veldar.data.MasterEntry;
import dev.veldar.data.MasterRegistry;
import dev.veldar.item.VeldarComponents;
import dev.veldar.item.VeldarItems;
import dev.veldar.power.Notice;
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
			BlockPos pos = point.pos();
			Component dimension = switch (point.dimension().identifier().toString()) {
				case "minecraft:overworld" -> Component.translatable("veldar.anchor.overworld");
				case "minecraft:the_nether" -> Component.translatable("veldar.anchor.nether");
				case "minecraft:the_end" -> Component.translatable("veldar.anchor.end");
				default -> Component.literal(point.dimension().identifier().toString());
			};
			return Component.translatable("veldar.anchor.point", dimension, pos.getX(), pos.getY(), pos.getZ());
		}
	}

	private PersonalAnchor() {
	}

	static void init() {
		UseBlockCallback.EVENT.addPhaseOrdering(EARLY, Event.DEFAULT_PHASE);
		UseBlockCallback.EVENT.register(EARLY, (player, level, hand, hit) -> {
			ItemStack stack = player.getItemInHand(hand);
			BlockPos pos = hit.getBlockPos();
			if (hand != InteractionHand.MAIN_HAND || !player.isShiftKeyDown() || player.isSpectator() || !player.isAlive()
				|| !stack.is(VeldarItems.LODESTAR) || !(level.getBlockState(pos).getBlock() instanceof RespawnAnchorBlock)) {
				return InteractionResult.PASS;
			}
			if (level.isClientSide()) return InteractionResult.SUCCESS;
			ServerPlayer owner = (ServerPlayer) player;
			if (!available(owner, stack) || !owner.level().mayInteract(owner, pos)) {
				Notice.actionBar(Component.translatable("veldar.anchor.refuse")).send(owner);
				return InteractionResult.FAIL;
			}
			Binding binding = new Binding(owner.getUUID(), GlobalPos.of(level.dimension(), pos.immutable()));
			stack.set(VeldarComponents.PERSONAL_ANCHOR, binding);
			Notice.actionBar(Component.translatable("veldar.anchor.bound", binding.label())).send(owner);
			return InteractionResult.SUCCESS;
		});
	}

	public static boolean available(ServerPlayer player, ItemStack stack) {
		var data = Artifacts.data(stack);
		if (!stack.is(VeldarItems.LODESTAR) || data == null || data.master().filter(LODESTAR::equals).isEmpty()) return false;
		MasterEntry entry = AccessService.originalMasterEntry(stack, data, MasterRegistry.get(player.level().getServer()));
		return entry != null && entry.isOwner(player.getUUID()) && entry.stage() >= 2 && entry.tuning().contains(TUNING)
			&& Upgrades.table().tuning(LODESTAR, TUNING).map(step -> entry.stage() >= step.requiredStage()).orElse(false);
	}

	static @Nullable Binding selected(ServerPlayer player, ItemStack stack) {
		Binding binding = stack.get(VeldarComponents.PERSONAL_ANCHOR);
		return binding != null && binding.owner().equals(player.getUUID()) && available(player, stack) ? binding : null;
	}
}
