package dev.veldar.test;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.ToLongFunction;

import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.ItemEnchantments;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.Vec3;

import dev.veldar.combat.CombatClock;
import dev.veldar.cooldown.CooldownService;
import dev.veldar.mana.ManaService;
import dev.veldar.starfall.CatchFall;
import dev.veldar.trail.Mark;
import dev.veldar.trail.TrailMemory;

/**
 * What the tests of the Подхват and the short marks share (0.2.8): a wearer of the Звездопад boots at stage 1, a real
 * survival player of the player list (a FakePlayer cannot be damaged, and a connected one is never ticked, so the scene
 * plays the server's tick and the client's movement by hand), any number of other survival players beside him, pvp on, the
 * difficulty fixed at normal, the combat clock and the store of marks saved, and the clocks of the Падучая and of the store
 * on one counter the test moves. close puts everything back and everyone leaves. The clocks and the store are global, so a
 * scene is taken and given back inside one synchronous step (and the master registry saved by TestUtil.withMasters).
 * <p>
 * A Client is a player's own game: vanilla's vertical physics (each tick the feet move by the speed, then the speed becomes
 * (speed - 0.08) x 0.98), the move packet the server reads (the position, the ground flag and vanilla's fall check,
 * Entity.doCheckFallDamage, which adds the fall to fallDistance and hurts on landing), then the end of the server tick
 * (CatchFall.tick). The server's motion packet is taken by the client after its latency in ticks, as a real client takes
 * it after the trip, or never when it does not obey.
 */
final class FallScene implements AutoCloseable {
	final GameTestHelper helper;
	final MinecraftServer server;
	final ServerLevel level;
	// The y of the floor of the scene, an integer: a height h is exactly h blocks over it
	final double ground;
	final double baseX;
	final double baseZ;
	long now = 100_000;
	// The signs the server told (the sign «Падучих: N» of the owner): their clock is the scene's too
	final SignTestUtil.Rig signs = new SignTestUtil.Rig(server -> now);
	TestUtil.Connected wearer;
	private final List<TestUtil.Connected> everyone = new ArrayList<>();
	private final List<Entity> spawned = new ArrayList<>();
	private final boolean pvp;
	private final Difficulty difficulty;
	private final Map<UUID, Long> combat = CombatClock.snapshot();
	private final List<Mark> marks = TrailMemory.snapshot();
	private final ToLongFunction<MinecraftServer> catchClock;
	private final ToLongFunction<MinecraftServer> trailClock;

	/** A wearer in borrowed Звездопад boots at stage 1, with the baseline reserve and a full flask. */
	FallScene(GameTestHelper helper) {
		this(helper, true);
	}

	/** With boots false the first player is an ordinary one, to whom the others' marks are the only help. */
	FallScene(GameTestHelper helper, boolean boots) {
		this.helper = helper;
		this.level = helper.getLevel();
		this.server = level.getServer();
		Vec3 floor = helper.absoluteVec(new Vec3(2.5, 1, 2.5));
		ground = floor.y;
		baseX = floor.x;
		baseZ = floor.z;
		pvp = server.getGameRules().get(GameRules.PVP);
		server.getGameRules().set(GameRules.PVP, true, server);
		difficulty = server.getWorldData().getDifficulty();
		server.setDifficulty(Difficulty.NORMAL, true);
		catchClock = CatchFall.setClock(s -> now);
		trailClock = TrailMemory.setClock(s -> now);
		TrailMemory.clear();
		CatchFall.forgetAll();
		wearer = add(0.0, 0.0);
		if (boots) equip(w(), ManaTestUtil.guestMaster(helper, w(), "starfall", 1));
	}

	ServerPlayer w() {
		return wearer.player();
	}

	/**
	 * The Звездопад boots on the player, a full flask. The boots are stripped of their enchantments (the masters wear
	 * Protection and may wear Feather Falling): the numbers of a test are then the damage's own.
	 */
	void equip(ServerPlayer player) {
		equip(player, TestUtil.master(helper, "starfall", player.nameAndId(), 1));
	}

	private void equip(ServerPlayer player, ItemStack feet) {
		feet.set(DataComponents.ENCHANTMENTS, ItemEnchantments.EMPTY);
		player.setItemSlot(EquipmentSlot.FEET, feet);
		ManaService.fill(player);
	}

	/** Another survival player in the scene, loaded, standing on the floor at this offset from the wearer's place. */
	TestUtil.Connected add(double dx, double dz) {
		TestUtil.Connected c = TestUtil.connect(helper);
		ServerPlayer player = c.player();
		player.setGameMode(GameType.SURVIVAL);
		// A joined player takes no damage until its client reports the world loaded
		player.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
		player.snapTo(baseX + dx, ground, baseZ + dz);
		player.setOnGround(true);
		everyone.add(c);
		return c;
	}

