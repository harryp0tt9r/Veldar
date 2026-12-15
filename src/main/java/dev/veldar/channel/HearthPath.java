package dev.veldar.channel;

import java.util.Objects;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.particles.ColorParticleOption;
import net.minecraft.network.chat.Component;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.entity.Relative;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.RespawnAnchorBlock;
import net.minecraft.world.phys.Vec3;

import dev.veldar.Veldar;
import dev.veldar.artifact.Artifacts;
import dev.veldar.data.MasterRegistry;
import dev.veldar.power.LoadoutService;
import dev.veldar.hearth.HearthService;
import dev.veldar.hearth.HearthStatus;
import dev.veldar.memory.MemoryHooks;
import dev.veldar.power.Ambience;
import dev.veldar.power.EffectResult;
import dev.veldar.power.KeyPressHandler;
import dev.veldar.power.Notice;
import dev.veldar.power.PowerContext;
import dev.veldar.power.PowerEffect;
import dev.veldar.power.PowerEffects;
import dev.veldar.power.Powers;
import dev.veldar.text.Cues.Cue;

/**
 * К огню, stage 1 of the Путеводная Звезда (docs/powers/lodestar.md, docs/dev/powers/lodestar.md): 2.5 seconds of channel
 * carry the player to the Последний Очаг in the same world. Started by X with the star in the main hand, or by the use key
 * held with it (LodestarItem.use; the offhand raises the star and starts nothing); both go through the dispatcher and
 * ChannelService, which keep the price, the refund, the cooldown at completion and the interrupts.
 * <p>
 * What must hold, at the start (the precheck, before the cooldown) and again at the completion: a Hearth is lit and its
 * block stands (None, Missing), it is in the player's world, both blocks over it are free of collision and neither is lava,
 * and it is inside the world border. No safe spot is searched for: a refusal is a refusal (a sound, not a line since 27.10). A second start while the channel
 * runs is the cancel. The arrival is at the middle of the block over the Hearth, in the same rotation, the fall forgotten,
 * the player off whatever he rode.
 * <p>
 * What it shows: «К огню показывает лишь прибытие к Очагу» (docs/MASTER_POWERS.md «PvP»). The amethyst (0xB57BFF) ring turning
 * at the channelling player's feet, the sparks that grow every second and the sound that rises every second are sent to
 * him alone. Ten ticks into the channel (two seconds before the arrival) a light column of the same colour, 12 blocks high,
 * stands at the Hearth for everyone near it, and at the completion a flash at both ends (everyone near sees the one he
 * left, the traveller is already gone), the lodestone's click where he arrives.
 */
public final class HearthPath implements PowerEffect, ChannelBehaviour {
	public static final Identifier POWER = Veldar.id("hearth_path");
	// The amethyst of the Путеводная Звезда (docs/powers/lodestar.md)
	public static final int AMETHYST = 0xB57BFF;
	// The column is drawn again every this many ticks while it stands; a dust particle lives about a second
	public static final int COLUMN_PERIOD = 4;

	private static final DustParticleOptions RING = new DustParticleOptions(AMETHYST, 1.2F);
	private static final DustParticleOptions COLUMN = new DustParticleOptions(AMETHYST, 1.6F);
	private static final DustParticleOptions BURST = new DustParticleOptions(AMETHYST, 1.3F);
	private static final double RING_RADIUS = 0.9;
	private static final int RING_POINTS = 8;
	// How far the ring turns in a tick, radians
	private static final double RING_STEP = 0.35;

	// What stands in the way of «К огню», at the start and again at the completion (the player hears a cue; the log has the word)
	enum Block {
		NO_HEARTH,
		MISSING,
		OTHER_WORLD,
		BLOCKED,
		LAVA,
		BORDER
	}

	// Where the channel ends, or what stands in the way
	private record Target(@Nullable Block refusal, @Nullable ServerLevel level, @Nullable BlockPos hearth) {
		static Target refused(Block block) {
			return new Target(block, null, null);
		}

