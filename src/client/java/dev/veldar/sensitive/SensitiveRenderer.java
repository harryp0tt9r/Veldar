package dev.veldar.sensitive;

import java.util.UUID;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.veldar.Veldar;
import dev.veldar.fx.Mote;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.EntityRendererRegistry;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.MobRenderer;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.Identifier;
import net.minecraft.util.ARGB;
import net.minecraft.util.Mth;

public final class SensitiveRenderer extends MobRenderer<SensitiveMob, SensitiveRenderer.State, SensitiveModel> {
	private static final Identifier[] CLOTH = {
		Veldar.id("textures/entity/sensitive.png"),
		Veldar.id("textures/entity/sensitive_tainted.png"),
		Veldar.id("textures/entity/sensitive_warped.png")
	};
	private static final Mote ASH = Mote.Shape.ASH.of(0x544b58, .78F);
	private static final Mote GLIMMER = Mote.Shape.WISP.of(0xc7e3d6, .56F);
	private static final Mote CORE_SPARK = Mote.Shape.FACET.of(0xeffff6, .62F);
	private static final Identifier ETHER = Veldar.id("textures/entity/sensitive_ether.png");

	static final class State extends LivingEntityRenderState {
		CameraRenderState camera;
		LostLanternLighting.GroundCache lanternGround;
		boolean trader;
		int infection;
		float reaction;
		float watchmanTicks;
		float watchmanYaw;
		float dischargeTicks;
		float plateFlash;
		SensitiveMob.LostPhase lostPhase;
		float lostTicks;
		boolean folderOpen;
		boolean folderBacking;
		float folderCharge;
		float folderMelee;
		float crawlerTicks;
		boolean crawlerAirborne;
		float crawlerRecovery;
		float knock;
		float swing;
		float flash;
	}

	// Cosmetic only. All observers derive the same appearance without extra entity data.
	public static int infection(UUID id) {
		int roll = (int) (id.getLeastSignificantBits() & 7);
		return roll < 4 ? 0 : roll < 7 ? 1 : 2;
	}

	public static void register() {
		ClientTickEvents.END_CLIENT_TICK.register(client -> {
			var level = client.level;
			var camera = client.getCameraEntity();
			if (level == null || camera == null || client.isPaused() || level.getGameTime() % 2 != 0) return;
			for (var mob : level.getEntitiesOfClass(SensitiveMob.class, camera.getBoundingBox().inflate(24))) {
				if (!mob.isAlive() || mob.isInvisible()) continue;
				if (mob.kind() == SensitiveKind.CRAWLER && crawlerSparks(level, mob)) continue;
				int stage = infection(mob.getUUID());
				if (stage == 0) continue;
				boolean flash = mob.reactionTicks() > 26;
				int period = flash ? 2 : stage == 2 ? 4 : 10;
				if ((level.getGameTime() / 2 + mob.getId()) % period != 0) continue;
				var random = level.getRandom();
				double angle = random.nextDouble() * 2 * Math.PI;
				double radius = mob.getBbWidth() * .64;
				double x = Math.cos(angle), z = Math.sin(angle);
				level.addParticle(flash || (stage == 2 && random.nextInt(4) == 0) ? GLIMMER : ASH,
					mob.getX() + radius * x, mob.getY(.32 + random.nextDouble() * .58), mob.getZ() + radius * z,
					x * .018, .011, z * .018);
			}
		});
		for (var kind : SensitiveKind.values()) {
			EntityRendererRegistry.register(kind.type(), context -> new SensitiveRenderer(context, kind));
		}
	}

	// Called every other tick. Replace the outward blight motes during the draw.
	private static boolean crawlerSparks(ClientLevel level, SensitiveMob mob) {
		int attack = mob.crawlerAttackTicks();
		boolean burst = mob.crawlerStunned() && mob.crawlerRecoveryTicks() > SensitiveMob.CRAWLER_RECOVERY_DURATION - 2;
		if (!burst && (attack == 0 || attack >= SensitiveMob.CRAWLER_LAUNCH_TICK)) return false;
		int count = burst ? 8 : 1;
		for (int i = 0; i < count; i++) {
			double angle = mob.getRandom().nextDouble()*Math.PI*2;
			double x = Math.cos(angle), z = Math.sin(angle);
			double rise = .24 + mob.getRandom().nextDouble()*.32;
			// FACET adds .013 upward velocity. At .9 friction the first nine
			// steps cover about six initial velocities, ending inside the heart.
			double radius = burst ? .1 : .8;
			double speed = burst ? .09 : -radius/6;
			level.addParticle(CORE_SPARK, mob.getX() + radius*x,
				mob.getY() + .73 + (burst ? 0 : rise), mob.getZ() + radius*z,
				x*speed, (burst ? rise/6 : -rise/6) - .013, z*speed);
		}
		return true;
	}