	/** An entity of this type standing still on the floor at this offset. */
	<T extends Entity> T spawn(EntityType<T> type, double dx, double dz) {
		return spawn(type, dx, 0.0, dz);
	}

	/** As spawn, with its feet this far over (or, negative, under) the floor; a mob with no AI stays where it is put. */
	<T extends Entity> T spawn(EntityType<T> type, double dx, double dy, double dz) {
		T entity = type.create(level, EntitySpawnReason.COMMAND);
		entity.snapTo(baseX + dx, ground + dy, baseZ + dz);
		if (entity instanceof Mob mob) mob.setNoAi(true);
		level.addFreshEntity(entity);
		spawned.add(entity);
		return entity;
	}

	/** The player's own game, starting on the floor at this offset. */
	Client client(TestUtil.Connected who, double dx, double dz) {
		return new Client(who, baseX + dx, baseZ + dz);
	}

	/** A small or big Падучая of the player, placed through the power's own seam (no drop), at this offset on the floor. */
	Mark pad(ServerPlayer owner, double dx, double dz, boolean big) {
		return pad(owner, dx, 0.0, dz, big);
	}

	/** As pad, with the surface of the Падучая this far over (or, negative, under) the floor. */
	Mark pad(ServerPlayer owner, double dx, double dy, double dz, boolean big) {
		return CatchFall.place(owner, new Vec3(baseX + dx, ground + dy, baseZ + dz), big);
	}

	/** The scene lets go of the player: the test makes him leave, and close does not make him leave again. */
	void release(TestUtil.Connected who) {
		everyone.remove(who);
		if (wearer == who) wearer = null;
	}

	/** The player leaves the game now (not again in close). */
	void leave(TestUtil.Connected who) {
		CatchFall.forget(who.player());
		everyone.remove(who);
		if (wearer == who) wearer = null;
		ManaTestUtil.done(who.player());
		who.leave();
	}

	// ----- The independent formulas of the docs, written out again so the code under test cannot agree with itself

	/** The upward speed of a bounce from a fall of this many blocks: 0.5 + 0.03 per block, at most 1.1. */
	static double speedFor(double height) {
		return Math.min(1.1, 0.5 + 0.03 * height);
	}

	/** How many blocks above the take-off a throw at this speed rises, summed tick by tick with vanilla's player gravity. */
	static double apexOf(double speed) {
		double y = 0.0;
		double apex = 0.0;
		double v = speed;
		while (v > 0) {
			y += v;
			apex = Math.max(apex, y);
			v = (v - 0.08) * 0.98;
		}
		return apex;
	}

	/** The ticks of a throw until the feet are back at the height they left. */
	static int flightOf(double speed) {
		double y = 0.0;
		double v = speed;
		int ticks = 0;
		do {
			y += v;
			v = (v - 0.08) * 0.98;
			ticks++;
		} while (y > 0.0);
		return ticks;
	}

	static List<String> overlays(List<Object> sent) {
		return TestUtil.Connected.only(sent, ClientboundSystemChatPacket.class).stream().filter(ClientboundSystemChatPacket::overlay)
			.map(packet -> packet.content().getString()).toList();
	}

	@Override
	public void close() {
		for (Entity entity : spawned) entity.discard();
		for (TestUtil.Connected c : everyone) {
			ServerPlayer player = c.player();
			CatchFall.forget(player);
			CooldownService.resetAll(player);
			ManaTestUtil.done(player);
			c.leave();
		}
		server.getGameRules().set(GameRules.PVP, pvp, server);
		server.setDifficulty(difficulty, true);
		CombatClock.restore(combat);
		TrailMemory.restore(marks);
		CatchFall.setClock(catchClock);
		TrailMemory.setClock(trailClock);
		signs.close();
	}

	/** One player's game against the server of the scene. */
	final class Client {
		final TestUtil.Connected who;
		final double x;
		final double z;
		double y = ground;
		double vy;
		boolean onGround = true;
		// The ticks the server's motion packet takes to be taken; a client that does not obey never takes it
		int latency = 1;
		boolean obeys = true;
		// The horizontal speed the client reports as its known movement
		double vx;
		// True when the client's fall is never counted (slow falling, a hay bale: nothing is left in fallDistance for the server)
		boolean noCount;
		// What the world does to the player between the move packet and the end of the server tick (his own tick: the fluids)
		Runnable beforePass;
		// The highest y since the last time the client was told to forget it
		double apex = ground;
		// Every packet the server sent to the player since the client was made
		final List<Object> log = new ArrayList<>();
		// The motion packets the server sent, in order
		final List<Vec3> thrown = new ArrayList<>();
		private final ArrayDeque<Vec3> inFlight = new ArrayDeque<>();
		private final ArrayDeque<Integer> due = new ArrayDeque<>();
		private int tickNo;
		private boolean snap;
		private boolean starved;
		private boolean bunched;

