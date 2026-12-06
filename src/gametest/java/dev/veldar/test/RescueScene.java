package dev.veldar.test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.ToLongFunction;

import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.ItemEnchantments;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.Vec3;

import dev.veldar.combat.CombatClock;
import dev.veldar.combat.HeavyHit;
import dev.veldar.cooldown.CooldownService;
import dev.veldar.mana.ManaService;
import dev.veldar.rescue.LodgeDebt;
import dev.veldar.rescue.Tocsin;

/**
 * What the tests of the Железное Сердце share (0.2.6): a wearer of the chestplate, a real survival player of the player
 * list (a FakePlayer cannot be damaged) at stage 1, and any number of other survival players beside him; pvp on, the
 * difficulty fixed at normal (a mob's hit scales with it), the combat clock saved, and the clocks of the edge and of the
 * heavy-hit lock on a counter the test moves by hand. close puts everything back and everyone leaves. The clocks and the
 * rules are global, so a scene is taken and given back inside one synchronous step.
 */
final class RescueScene implements AutoCloseable {
	final GameTestHelper helper;
	final MinecraftServer server;
	final ServerLevel level;
	TestUtil.Connected wearer;
	long now = 10_000;
	private final List<TestUtil.Connected> everyone = new ArrayList<>();
	private final List<Mob> mobs = new ArrayList<>();
	private final boolean pvp;
	private final Difficulty difficulty;
	private final Map<UUID, Long> combat = CombatClock.snapshot();
	private final ToLongFunction<MinecraftServer> edgeClock;
	private final ToLongFunction<MinecraftServer> lockClock;
	// The signs the server told: the clock of the signs is the scene's too
	final SignTestUtil.Rig signs = new SignTestUtil.Rig(server -> now);

	/** A wearer in the Железное Сердце issued to him at stage 1. */
	RescueScene(GameTestHelper helper) {
		this(helper, player -> TestUtil.master(helper, "iron_heart", player.nameAndId(), 1));
	}

	/**
	 * A wearer in whatever chest piece the function makes for him (a stranger's, an unissued master, a blank, a memory tier). The piece
	 * is stripped of its enchantments (the masters wear Protection, which cuts every hit by a sixth): the numbers of a test
	 * are then the hit's own.
	 */
	RescueScene(GameTestHelper helper, Function<ServerPlayer, ItemStack> chest) {
		this(helper, chest, false);
	}

	RescueScene(GameTestHelper helper, Function<ServerPlayer, ItemStack> chest, boolean keepEnchantments) {
		this.helper = helper;
		this.level = helper.getLevel();
		this.server = level.getServer();
		pvp = server.getGameRules().get(GameRules.PVP);
		server.getGameRules().set(GameRules.PVP, true, server);
		difficulty = server.getWorldData().getDifficulty();
		server.setDifficulty(Difficulty.NORMAL, true);
		edgeClock = Tocsin.setClock(s -> now);
		lockClock = HeavyHit.setClock(s -> now);
		wearer = add(2.5, 2.5);
		ItemStack worn = chest.apply(w());
		if (!keepEnchantments) worn.set(DataComponents.ENCHANTMENTS, ItemEnchantments.EMPTY);
		w().setItemSlot(EquipmentSlot.CHEST, worn);
		ManaService.fill(w());
	}

	ServerPlayer w() {
		return wearer.player();
	}

	/** Another survival player in the test area, loaded, at these coordinates of the structure. */
	TestUtil.Connected add(double x, double z) {
		TestUtil.Connected c = TestUtil.connect(helper);
		ServerPlayer player = c.player();
		player.setGameMode(GameType.SURVIVAL);
		// A joined player takes no damage until its client reports the world loaded
		player.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
		Vec3 at = helper.absoluteVec(new Vec3(x, 1, z));
		player.snapTo(at.x, at.y, at.z);
		everyone.add(c);
		return c;
	}

	/** A player who relogged (ManaTestUtil.relog) takes the place of the old connection in the scene, loaded again. */
	TestUtil.Connected swap(TestUtil.Connected old, TestUtil.Connected fresh) {
		everyone.set(everyone.indexOf(old), fresh);
		if (wearer == old) wearer = fresh;
		fresh.player().connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
		return fresh;
	}

	/** A mob of this type that stands still, a few blocks from the wearer. */
	<T extends Mob> T spawn(EntityType<T> type) {
		T mob = type.create(level, EntitySpawnReason.COMMAND);
		Vec3 at = helper.absoluteVec(new Vec3(6.5, 1, 2.5));
		mob.snapTo(at.x, at.y, at.z);
		mob.setNoAi(true);
		level.addFreshEntity(mob);
		mobs.add(mob);
		return mob;
	}

	/** A zombie that stands still, with this attack damage: its blow is the real melee path (doHurtTarget). */
	Zombie zombie(double attack) {
		Zombie zombie = spawn(EntityTypes.ZOMBIE);
		zombie.getAttribute(Attributes.ATTACK_DAMAGE).setBaseValue(attack);
		return zombie;
	}

	/** One pass of the edge: the clock moves two ticks, then every player of the scene is looked at. */
	void pass() {
		now += 2;
		for (TestUtil.Connected c : everyone) Tocsin.tick(c.player());
	}

	/** Passes for this many ticks of the clock (a multiple of 2). */
	void passes(int ticks) {
		for (int done = 0; done < ticks; done += 2) pass();
	}

	/** A hit on the player that is not swallowed by the hurt cooldown. */
	static boolean hit(ServerPlayer player, DamageSource source, float amount) {
		player.damageCooldownTime = 0;
		return player.hurtServer(player.level(), source, amount);
	}

	/** A hit of a vanilla type with this entity behind it (a spear, a mace smash): the type of any wielder, a player's or a mob's. */
	static DamageSource typed(ServerLevel level, ResourceKey<DamageType> type, Entity cause) {
		return new DamageSource(level.registryAccess().lookupOrThrow(Registries.DAMAGE_TYPE).getOrThrow(type), cause);
	}

	boolean hit(DamageSource source, float amount) {
		return hit(w(), source, amount);
	}

	/** The wearer's health set and a generic hit (it bypasses armor) of this amount. */
	boolean lethal(float health, float amount) {
		w().setHealth(health);
		return hit(level.damageSources().generic(), amount);
	}

	@Override
	public void close() {
		for (Mob mob : mobs) mob.discard();
		for (TestUtil.Connected c : everyone) {
			ServerPlayer player = c.player();
			// A paused edge outlives the leave: take it off first, so that no edge or sign is left behind
			Tocsin.release(player);
			CooldownService.resetAll(player);
			LodgeDebt.clear(player);
			ManaTestUtil.done(player);
			c.leave();
		}
		server.getGameRules().set(GameRules.PVP, pvp, server);
		server.setDifficulty(difficulty, true);
		CombatClock.restore(combat);
		Tocsin.setClock(edgeClock);
		HeavyHit.setClock(lockClock);
		signs.close();
	}
}