	private SensitiveRenderer(EntityRendererProvider.Context context, SensitiveKind kind) {
		super(context, new SensitiveModel(kind), kind.type().getWidth() * .56f);
		addLayer(new RenderLayer<>(this) {
			@Override
			public void submit(PoseStack stack, SubmitNodeCollector collector, int light, State state, float yaw, float pitch) {
				if (state.isInvisible) return;
				if (kind == SensitiveKind.WATCHMAN && state.plateFlash > 0) {
					WatchmanArc.submit(stack, collector, getParentModel(), state);
				}
				if (kind == SensitiveKind.LOST) {
					LostLanternLighting.submit(stack, collector, getParentModel(), state);
				}
				int resting = state.infection == 2 ? 0xffcee6dc : state.infection == 1 ? 0xffb6d0c5 : 0xffa4b8ad;
				if (kind == SensitiveKind.FOLDER && state.folderOpen) resting = 0xff838f89;
				int tint = ARGB.srgbLerp(state.flash, resting, 0xffeffff6);
				collector.order(1).submitModel(getParentModel(), state, stack, RenderTypes.eyes(ETHER),
					light, OverlayTexture.NO_OVERLAY, tint, null, state.outlineColor);
			}
		});
	}

	@Override
	public void submit(State state, PoseStack stack, SubmitNodeCollector collector, CameraRenderState camera) {
		state.camera = camera;
		super.submit(state, stack, collector, camera);
	}

	@Override
	public State createRenderState() {
		return new State();
	}

	@Override
	public Identifier getTextureLocation(State state) {
		return CLOTH[state.infection];
	}

	@Override
	public void extractRenderState(SensitiveMob mob, State state, float partialTick) {
		super.extractRenderState(mob, state, partialTick);
		state.trader = mob.trader();
		state.infection = infection(mob.getUUID());
		state.reaction = Math.max(0, mob.reactionTicks() - partialTick);
		int attack = mob.crawlerAttackTicks();
		state.crawlerTicks = attack == 0 ? 0 : attack + partialTick;
		state.crawlerRecovery = Math.max(0, mob.crawlerRecoveryTicks() - partialTick);
		state.crawlerAirborne = attack >= SensitiveMob.CRAWLER_LAUNCH_TICK && !mob.onGround();
		state.swing = mob.getSwingAnimation(partialTick);
		state.knock = Math.max(0, mob.knockTicks() - partialTick);
		if (mob.kind() == SensitiveKind.WATCHMAN) {
			int strike = mob.watchmanAttackTicks();
			state.watchmanTicks = strike == 0 ? 0 : strike + partialTick;
			int discharge = mob.watchmanDischargeTicks();
			state.dischargeTicks = discharge == 0 ? 0 : discharge + partialTick;
			state.plateFlash = WatchmanArc.brightness(state.dischargeTicks);
		}
		if (mob.kind() == SensitiveKind.LOST) {
			state.lanternGround = LostLanternLighting.groundCache(mob);
			state.lostPhase = mob.lostPhase();
			state.lostTicks = mob.lostPhaseTicks() + partialTick;
		}
		if (mob.kind() == SensitiveKind.FOLDER) {
			state.folderOpen = mob.folderOpen();
			state.folderBacking = mob.folderBacking();
			state.folderCharge = mob.folderChargeTicks() == 0 ? 0 : mob.folderChargeTicks() + partialTick;
			state.folderMelee = mob.folderMeleeTicks() == 0 ? 0 : mob.folderMeleeTicks() + partialTick;
		}

		if (attack > 0 || state.crawlerRecovery > 0 || state.watchmanTicks > 0 || state.dischargeTicks > 0 || state.folderOpen
				|| (mob.kind() == SensitiveKind.FACELESS && state.knock > 0 && state.reaction == 0)) {
			// A stationary mob's body can lag behind the server-facing yaw during a tell.
			state.bodyRot = mob.getYRot(partialTick);
			state.yRot = Mth.wrapDegrees(mob.getViewYRot(partialTick) - state.bodyRot);
		}
		if (mob.kind() == SensitiveKind.CRAWLER) {
			state.flash = SensitiveModel.crawlerOpening(state, mob.crawlerStunned());
			return;
		}
		if (mob.kind() == SensitiveKind.WATCHMAN) {
			state.watchmanYaw = Mth.wrapDegrees(mob.watchmanPulseYaw() - state.bodyRot);
		}
		if (mob.kind() == SensitiveKind.FOLDER) {
			state.flash = Math.clamp(state.folderCharge / FolderCombat.CHARGE_TICKS, 0, 1);
			return;
		}
		float elapsed = SensitiveMob.REACTION_DURATION - state.reaction;
		if (mob.kind() == SensitiveKind.LOST) {
			// The lantern shares the emissive pass with the eyes. Avoid a white flash on a pulse.
			float phase = Math.clamp(elapsed / SensitiveMob.REACTION_DURATION, 0, 1);
			state.flash = .04f * (1 - Mth.cos(phase * Mth.TWO_PI));
			return;
		}
		state.flash = Math.clamp(Math.min(elapsed / 2, (14 - elapsed) / 12), 0, 1);
	}
}