		Client(TestUtil.Connected who, double x, double z) {
			this.who = who;
			this.x = x;
			this.z = z;
			ServerPlayer player = who.player();
			player.snapTo(x, ground, z);
			player.setOnGround(true);
			log.addAll(who.sent());
		}

		ServerPlayer player() {
			return who.player();
		}

		/** Stands on a ledge h blocks over the floor (one tick, so the server sees it), ready to step off. */
		Client ledge(double height) {
			y = ground + height;
			vy = 0;
			onGround = true;
			apex = y;
			tick();
			return this;
		}

		/** Steps off the ledge. */
		Client stepOff() {
			onGround = false;
			vy = 0;
			return this;
		}

		/** A fall from h blocks, played until the client stands on the floor again (at most 200 ticks). */
		Client fall(double height) {
			ledge(height).stepOff();
			return until(200, () -> onGround);
		}

		/** A lag spike: the next move puts the client on the floor at once, however high it was (the server never saw the way down). */
		Client lagLand() {
			snap = true;
			return this;
		}

		/**
		 * Network jitter: the next tick the client's move packet does not arrive and the tick after it two arrive together (the
		 * movement of both ticks, read in one tick of the server). The server's tick passes either way.
		 */
		Client starve() {
			starved = true;
			return this;
		}

		/**
		 * The server teleports the player on its own (a command, an ender pearl, a warp) to a place this high over the floor,
		 * and the client takes the new place at once. Teleports to the floor leave the player standing on it; a teleport into
		 * the air keeps the motion the client had. Vanilla touches neither the ground flag nor the fall count.
		 */
		Client teleport(double height) {
			who.player().teleportTo(x, ground + height, z);
			return moved(height);
		}

		/** The client's half of a teleport the test made on the server itself (a pearl): it is now this high over the floor. */
		Client moved(double height) {
			y = ground + height;
			apex = y;
			if (height <= 0.0) {
				vy = 0;
				onGround = true;
			}
			return this;
		}

		/** Jumps: the speed of vanilla's jump, 0.42. */
		Client jump() {
			vy = 0.42;
			onGround = false;
			return this;
		}

		Client until(int max, BooleanSupplier done) {
			for (int i = 0; i < max && !done.getAsBoolean(); i++) tick();
			return this;
		}

		Client ticks(int n) {
			for (int i = 0; i < n; i++) tick();
			return this;
		}

		/** One client tick of vanilla's vertical physics: the feet move, the speed changes; the dy of the move packet. */
		private double physics() {
			double dy;
			if (snap) {
				dy = ground - y;
				y = ground;
				vy = 0;
				onGround = true;
				snap = false;
			} else if (onGround && vy <= 0) {
				dy = 0.0;
			} else {
				double next = y + vy;
				if (vy <= 0 && next <= ground) {
					dy = ground - y;
					y = ground;
					vy = 0;
					onGround = true;
				} else {
					dy = vy;
					y = next;
					vy = (vy - 0.08) * 0.98;
					onGround = false;
				}
			}
			apex = Math.max(apex, y);
			return dy;
		}

		/** One tick: the client moves, the server reads the move packet and ends its tick, the client takes what is due. */
		void tick() {
			ServerPlayer player = who.player();
			// One move packet a tick; none in the tick the network starved, two together in the tick after it
			int packets = 1;
			if (starved) {
				starved = false;
				bunched = true;
				packets = 0;
			} else if (bunched) {
				bunched = false;
				packets = 2;
			}
			for (int i = 0; i < packets; i++) {
				double dy = physics();
				player.snapTo(x, y, z);
				player.setOnGround(onGround);
				player.setKnownMovement(new Vec3(vx, 0.0, 0.0));
				player.doCheckFallDamage(0.0, dy, 0.0, onGround);
				if (noCount) player.fallDistance = 0.0;
			}
			if (beforePass != null) beforePass.run();
			now++;
			tickNo++;
			CatchFall.tick(player);
			List<Object> sent = who.sent();
			log.addAll(sent);
			for (ClientboundSetEntityMotionPacket packet : TestUtil.Connected.only(sent, ClientboundSetEntityMotionPacket.class)) {
				if (packet.id() != player.getId()) continue;
				thrown.add(packet.movement());
				if (obeys) {
					inFlight.add(packet.movement());
					due.add(tickNo + latency);
				}
			}
			while (!due.isEmpty() && due.peek() <= tickNo) {
				due.poll();
				vy = inFlight.poll().y;
				onGround = false;
			}
		}

		/** The overlay (action bar) lines the server sent since the client was made. */
		List<String> overlays() {
			return FallScene.overlays(log);
		}
	}
}
