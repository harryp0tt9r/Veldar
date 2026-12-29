package dev.veldar.sensitive;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.minecraft.core.UUIDUtil;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Mob;

import dev.veldar.Veldar;
import dev.veldar.mana.ManaRules;
import dev.veldar.mana.ManaService;

/** Shared by future draining attacks. A successful power or a reaction alone never drains Ether. */
public final class EtherReturn {
	private record Sip(UUID owner, int centi) {
		static final Codec<Sip> CODEC = RecordCodecBuilder.create(i -> i.group(
			UUIDUtil.CODEC.fieldOf("owner").forGetter(Sip::owner),
			Codec.intRange(1, Integer.MAX_VALUE).fieldOf("centi").forGetter(Sip::centi)
		).apply(i, Sip::new));
	}

	private static final AttachmentType<List<Sip>> TAKEN = AttachmentRegistry.create(Veldar.id("ether_taken"),
		builder -> builder.persistent(Sip.CODEC.listOf(0, 3)));

	private EtherReturn() {}

	public static void register() {
		ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
			if (!(entity instanceof Mob mob) || !(mob.level() instanceof ServerLevel level)) return;
			List<Sip> sips = mob.removeAttached(TAKEN);
			if (sips == null) return;
			for (Sip sip : sips) {
				ServerPlayer owner = level.getServer().getPlayerList().getPlayer(sip.owner());
				if (owner != null) ManaService.add(owner, sip.centi());
			}
		});
	}

	/** Called only after the draining attack actually damaged health. Amounts are in hundredths. */
	public static int take(Mob mob, ServerPlayer owner) {
		if (!mob.isAlive() || !owner.isAlive() || mob.level() != owner.level()) return 0;
		List<Sip> sips = mob.getAttachedOrElse(TAKEN, List.of());
		if (sips.size() >= 3) return 0;
		int reserve = ManaRules.reserve(owner) * 100;
		int available = ManaService.centi(owner) - reserve / 2;
		if (available <= 0) return 0;
		int amount = Math.min(available, Math.max(1, Math.round(reserve * 0.0003F)) * 100);
		int taken = ManaService.leak(owner, amount);
		if (taken > 0) {
			var updated = new ArrayList<>(sips);
			updated.add(new Sip(owner.getUUID(), taken));
			mob.setAttached(TAKEN, List.copyOf(updated));
		}
		return taken;
	}
}
