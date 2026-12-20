package dev.veldar.windfall;

import java.time.LocalDate;
import java.time.ZoneOffset;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.gamerules.GameRules;

import dev.veldar.data.VeldarAttachments;

/** The extra drop has its own filters. Young and spawner mobs can still yield souls. */
public final class OnceHumanApples {
	public static final String SPAWNER_RISEN = "veldar:spawner_risen";
	private static final int DAILY_LIMIT = 3;

	public record DailyDrops(long day, int count) {
		public static final Codec<DailyDrops> CODEC = RecordCodecBuilder.create(instance -> instance.group(
			Codec.LONG.fieldOf("day").forGetter(DailyDrops::day),
			Codec.intRange(0, DAILY_LIMIT).fieldOf("count").forGetter(DailyDrops::count)
		).apply(instance, DailyDrops::new));
	}

	private OnceHumanApples() {
	}

	static void drop(ServerPlayer owner, Mob mob) {
		var level = owner.level();
		if (mob.tickCount < 100 || mob.entityTags().contains(SPAWNER_RISEN)
			|| !level.getGameRules().get(GameRules.MOB_DROPS)) return;
		long day = LocalDate.now(ZoneOffset.UTC).toEpochDay();
		DailyDrops previous = owner.getAttached(VeldarAttachments.WINDFALL_APPLES);
		int count = previous != null && previous.day() == day ? previous.count() : 0;
		if (count >= DAILY_LIMIT || mob.getRandom().nextFloat() >= .03F) return;
		if (mob.spawnAtLocation(level, Items.GOLDEN_APPLE) != null) {
			owner.setAttached(VeldarAttachments.WINDFALL_APPLES, new DailyDrops(day, count + 1));
		}
	}
}
