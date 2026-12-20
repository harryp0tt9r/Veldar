package dev.veldar.client;

import org.joml.Quaternionf;

import net.fabricmc.fabric.api.client.particle.v1.ParticleProviderRegistry;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.client.renderer.state.level.QuadParticleRenderState;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.util.Mth;

import dev.veldar.fx.Mote;
import dev.veldar.fx.Mote.Shape;

public final class MoteParticle extends SingleQuadParticle {
	private final Shape shape;
	private final float spin;
	private final float phase;
	private final boolean luminous;

	static void register() {
		for (Shape shape : Shape.values()) {
			ParticleProviderRegistry.getInstance().register(shape.type(), sprites ->
				(mote, level, x, y, z, dx, dy, dz, random) ->
					new MoteParticle(level, x, y, z, dx, dy, dz, sprites.get(random), mote));
		}
	}

	private MoteParticle(ClientLevel level, double x, double y, double z, double dx, double dy, double dz,
			TextureAtlasSprite sprite, Mote mote) {
		super(level, x, y, z, sprite);
		shape = mote.shape();
		hasPhysics = false;
		setParticleSpeed(dx, dy, dz);
		int rgb = mote.rgb();
		setColor((rgb >> 16) / 255F, (rgb >> 8 & 255) / 255F, (rgb & 255) / 255F);
		phase = random.nextFloat() * Mth.TWO_PI;
		quadSize = mote.scale() * (.086F + .028F * random.nextFloat());
		lifetime = 9 + random.nextInt(5);
		friction = .90F;
		luminous = switch (shape) {
			case ASH, SMOKE, CHIP, INK -> false;
			default -> true;
		};
		float turn = 0;
		switch (shape) {
			case ETHER_BOLT -> { lifetime = 2; friction = 1; }
			case ETHER_TRAIL -> { lifetime = 4; turn = .05F; }
			case FACET -> { yd += .013; turn = .025F; }
			case STAR -> { yd += .024; lifetime += 4; turn = .045F; }
			case LINK -> { lifetime = 12; roll = .65F; }
			case THORN -> { roll = phase; turn = .055F; }
			case FEATHER -> { yd += .015; turn = .038F; }
			case CHIP, SPARK -> {
				xd += (random.nextFloat() - .5) * .047;
				zd += (random.nextFloat() - .5) * .047;
				yd += .032 + random.nextFloat() * .034;
				gravity = .22F;
				roll = phase;
				turn = .17F;
			}
			case ASH -> { lifetime += 6; yd += .014; roll = phase; turn = .09F; }
			case CINDER -> { yd += .033; turn = .06F; }
			case SMOKE -> { lifetime += 11; yd += .03; roll = phase; turn = .035F; }
			case WISP -> { lifetime += 7; yd += .029; }
			// Count-zero packets specify an exact direction towards the obelisk.
			case INK -> { friction = .975F; lifetime += 5; turn = .085F; }
			case SEAL -> { lifetime = 9; quadSize = .75F * mote.scale(); turn = .055F; }
		}
		spin = random.nextBoolean() ? turn : -turn;
		oRoll = roll;
	}

	@Override
	public void tick() {
		super.tick();
		oRoll = roll;
		roll += spin;
		float t = (float) age / lifetime;
		if (shape == Shape.WISP || shape == Shape.ASH || shape == Shape.FEATHER) {
			double a = phase + age * .47;
			move(.009 * Math.cos(a), 0, .009 * Math.sin(a));
		}
		alpha = Math.max(0, 1 - t * t);
		if (shape == Shape.SMOKE) alpha *= .52F;
		if (shape == Shape.SEAL) alpha *= 1 - t;
		if (shape == Shape.ETHER_TRAIL) alpha *= .35F * (1 - t);
	}

	@Override
	protected void extractRotatedQuad(QuadParticleRenderState state, Quaternionf rotation,
			float dx, float dy, float dz, float partialTick) {
		// A burst around the player can send a spark straight through the camera.
		// Cull the oversized quads only for this view. Other players still see the whole burst.
		float clearance = Math.min(1.1F, 6 * getQuadSize(partialTick));
		if (dx * dx + dy * dy + dz * dz < clearance * clearance) return;
		super.extractRotatedQuad(state, rotation, dx, dy, dz, partialTick);
	}

	@Override
	public float getQuadSize(float partialTick) {
		float t = Math.clamp((age + partialTick) / lifetime, 0F, 1F);
		return quadSize * switch (shape) {
			case SEAL -> .28F + .88F * (1 - (1 - t) * (1 - t));
			case SMOKE -> .7F + 1.5F * t;
			case STAR -> .72F + .38F * Mth.sin(t * Mth.PI);
			case LINK, ETHER_BOLT -> 1F;
			default -> 1F - .58F * t * t;
		};
	}

	@Override
	protected int getLightCoords(float partialTick) {
		return luminous ? LightCoordsUtil.FULL_BRIGHT : super.getLightCoords(partialTick);
	}

	@Override
	protected Layer getLayer() {
		return Layer.TRANSLUCENT;
	}
}
