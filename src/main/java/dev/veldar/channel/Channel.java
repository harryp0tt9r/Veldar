package dev.veldar.channel;

import java.util.UUID;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.GlobalPos;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

import dev.veldar.mana.ManaService.Payment;
import dev.veldar.power.PowerContext;

/**
 * One running channel of one player (ChannelService): who, the press that started it, which item instance carries it,
 * how many hundredths of Ether the start took (the refund is exactly this), how long it runs and how long it has run.
 * Server memory only; age counts the ticks the service has run it. held says it was started by the held use key, so it
 * ends when the key is let go; otherwise a press of the power's key started it and it ends when the main hand no longer
 * holds the same item. columnPasses counts the times the power drew its light column (a test reads it).
 */
public final class Channel {
	private final ServerPlayer player;
	private final ServerLevel level;
	private final PowerContext context;
	private final ChannelBehaviour behaviour;
	private final UUID instance;
	private final Payment payment;
	private int duration;
	private int age;
	private int columnPasses;
	private @Nullable GlobalPos columnTarget;

	Channel(ServerPlayer player, PowerContext context, ChannelBehaviour behaviour, UUID instance, Payment payment, int duration) {
		this.player = player;
		this.level = player.level();
		this.context = context;
		this.behaviour = behaviour;
		this.instance = instance;
		this.payment = payment;
		this.duration = duration;
	}

	public ServerPlayer player() {
		return player;
	}

	// The world the player stood in when it started; another one ends the channel
	public ServerLevel level() {
		return level;
	}

	// The press that started it, with the stack of that moment
	public PowerContext context() {
		return context;
	}

	public boolean held() {
		return context.held();
	}

	// The artifact instance in the slot of the context when it started
	public UUID instance() {
		return instance;
	}

	// Hundredths of Ether taken at the start, and given back whole when the channel ends without completing
	public int charged() {
		return payment.total();
	}

	Payment payment() {
		return payment;
	}

	public int duration() {
		return duration;
	}

	// Поводырь (0.3.13): each companion lengthens the channel; never below the ticks already run
	public void setDuration(int ticks) {
		this.duration = Math.max(age, ticks);
	}

	public int age() {
		return age;
	}

	void advance() {
		age++;
	}

	ChannelBehaviour behaviour() {
		return behaviour;
	}

	public int columnPasses() {
		return columnPasses;
	}

	@Nullable GlobalPos columnTarget() {
		return columnTarget;
	}

	void noteColumn(GlobalPos target) {
		columnTarget = target;
		columnPasses++;
	}
}
