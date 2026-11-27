package dev.veldar.test;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.InsideBlockEffectApplier;
import net.minecraft.world.food.FoodData;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.PowderSnowBlock;

import dev.veldar.data.ManaGrowth;
import dev.veldar.data.VeldarAttachments;
import dev.veldar.mana.ManaService;
import dev.veldar.mana.reserve.ReserveCredit;
import dev.veldar.mana.reserve.ReserveSource;
import dev.veldar.mana.reserve.ReserveSources;

final class ChillTestUtil {
	private static final List<ReserveSource> SOURCES = List.of(
		new ReserveSource(TestUtil.id("chill_test_1"), 1),
		new ReserveSource(TestUtil.id("chill_test_40"), 40),
		new ReserveSource(TestUtil.id("chill_test_47"), 47),
		new ReserveSource(TestUtil.id("chill_test_49"), 49),
		new ReserveSource(TestUtil.id("chill_test_50"), 50));
	private static final Field EXHAUSTION;
	private static final Method POWDER_SNOW_TICK;

	static {
		SOURCES.forEach(ReserveSources::register);
		try {
			EXHAUSTION = FoodData.class.getDeclaredField("exhaustionLevel");
			EXHAUSTION.setAccessible(true);
			POWDER_SNOW_TICK = PowderSnowBlock.class.getDeclaredMethod("entityInside", net.minecraft.world.level.block.state.BlockState.class,
				net.minecraft.world.level.Level.class, net.minecraft.core.BlockPos.class, Entity.class, InsideBlockEffectApplier.class, boolean.class);
			POWDER_SNOW_TICK.setAccessible(true);
		} catch (ReflectiveOperationException e) {
			throw new ExceptionInInitializerError(e);
		}
	}

	private ChillTestUtil() {
	}

	static void credits(ServerPlayer player, int... gains) {
		ManaGrowth growth = ManaGrowth.EMPTY;
		for (int gain : gains) {
			ReserveSource source = SOURCES.stream().filter(candidate -> candidate.gain() == gain).findFirst().orElseThrow();
			UUID instance = UUID.nameUUIDFromBytes(source.id().toString().getBytes(StandardCharsets.UTF_8));
			growth = growth.withCredit(new ReserveCredit(source.id(), instance));
		}
		player.setAttached(VeldarAttachments.MANA_GROWTH, growth);
		ManaService.reserveChanged(player);
	}

	static float exhaustion(ServerPlayer player) {
		try {
			return EXHAUSTION.getFloat(player.getFoodData());
		} catch (IllegalAccessException e) {
			throw new IllegalStateException(e);
		}
	}

	static void exhaustion(ServerPlayer player, float value) {
		try {
			EXHAUSTION.setFloat(player.getFoodData(), value);
		} catch (IllegalAccessException e) {
			throw new IllegalStateException(e);
		}
	}

	static void powderSnowTick(ServerPlayer player) {
		try {
			InsideBlockEffectApplier.StepBasedCollector collector = new InsideBlockEffectApplier.StepBasedCollector();
			POWDER_SNOW_TICK.invoke(Blocks.POWDER_SNOW, Blocks.POWDER_SNOW.defaultBlockState(), player.level(), player.blockPosition(), player,
				collector, false);
			collector.applyAndClear(player);
		} catch (ReflectiveOperationException e) {
			throw new IllegalStateException(e);
		}
	}
}
