package dev.veldar.rite.crucible;

import java.util.UUID;

import net.minecraft.server.level.ServerPlayer;

import dev.veldar.Veldar;
import dev.veldar.data.VeldarAttachments;
import dev.veldar.mana.reserve.ReserveChange;
import dev.veldar.mana.reserve.ReserveCredit;
import dev.veldar.mana.reserve.ReserveSource;
import dev.veldar.mana.reserve.ReserveSources;

public final class CrucibleRiteReserve {
	public static final ReserveSource STAGE_2 = new ReserveSource(Veldar.id("crucible_stage_2"), 8);

	public static final ReserveSource STAGE_3 = new ReserveSource(Veldar.id("crucible_stage_3"), 12);

	public interface Source {
		boolean canAward(ServerPlayer owner, UUID instance);

		void award(ServerPlayer owner, UUID instance);
	}

	private static final Source PRODUCTION = new Source() {
		@Override
		public boolean canAward(ServerPlayer owner, UUID instance) {
			return !VeldarAttachments.growth(owner).credits().contains(new ReserveCredit(STAGE_2.id(), instance));
		}

		@Override
		public void award(ServerPlayer owner, UUID instance) {
			if (ReserveSources.award(owner, STAGE_2, instance) != ReserveChange.CHANGED) {
				throw new IllegalStateException("preflighted crucible reserve award was unchanged");
			}
		}
	};

	private static volatile Source source = PRODUCTION;

	private CrucibleRiteReserve() {
	}

	public static void init() {
		ReserveSources.register(STAGE_2);
		ReserveSources.register(STAGE_3);
	}

	public static void bindForTest(Source reserveSource) {
		source = reserveSource;
	}

	public static void resetForTest() {
		source = PRODUCTION;
	}

	static boolean available(ServerPlayer owner, UUID instance, int targetStage) {
		return targetStage == 2 ? source.canAward(owner, instance)
			: !VeldarAttachments.growth(owner).credits().contains(new ReserveCredit(STAGE_3.id(), instance));
	}

	static void award(ServerPlayer owner, UUID instance, int targetStage) {
		if (targetStage == 2) {
			source.award(owner, instance);
		} else if (ReserveSources.award(owner, STAGE_3, instance) != ReserveChange.CHANGED) {
			throw new IllegalStateException("preflighted stage III reserve award was unchanged");
		}
	}
}