		boolean ok() {
			return refusal == null;
		}
	}

	private final PersonalAnchor.@Nullable Binding anchor;
	private final @Nullable GuideParty party;
	private @Nullable Vec3 departure;
	private @Nullable BlockPos groupHearth;

	private HearthPath(PersonalAnchor.@Nullable Binding anchor, @Nullable GuideParty party) {
		this.anchor = anchor;
		this.party = party;
	}

	public static void init() {
		PowerEffects.register(POWER, new HearthPath(null, null));
		PersonalAnchor.init();
	}

	// ----- The two ways in

	/** The use key went down with the star in the main hand: the same start as X, through the same gate. */
	public static void startHeld(ServerPlayer player) {
		KeyPressHandler.handleHeld(player, POWER);
	}

	/** The use key was let go: a channel it started is cancelled. */
	public static void released(ServerPlayer player) {
		ChannelService.released(player);
	}

	// ----- The effect

	@Override
	public EffectResult precheck(PowerContext ctx) {
		ServerPlayer player = ctx.player();
		// A second start while one runs is the cancel: the price comes back, no cooldown starts, the dispatcher says the line
		if (ChannelService.end(player, ChannelService.Reason.CANCEL, false)) {
			return EffectResult.refused(Notice.cue(interruptCue()));
		}
		if (personal(ctx)) {
			PersonalAnchor.Binding point = PersonalAnchor.selected(player, ctx.stack());
			if (point == null) return EffectResult.refused(Notice.actionBar(Component.translatable("veldar.anchor.unbound")));
			if (!checkAnchor(player, point).ok()) return EffectResult.refused(anchorUnavailable());
			return EffectResult.PROCEED;
		}
		return checkHearth(player).ok() ? EffectResult.PROCEED : EffectResult.refused(Notice.cue(Cue.REFUSE));
	}

	@Override
	public EffectResult apply(PowerContext ctx) {
		if (personal(ctx)) {
			PersonalAnchor.Binding point = PersonalAnchor.selected(ctx.player(), ctx.stack());
			return point == null ? EffectResult.refused(anchorUnavailable()) : ChannelService.start(ctx, new HearthPath(point, null));
		}
		GuideParty companions = guides(ctx.player(), ctx.stack()) ? new GuideParty(duration(ctx)) : null;
		return ChannelService.start(ctx, new HearthPath(null, companions));
	}

	private static boolean personal(PowerContext ctx) {
		return !ctx.held() && ctx.player().isShiftKeyDown();
	}

	private static boolean guides(ServerPlayer player, ItemStack stack) {
		var data = Artifacts.data(stack);
		return data != null && LoadoutService.stage(data, MasterRegistry.get(player.level().getServer())) >= 2;
	}

	private static Notice anchorUnavailable() {
		return Notice.actionBar(Component.translatable("veldar.anchor.unavailable"));
	}

	// ----- The channel

	@Override
	public int duration(PowerContext ctx) {
		return HearthPathRules.of(ctx.power()).duration();
	}

	@Override
	public void started(Channel channel) {
		Ambience.HEARTH_PATH_CHANNEL.play(channel.player(), 1.0F, risen(0));
		if (anchor != null) Notice.actionBar(Component.translatable("veldar.anchor.heading", anchor.label())).send(channel.player());
		if (party != null) party.started(channel);
	}

	/**
	 * The ring and the sparks at the traveller's feet and the sound that rises, to him alone; from the column's tick the
	 * light column at the Hearth, to everyone near it.
	 */
	@Override
	public void tick(Channel channel) {
		ServerPlayer player = channel.player();
		ServerLevel level = channel.level();
		if (party != null) {
			if (guides(player, player.getMainHandItem())) party.tick(channel);
			else {
				party.ended(channel);
				channel.setDuration(duration(channel.context()));
			}
		}
		HearthPathRules rules = HearthPathRules.of(Powers.def(POWER).orElseThrow());
		int age = channel.age();
		int second = age / 20;
		double turn = age * RING_STEP;
		for (int i = 0; i < RING_POINTS; i++) {
			double angle = turn + Math.PI * 2.0 * i / RING_POINTS;
			level.sendParticles(player, RING, false, false, player.getX() + Math.cos(angle) * RING_RADIUS, player.getY() + 0.1,
				player.getZ() + Math.sin(angle) * RING_RADIUS, 1, 0.0, 0.0, 0.0, 0.0);
		}
		// More sparks with every second of the channel
		if (age % 4 == 0) {
			level.sendParticles(player, ParticleTypes.END_ROD, false, false, player.getX(), player.getY() + 0.2, player.getZ(), 1 + 2 * second, 0.45,
				0.1, 0.45, 0.02);
		}
		if (age % 20 == 0) Ambience.HEARTH_PATH_CHANNEL.play(player, 1.0F, risen(second));
		// Not at the tick of the arrival: the traveller is gone then and the column with him
		if (anchor == null && age < channel.duration() && age >= rules.columnAt() && (age - rules.columnAt()) % COLUMN_PERIOD == 0) column(channel, rules);
	}

	// The pitch of the second-th second: a little higher each time
	private static float risen(int second) {
		return 0.9F + 0.15F * second;
	}

	// The light column over the lit Hearth (its point is read without loading a chunk; the Hearth of another world is not drawn here)
	private static void column(Channel channel, HearthPathRules rules) {
		ServerLevel level = channel.level();
		GlobalPos point = HearthService.point(level.getServer()).orElse(null);
		if (point == null || !point.dimension().equals(level.dimension())) return;
		BlockPos hearth = point.pos();
		double x = hearth.getX() + 0.5;
		double z = hearth.getZ() + 0.5;
		for (int h = 0; h < rules.columnHeight(); h++) {
			double y = hearth.getY() + 1.0 + h;
			level.sendParticles(COLUMN, x, y, z, 3, 0.12, 0.3, 0.12, 0.0);
			if (h % 3 == 0) level.sendParticles(ParticleTypes.END_ROD, x, y, z, 1, 0.05, 0.2, 0.05, 0.0);
		}
		channel.noteColumn(point);
	}

	@Override
	public Cue interruptCue() {
		return Cue.HEARTH_CANCEL;
	}

	@Override
	public @Nullable String recheck(Channel channel) {
		Target target = check(channel.player());
		if (!target.ok() && anchor != null) anchorUnavailable().send(channel.player());
		return target.ok() ? null : Objects.requireNonNull(target.refusal()).name();
	}

	@Override
	public boolean complete(Channel channel) {
		ServerPlayer player = channel.player();
		Target target = check(player);
		if (!target.ok()) return false;
		ServerLevel level = Objects.requireNonNull(target.level());
		BlockPos hearth = Objects.requireNonNull(target.hearth());
		Vec3 from = player.position();
		player.stopRiding();
		if (!player.teleportTo(level, hearth.getX() + 0.5, hearth.getY() + 1.0, hearth.getZ() + 0.5, Relative.ROTATION, 0.0F, 0.0F, true)) return false;
		player.resetFallDistance();
		// Where he left: the flash and the bell for everyone near, he is already gone
		flash(level, from);
		Ambience.HEARTH_PATH_DEPART.playAt(level, from);
		if (party != null) {
			departure = from;
			groupHearth = hearth;
		}
		return true;
	}

	@Override
	public void ended(Channel channel) {
		if (party != null) party.ended(channel);
	}

	@Override
	public void arrived(Channel channel) {
		ServerPlayer player = channel.player();
		ServerLevel level = player.level();
		Vec3 at = player.position();
		if (party != null && groupHearth != null && departure != null && guides(player, player.getMainHandItem())) {
			party.carry(channel, groupHearth, departure);
		}
		flash(level, at);
		Ambience.HEARTH_PATH.playAt(level, at);
		// A journey made: the Путеводная Звезда remembers it
		MemoryHooks.journey(player);
	}

	// An amethyst flash and a burst of dust and sparks, seen by everyone near the point
	static void flash(ServerLevel level, Vec3 at) {
		level.sendParticles(ColorParticleOption.create(ParticleTypes.FLASH, AMETHYST), at.x, at.y + 0.5, at.z, 1, 0.0, 0.0, 0.0, 0.0);
		level.sendParticles(BURST, at.x, at.y + 0.6, at.z, 24, 0.5, 0.6, 0.5, 0.0);
		level.sendParticles(ParticleTypes.END_ROD, at.x, at.y + 0.5, at.z, 10, 0.3, 0.6, 0.3, 0.1);
	}

	// ----- What stands in the way

	/**
	 * The Hearth checks of the start and of the completion, in order: none lit, its block gone, another world, no room over
	 * it (a collision shape in either of the two blocks), lava in either, outside the world border. The Hearth's chunk is
	 * loaded when it must be (HearthService.status); the two blocks over the Hearth are in the same chunk column.
	 */
	private Target check(ServerPlayer player) {
		return anchor == null ? checkHearth(player) : checkAnchor(player, anchor);
	}

	private static Target checkAnchor(ServerPlayer player, PersonalAnchor.Binding anchor) {
		if (!anchor.equals(PersonalAnchor.selected(player, player.getMainHandItem()))) return Target.refused(Block.MISSING);
		ServerLevel level = player.level();
		GlobalPos point = anchor.point();
		if (!point.dimension().equals(level.dimension())) return Target.refused(Block.OTHER_WORLD);
		if (!level.isInWorldBounds(point.pos())
			|| !(level.getChunkAt(point.pos()).getBlockState(point.pos()).getBlock() instanceof RespawnAnchorBlock)) {
			return Target.refused(Block.MISSING);
		}
		BlockPos feet = point.pos().above();
		Block obstacle = arrivalObstruction(level, feet);
		if (obstacle == null && (player.getType().isBlockDangerous(level.getBlockState(feet))
			|| player.getType().isBlockDangerous(level.getBlockState(feet.above())))) obstacle = Block.BLOCKED;
		return obstacle == null ? new Target(null, level, point.pos()) : Target.refused(obstacle);
	}

	private static Target checkHearth(ServerPlayer player) {
		MinecraftServer server = player.level().getServer();
		HearthStatus status = HearthService.status(server);
		if (status instanceof HearthStatus.None) return Target.refused(Block.NO_HEARTH);
		if (!(status instanceof HearthStatus.Valid(GlobalPos point))) return Target.refused(Block.MISSING);
		ServerLevel level = player.level();
		if (!point.dimension().equals(level.dimension())) return Target.refused(Block.OTHER_WORLD);
		Block obstacle = arrivalObstruction(level, point.pos().above());
		return obstacle == null ? new Target(null, level, point.pos()) : Target.refused(obstacle);
	}

	static @Nullable Block arrivalObstruction(ServerLevel level, BlockPos feet) {
		BlockPos head = feet.above();
		if (!level.isInsideBuildHeight(head.getY()) || !level.isInsideBuildHeight(feet.getY())
			|| !level.getBlockState(feet).getCollisionShape(level, feet).isEmpty()
			|| !level.getBlockState(head).getCollisionShape(level, head).isEmpty()) return Block.BLOCKED;
		if (level.getFluidState(feet).is(FluidTags.LAVA) || level.getFluidState(head).is(FluidTags.LAVA)) return Block.LAVA;
		if (!level.getWorldBorder().isWithinBounds(feet.getX() + 0.5, feet.getZ() + 0.5)) return Block.BORDER;
		return null;
	}
}
