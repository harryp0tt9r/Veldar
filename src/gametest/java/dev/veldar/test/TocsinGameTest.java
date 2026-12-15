package dev.veldar.test;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import com.mojang.authlib.GameProfile;

import io.netty.channel.embedded.EmbeddedChannel;

import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerCombatKillPacket;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.server.players.NameAndId;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.Difficulty;
import net.minecraft.world.damagesource.CombatRules;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.entity.projectile.arrow.Arrow;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.gametest.v1.GameTest;

import dev.veldar.Veldar;
import dev.veldar.combat.CombatClock;
import dev.veldar.cooldown.CooldownService;
import dev.veldar.data.EdgeState;
import dev.veldar.data.LodgeDebtState;
import dev.veldar.data.VeldarAttachments;
import dev.veldar.grave.ObeliskDeath;
import dev.veldar.item.VeldarItems;
import dev.veldar.mana.ManaService;
import dev.veldar.mana.ManaStats;
import dev.veldar.net.SignsPayload;
import dev.veldar.power.PowerDef;
import dev.veldar.power.table.PowerTable;
import dev.veldar.rescue.DeathSaves;
import dev.veldar.rescue.DebtDamage;
import dev.veldar.rescue.LodgeDebt;
import dev.veldar.rescue.Tocsin;
import dev.veldar.sign.Sign;
import dev.veldar.sign.SignIds;
import dev.veldar.sign.SignService;
import dev.veldar.text.Cues.Cue;

/**
 * Набат and the death node (0.2.6, reworked 0.2.14; docs/powers/iron_heart.md, docs/dev/powers/iron_heart.md): a lethal hit
  * leaves 1 health and puts the wearer on the edge for 40 s (20 s in PvP), with the debt (20 is death, the first hit writes at
  * most 19), healing and absorption paying it one for one, the ways out of it, «Долг Ложа», the cooldown, the PvP variant, the
 * persistence across a leave and a crash, the cases that must kill as usual (the void, /kill, the cooldown, the combat
 * clock, a chest piece that does not sound) and the shared node DeathSaves. The scenes are real survival players of the
 * player list on a clock the test moves by hand (RescueScene); every test takes the global clocks and rules and gives them
 * back inside one synchronous step.
 */
public class TocsinGameTest {
	private static final Identifier TOCSIN = TestUtil.id("tocsin");
	private static final Identifier SLOW = TestUtil.id("tocsin_edge");
	private static final Identifier LODGE = TestUtil.id("lodge_debt");
	private static final float EPSILON = 1.0E-3F;
	// The term on the edge, in ticks of the scene's clock: 40 s, and 20 s when a player struck
	private static final int TERM = 800;
	private static final int PVP_TERM = 400;
	// Whether the obelisk takes the death for a player's, read at the moment a player dies (AFTER_DEATH), while the edge is still on
	private static final List<Boolean> DEATH_FLAGS = new ArrayList<>();
	private static volatile boolean watchingDeaths;

	static {
		ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
			if (watchingDeaths && entity instanceof ServerPlayer player) DEATH_FLAGS.add(ObeliskDeath.killedByPlayer(player, source));
		});
	}


	private static EdgeState edge(ServerPlayer player) {
		return Tocsin.edge(player);
	}

	private static boolean hasModifier(ServerPlayer player, Holder<Attribute> attribute, Identifier id) {
		AttributeInstance instance = player.getAttribute(attribute);
		return instance != null && instance.hasModifier(id);
	}

	// What vanilla's armor formula leaves of a hit on this victim (no enchantment, no Resistance on the test players)
	private static float afterArmor(ServerPlayer victim, DamageSource source, float amount) {
		return CombatRules.getDamageAfterAbsorb(victim, amount, source, (float) victim.getArmorValue(), (float) victim.getAttributeValue(Attributes.ARMOR_TOUGHNESS));
	}

	private static List<String> overlays(List<Object> sent) {
		return TestUtil.Connected.only(sent, ClientboundSystemChatPacket.class).stream().filter(ClientboundSystemChatPacket::overlay)
			.map(packet -> packet.content().getString()).toList();
	}

	// The text of the death screen the player was sent, the one message of his death
	private static String deathScreen(List<Object> sent) {
		List<ClientboundPlayerCombatKillPacket> kills = TestUtil.Connected.only(sent, ClientboundPlayerCombatKillPacket.class);
		return kills.size() == 1 ? kills.getFirst().message().getString() : "(" + kills.size() + " death screens)";
	}

	// The chat lines (not the action bar) of what was sent
	private static List<String> chats(List<Object> sent) {
		return TestUtil.Connected.only(sent, ClientboundSystemChatPacket.class).stream().filter(packet -> !packet.overlay())
			.map(packet -> packet.content().getString()).toList();
	}

	private static List<ClientboundSoundPacket> sounds(List<Object> sent, SoundEvent sound) {
		return TestUtil.Connected.only(sent, ClientboundSoundPacket.class).stream()
			.filter(packet -> packet.getSound().value().location().equals(sound.location())).toList();
	}

	private static List<ClientboundLevelParticlesPacket> dust(List<Object> sent) {
		return TestUtil.Connected.only(sent, ClientboundLevelParticlesPacket.class).stream()
			.filter(packet -> packet.particle() instanceof DustParticleOptions).toList();
	}

	// The term started over from now: a test that walks through several phases of one edge must not run out of the 40 seconds
	private static void extendTerm(RescueScene s, ServerPlayer player) {
		EdgeState e = edge(player);
		player.setAttached(VeldarAttachments.EDGE, new EdgeState(e.debt(), e.pvp(), s.now + TERM, e.nextBell(), e.nextLine(), e.rescuer(), e.rescueSince(), TERM));
	}

	// While this timer runs the server counts the player's client as not having loaded the world, and refuses every hit on him
	private static void clientLoading(ServerPlayer player, boolean loading) {
		try {
			Field timer = ServerGamePacketListenerImpl.class.getDeclaredField("clientLoadedTimeoutTimer");
			timer.setAccessible(true);
			timer.setInt(player.connection, loading ? 60 : 0);
		} catch (ReflectiveOperationException e) {
			throw new IllegalStateException(e);
		}
	}

	// The other refusal of the game that outlives a pass: a player in the middle of a dimension change takes no hit but the pearl's
	private static void changingDimension(ServerPlayer player, boolean on) {
		try {
			Field f = ServerPlayer.class.getDeclaredField("isChangingDimension");
			f.setAccessible(true);
			f.setBoolean(player, on);
		} catch (ReflectiveOperationException e) {
			throw new IllegalStateException(e);
		}
	}

	private static void assertEdgeGone(GameTestHelper helper, ServerPlayer player, String what) {
		helper.assertTrue(edge(player) == null, what + ": the edge is gone");
		helper.assertFalse(hasModifier(player, Attributes.MOVEMENT_SPEED, SLOW), what + ": the slowdown is gone");
	}

	// ----- Entering the edge

	/**
	 * A hit that would kill leaves 1 health and puts the wearer on the edge, and nothing else changes in the world: the
	 * debt is the excess of the hit over the health, the term is 40 s, movement is down 30% through a modifier of our own
	 * id, the 20-minute cooldown starts at once, the power is free (the Ether is untouched and uncounted) and the player has
	 * no vanilla effect. He is told on the action bar; the bell rings at volume 3 and a ring of 48 red dust points lies six
	 * blocks round him.
	 */
	@GameTest
	public void lethalHitPutsTheWearerOnTheEdge(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (RescueScene s = new RescueScene(helper)) {
				ServerPlayer w = s.w();
				int ether = ManaService.centi(w);
				s.wearer.sent();
				helper.assertTrue(s.lethal(5.0F, 12.0F), "the hit landed");
				helper.assertTrue(w.isAlive(), "the wearer lives");
				helper.assertValueEqual(w.getHealth(), 1.0F, Component.literal("one health"));
				EdgeState edge = edge(w);
				helper.assertTrue(edge != null, "on the edge");
				helper.assertValueEqual(edge.debt(), 7.0F, Component.literal("the excess of 12 over 5"));
				helper.assertFalse(edge.pvp(), "a mob-less hit is not PvP");
				helper.assertValueEqual(edge.deadline(), s.now + TERM, Component.literal("forty seconds"));

				AttributeInstance speed = w.getAttribute(Attributes.MOVEMENT_SPEED);
				AttributeModifier slow = speed.getModifier(SLOW);
				helper.assertTrue(slow != null && slow.amount() == -0.3 && slow.operation() == AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL,
					"movement down 30%: " + slow);
				helper.assertTrue(Math.abs(speed.getValue() - speed.getBaseValue() * 0.7) < 1.0E-9, "and the speed is 70%: " + speed.getValue());

				helper.assertValueEqual(CooldownService.remainingTicks(w, TOCSIN), 24000, Component.literal("20 minutes from the moment he is on the edge"));
				helper.assertValueEqual(ManaService.centi(w), ether, Component.literal("free: the Ether is untouched"));
				helper.assertValueEqual(ManaStats.spentCenti(w.getUUID(), TOCSIN), 0L, Component.literal("and nothing is counted"));
				helper.assertTrue(w.getActiveEffects().isEmpty(), "no vanilla effect: " + w.getActiveEffects());

				List<Object> sent = s.wearer.sent();
				// The edge is a sign now (a bell with the debt on it, the term as its ring), not a line on the action bar
				helper.assertTrue(overlays(sent).isEmpty(), "no line on the action bar: " + overlays(sent));
				helper.assertValueEqual(s.signs.sign(w, SignIds.TOCSIN), new Sign(SignIds.TOCSIN, TERM, TERM, 7), Component.literal("the bell with the debt and the term"));
				helper.assertValueEqual(s.signs.row(w).size(), 1, Component.literal("and nothing else in the row"));
				List<ClientboundSoundPacket> bells = sounds(sent, SoundEvents.BELL_BLOCK);
				helper.assertValueEqual(bells.size(), 1, Component.literal("one bell at once"));
				helper.assertValueEqual(bells.getFirst().getVolume(), 3.0F, Component.literal("volume 3, about 48 blocks"));
				List<ClientboundLevelParticlesPacket> ring = dust(sent);
				helper.assertValueEqual(ring.size(), 48, Component.literal("the ring is 48 points"));
				for (ClientboundLevelParticlesPacket point : ring) {
					double radius = Math.hypot(point.x() - w.getX(), point.z() - w.getZ());
					helper.assertTrue(Math.abs(radius - 6.0) < 1.0E-6, "a ring of six blocks: " + radius);
					// The ring follows the ground within the reach of the search (one block up, five down), never a pillar
					helper.assertTrue(point.y() > w.getY() - 5.0 && point.y() <= w.getY() + 2.2, "on the ground, not a pillar: " + point.y() + " beside " + w.getY());
				}
			}
		}, "iron_heart");
		helper.succeed();
	}

	/**
	 * The bell rings again every 2 s with the ring in step, never before: nothing at 38 ticks, one at 40, one more at 80. It
	 * is heard by a player 40 blocks away (volume 3: the packet goes out to 48) and not by one 60 blocks away.
	 */
	@GameTest
	public void bellRingsEveryTwoSecondsAndIsHeardFarOff(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (RescueScene s = new RescueScene(helper)) {
				TestUtil.Connected near = s.add(2.5, 2.5);
				TestUtil.Connected far = s.add(2.5, 2.5);
				Vec3 nearAt = s.w().position().add(40.0, 0.0, 0.0);
				Vec3 farAt = s.w().position().add(60.0, 0.0, 0.0);
				near.player().snapTo(nearAt.x, nearAt.y, nearAt.z);
				far.player().snapTo(farAt.x, farAt.y, farAt.z);
				s.wearer.sent();
				near.sent();
				far.sent();
				s.signs.clear();
				s.lethal(1.0F, 5.0F);
				helper.assertValueEqual(sounds(s.wearer.sent(), SoundEvents.BELL_BLOCK).size(), 1, Component.literal("the bell at once"));
				helper.assertValueEqual(sounds(near.sent(), SoundEvents.BELL_BLOCK).size(), 1, Component.literal("heard at 40 blocks"));
				helper.assertValueEqual(sounds(far.sent(), SoundEvents.BELL_BLOCK).size(), 0, Component.literal("not at 60"));

				s.passes(38);
				List<Object> before = s.wearer.sent();
				helper.assertValueEqual(sounds(before, SoundEvents.BELL_BLOCK).size(), 0, Component.literal("nothing before 2 s"));
				// Nothing is renewed on the action bar every second any more: the ring of the sign runs on the client, and the payload
				// of the sign came once, when the edge began
				helper.assertTrue(overlays(before).isEmpty(), "no renewal line at 1 s: " + overlays(before));
				helper.assertValueEqual(s.signs.to(s.w()).size(), 1, Component.literal("one signs payload so far, the entry's"));
				s.pass();
				List<Object> second = s.wearer.sent();
				helper.assertValueEqual(sounds(second, SoundEvents.BELL_BLOCK).size(), 1, Component.literal("the second bell at 2 s"));
				helper.assertValueEqual(dust(second).size(), 48, Component.literal("and the ring in step with it"));
				helper.assertTrue(overlays(second).isEmpty(), "no line at 2 s either: " + overlays(second));
				helper.assertValueEqual(s.signs.to(s.w()).size(), 1, Component.literal("and still one signs payload"));
				s.passes(38);
				helper.assertValueEqual(sounds(s.wearer.sent(), SoundEvents.BELL_BLOCK).size(), 0, Component.literal("nothing again before 4 s"));
				s.pass();
				helper.assertValueEqual(sounds(s.wearer.sent(), SoundEvents.BELL_BLOCK).size(), 1, Component.literal("the third bell"));
			}
		}, "iron_heart");
		helper.succeed();
	}

	/**
	 * The debt is the damage after armor and enchantments (what the hit would have taken from the health), not the raw
	 * amount: a hit of 20 on armor 8 and a chestplate that carries Protection. The first minus the health left is the debt,
	 * the next adds its own after-armor number, and the debt never goes past the cap of 20 (where it is a death).
	 */
	@GameTest
	public void debtIsCountedAfterArmorAndCapped(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (RescueScene s = new RescueScene(helper, player -> TestUtil.master(helper, "iron_heart", player.nameAndId(), 1), true)) {
				ServerPlayer w = s.w();
				w.getAttribute(Attributes.ARMOR).setBaseValue(8.0);
				DamageSource cactus = s.level.damageSources().cactus();
				// What a hit of 20 and one of 6 really take from this player, measured on a healthy one
				w.setHealth(20.0F);
				RescueScene.hit(w, cactus, 20.0F);
				float first = 20.0F - w.getHealth();
				float formula = afterArmor(w, cactus, 20.0F);
				helper.assertTrue(first < formula - 0.5F && first > 5.0F, "armor 8 and the Protection of the piece take something off 20: " + first + " against the armor's " + formula);
				helper.assertTrue(edge(w) == null, "a hit that is not lethal is no edge");
				w.setHealth(20.0F);
				RescueScene.hit(w, cactus, 6.0F);
				float second = 20.0F - w.getHealth();

				w.setHealth(5.0F);
				RescueScene.hit(w, cactus, 20.0F);
				helper.assertTrue(edge(w) != null, "on the edge");
				helper.assertTrue(Math.abs(edge(w).debt() - (first - 5.0F)) < EPSILON, "the excess after armor, not 15: " + edge(w).debt());
				RescueScene.hit(w, cactus, 6.0F);
				helper.assertTrue(Math.abs(edge(w).debt() - (first - 5.0F + second)) < EPSILON, "and the next hit adds its after-armor number: " + edge(w).debt());

				w.getAttribute(Attributes.ARMOR).setBaseValue(0.0);
				RescueScene.hit(w, s.level.damageSources().generic(), 100.0F);
				helper.assertValueEqual(edge(w).debt(), 20.0F, Component.literal("the cap"));
				RescueScene.hit(w, s.level.damageSources().generic(), 5.0F);
				helper.assertValueEqual(edge(w).debt(), 20.0F, Component.literal("and it stays there"));
			}
		}, "iron_heart");
		helper.succeed();
	}

	// The first hit never kills: the excess of one huge hit is capped one short of the cap, 100 on 20 health is 80, the debt 19
	@GameTest
	public void firstHitIsCappedAtNineteen(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (RescueScene s = new RescueScene(helper)) {
				s.lethal(20.0F, 100.0F);
				helper.assertTrue(s.w().isAlive() && edge(s.w()) != null, "the edge");
				helper.assertValueEqual(edge(s.w()).debt(), 19.0F, Component.literal("80 over, capped at 19"));
				s.passes(4);
				helper.assertTrue(s.w().isAlive() && edge(s.w()) != null, "and the first hit does not kill at the next passes either");
			}
			try (RescueScene s = new RescueScene(helper)) {
				s.lethal(1.0F, 21.0F);
				helper.assertValueEqual(edge(s.w()).debt(), 19.0F, Component.literal("an excess of 20 is written as 19"));
				s.passes(4);
				helper.assertTrue(s.w().isAlive(), "alive");
			}
			try (RescueScene s = new RescueScene(helper)) {
				s.lethal(1.0F, 20.0F);
				helper.assertValueEqual(edge(s.w()).debt(), 19.0F, Component.literal("an excess of 19 is 19"));
			}
		}, "iron_heart");
		helper.succeed();
	}

	/**
	 * The slowdown is looked after, not only put on at entry: one that something removed (the return from the End copies only
	 * the permanent modifiers of an attribute) is put back at the next pass, and only the one id is touched.
	 */
	@GameTest
	public void theSlowdownIsPutBackAtEveryPass(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (RescueScene s = new RescueScene(helper)) {
				ServerPlayer w = s.w();
				s.lethal(1.0F, 7.0F);
				AttributeInstance speed = w.getAttribute(Attributes.MOVEMENT_SPEED);
				helper.assertTrue(speed.hasModifier(SLOW), "slowed at entry");
				speed.removeModifier(SLOW);
				helper.assertFalse(speed.hasModifier(SLOW), "taken off by something else");
				s.pass();
				helper.assertTrue(speed.hasModifier(SLOW), "and put back at the next pass");
				helper.assertValueEqual(speed.getModifiers().stream().filter(m -> m.is(SLOW)).count(), 1L, Component.literal("once"));
			}
		}, "iron_heart");
		helper.succeed();
	}

	/**
	 * On the edge a hit does not take health or absorption: it is the hit's after-armor number added to the debt, and the
	 * hit goes on as in vanilla otherwise (the hurt cooldown holds a second hit of the same tick away). Healing pays the debt
	 * and leaves the health at 1.
	 */
	@GameTest
	public void hitsOnTheEdgeAddToTheDebtAndHealingPaysIt(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (RescueScene s = new RescueScene(helper)) {
				ServerPlayer w = s.w();
				w.getAttribute(Attributes.MAX_ABSORPTION).setBaseValue(20.0);
				w.setAbsorptionAmount(2.0F);
				s.lethal(3.0F, 8.0F);
				helper.assertValueEqual(w.getAbsorptionAmount(), 0.0F, Component.literal("the first hit took the absorption first"));
				helper.assertValueEqual(edge(w).debt(), 3.0F, Component.literal("8 against 3 health and 2 absorption: 3 over"));
				// Absorption gained on the edge pays the debt first: 5 gained, 3 paid, 2 stay
				w.setAbsorptionAmount(5.0F);
				helper.assertValueEqual(edge(w).debt(), 0.0F, Component.literal("the absorption paid the debt"));
				helper.assertValueEqual(w.getAbsorptionAmount(), 2.0F, Component.literal("and what is over stays"));
				RescueScene.hit(w, s.level.damageSources().generic(), 10.0F);
				helper.assertValueEqual(w.getHealth(), 1.0F, Component.literal("health untouched on the edge"));
				helper.assertValueEqual(w.getAbsorptionAmount(), 2.0F, Component.literal("absorption untouched"));
				helper.assertValueEqual(edge(w).debt(), 10.0F, Component.literal("the hit became debt"));
				// The hurt cooldown is vanilla's: inside it a hit no bigger than the last adds nothing, a bigger one only the difference
				w.damageCooldownTime = 20;
				w.hurtServer(s.level, s.level.damageSources().generic(), 10.0F);
				helper.assertValueEqual(edge(w).debt(), 10.0F, Component.literal("inside the hurt cooldown a hit of the same size adds nothing"));
				w.hurtServer(s.level, s.level.damageSources().generic(), 15.0F);
				helper.assertValueEqual(edge(w).debt(), 15.0F, Component.literal("and a bigger one adds the difference"));
				w.heal(3.0F);
				helper.assertValueEqual(w.getHealth(), 1.0F, Component.literal("healing goes into the debt, not the health"));
				helper.assertValueEqual(edge(w).debt(), 12.0F, Component.literal("and pays it one for one"));
				helper.assertTrue(edge(w) != null, "and he is still on the edge");
			}
		}, "iron_heart");
		helper.succeed();
	}

	/**
	 * A debt that reaches 20 is a death, not at once but at the next pass (two ticks at most): the hit that fills it leaves him
	 * alive for the moment, the pass collects the whole of health and absorption as veldar:debt damage, and no saver is asked. Debt
	 * 19.5 and a hit of 1 kills; the hits on the edge add up to 20 as well; a rescuer crouching beside him does not outrun it.
	 * Healing after the debt is full pays nothing and saves nothing.
	 */
	@GameTest
	public void aDebtOfTwentyIsDeath(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (RescueScene s = new RescueScene(helper)) {
				ServerPlayer w = s.w();
				s.lethal(1.0F, 40.0F);
				helper.assertValueEqual(edge(w).debt(), 19.0F, Component.literal("the first hit: 19"));
				RescueScene.hit(w, s.level.damageSources().generic(), 0.5F);
				helper.assertValueEqual(edge(w).debt(), 19.5F, Component.literal("19.5 is not 20"));
				s.passes(10);
				helper.assertTrue(w.isAlive() && edge(w) != null, "alive on 19.5");
				int[] asked = {0};
				try (DeathSaves.Registration spy = DeathSaves.register(0, "spy", (player, source, amount) -> {
					asked[0]++;
					return false;
				})) {
					RescueScene.hit(w, s.level.damageSources().generic(), 1.0F);
					helper.assertValueEqual(edge(w).debt(), 20.0F, Component.literal("the cap"));
					helper.assertTrue(w.isAlive(), "the hit itself does not kill: the pass does");
					// Healing pays nothing once the debt is full
					w.heal(5.0F);
					helper.assertValueEqual(edge(w).debt(), 20.0F, Component.literal("a debt of 20 is not paid down any more"));
					helper.assertValueEqual(w.getHealth(), 6.0F, Component.literal("the healing goes to the health"));
					s.pass();
				}
				helper.assertFalse(w.isAlive(), "dead at the next pass");
				helper.assertTrue(w.getLastDamageSource().is(DebtDamage.DEBT), "of the debt");
				helper.assertValueEqual(asked[0], 0, Component.literal("no saver was asked"));
				assertEdgeGone(helper, w, "dead of the cap");
				helper.assertFalse(LodgeDebt.active(w), "a dead player takes no «Долг Ложа»");
			}
			// Hits on the edge add up to the cap
			try (RescueScene s = new RescueScene(helper)) {
				ServerPlayer w = s.w();
				s.lethal(1.0F, 11.0F);
				helper.assertValueEqual(edge(w).debt(), 10.0F, Component.literal("debt 10"));
				RescueScene.hit(w, s.level.damageSources().generic(), 9.0F);
				helper.assertValueEqual(edge(w).debt(), 19.0F, Component.literal("19"));
				s.pass();
				helper.assertTrue(w.isAlive(), "19 lives");
				RescueScene.hit(w, s.level.damageSources().generic(), 3.0F);
				s.pass();
				helper.assertFalse(w.isAlive(), "22 capped to 20 dies");
			}
			// A rescuer crouching beside him does not outrun the cap: the death is looked at before the rescue
			try (RescueScene s = new RescueScene(helper)) {
				ServerPlayer w = s.w();
				s.add(3.5, 2.5).player().setShiftKeyDown(true);
				s.lethal(1.0F, 20.0F);
				s.passes(40);
				RescueScene.hit(w, s.level.damageSources().generic(), 5.0F);
				s.pass();
				helper.assertFalse(w.isAlive(), "a full debt kills even with a rescuer crouching beside him");
			}
		}, "iron_heart");
		helper.succeed();
	}

	/**
	 * The totem works on the Набат: a debt that fills the cap, or a term that runs out with a debt, is met by the totem in the
	 * hand, which is spent then (health 1, the edge gone, «Долг Ложа» on).
	 */
	@GameTest
	public void totemSavesAfterOverflowAndAfterTheTerm(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (RescueScene s = new RescueScene(helper)) {
				ServerPlayer w = s.w();
				w.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.TOTEM_OF_UNDYING));
				s.lethal(1.0F, 40.0F);
				helper.assertTrue(w.getOffhandItem().is(Items.TOTEM_OF_UNDYING), "the edge did not spend the totem");
				RescueScene.hit(w, s.level.damageSources().generic(), 1.0F);
				s.pass();
				helper.assertTrue(w.isAlive(), "the totem saved him from the overflow");
				helper.assertTrue(w.getOffhandItem().isEmpty(), "and was spent");
				helper.assertValueEqual(w.getHealth(), 1.0F, Component.literal("totem health"));
				helper.assertValueEqual(w.getAbsorptionAmount(), 8.0F, Component.literal("totem absorption is not eaten by the debt"));
				assertEdgeGone(helper, w, "after the overflow");
				helper.assertTrue(LodgeDebt.active(w), "«Долг Ложа» on a player who lives");
			}
			try (RescueScene s = new RescueScene(helper)) {
				ServerPlayer w = s.w();
				w.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.TOTEM_OF_UNDYING));
				s.lethal(1.0F, 4.0F);
				s.passes(TERM - 2);
				helper.assertTrue(w.getOffhandItem().is(Items.TOTEM_OF_UNDYING), "kept to the end of the term");
				s.pass();
				helper.assertTrue(w.isAlive() && w.getOffhandItem().isEmpty(), "the totem met the debt left at the term");
				helper.assertValueEqual(w.getHealth(), 1.0F, Component.literal("totem health at the term"));
				helper.assertValueEqual(w.getAbsorptionAmount(), 8.0F, Component.literal("totem absorption at the term"));
				assertEdgeGone(helper, w, "after the term");
				helper.assertTrue(LodgeDebt.active(w), "«Долг Ложа»");
			}
		}, "iron_heart");
		helper.succeed();
	}

	/**
	 * The PvP flag of the obelisk is read while the edge is still on: the debt is collected before the edge is released, both
	 * at the term and at the cap. A death of the debt on a PvP edge is a player's kill, on an ordinary edge it is not.
	 */
	@GameTest
	public void theObeliskSeesTheEdgesPvpFlagInADebtDeath(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			DEATH_FLAGS.clear();
			watchingDeaths = true;
			try {
				for (boolean pvp : new boolean[] {true, false}) {
					for (boolean overflow : new boolean[] {true, false}) {
						try (RescueScene s = new RescueScene(helper)) {
							ServerPlayer w = s.w();
							ServerPlayer attacker = s.add(2.5, 4.5).player();
							DamageSource blow = pvp ? s.level.damageSources().playerAttack(attacker) : s.level.damageSources().generic();
							w.setHealth(1.0F);
							RescueScene.hit(w, blow, 6.0F);
							helper.assertValueEqual(edge(w).pvp(), pvp, Component.literal("the edge's flag"));
							DEATH_FLAGS.clear();
							if (overflow) {
								RescueScene.hit(w, s.level.damageSources().generic(), 40.0F);
								s.pass();
							} else {
								s.passes(pvp ? PVP_TERM : TERM);
							}
							helper.assertFalse(w.isAlive(), "dead of the debt");
							helper.assertTrue(w.getLastDamageSource().is(DebtDamage.DEBT), "of veldar:debt");
							helper.assertValueEqual(new ArrayList<>(DEATH_FLAGS), List.of(pvp), Component.literal("the obelisk's flag at death, pvp=" + pvp + " overflow=" + overflow));
							helper.assertTrue(edge(w) == null, "released after the collection");
						}
					}
				}
			} finally {
				watchingDeaths = false;
			}
		}, "iron_heart");
		helper.succeed();
	}

	// ----- The ways out

	/**
	 * (1) Выручка: another player within 3 blocks who crouches without a break for 2 s (looked at every 2 ticks) stands the
	  * wearer up with 6 health. The debt is forgiven by the smaller of the debt and 20 (so all of it: a debt is 19 at the most when
	  * a rescue can come) and never taken: debts of 5, 15 and 19 all leave 6 health, and the rescue at 19 does not kill. The
	 * rescuer sees «Выручаю» as a sign, both hear the end, an anvil rings and sparks fly, the slowdown goes, «Долг Ложа» comes.
	 */
	@GameTest
	public void rescueForgivesTheDebtAndNeverKills(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (RescueScene s = new RescueScene(helper)) {
				ServerPlayer w = s.w();
				TestUtil.Connected helperC = s.add(3.5, 2.5);
				ServerPlayer r = helperC.player();
				r.setShiftKeyDown(true);
				float[][] cases = {{5, 6}, {15, 6}, {19, 6}};
				for (float[] row : cases) {
					CooldownService.resetAll(w);
					LodgeDebt.clear(w);
					s.lethal(1.0F, 1.0F + row[0]);
					helper.assertValueEqual(edge(w).debt(), row[0], Component.literal("the debt to start with"));
					s.wearer.sent();
					helperC.sent();
					CueLog.heard(w);
					CueLog.heard(r);
					s.passes(40);
					helper.assertTrue(edge(w) != null, "after 40 ticks of the pass the 2 s are not yet through (debt " + row[0] + ")");
					helper.assertTrue(edge(w).rescuer().equals(Optional.of(r.getUUID())), "and the rescuer is the one who crouches");
					s.pass();
					helper.assertTrue(w.isAlive(), "a rescue at debt " + row[0] + " does not kill");
					assertEdgeGone(helper, w, "rescued");
					helper.assertValueEqual(w.getHealth(), row[1], Component.literal("health after a rescue at debt " + row[0]));
					helper.assertTrue(LodgeDebt.active(w), "«Долг Ложа» after the outcome");
					helper.assertValueEqual(LodgeDebt.remaining(w), 12000, Component.literal("for 10 minutes of play"));
					AttributeModifier lodge = w.getAttribute(Attributes.MAX_HEALTH).getModifier(LODGE);
					helper.assertTrue(lodge != null && lodge.amount() == -4.0 && lodge.operation() == AttributeModifier.Operation.ADD_VALUE,
						"two hearts off the maximum through a modifier of its own id: " + lodge);
					helper.assertValueEqual(w.getMaxHealth(), 16.0F, Component.literal("so the maximum is 16"));
					List<Object> toWearer = s.wearer.sent();
					helper.assertTrue(overlays(toWearer).isEmpty(), "no line to the wearer: " + overlays(toWearer));
					helper.assertValueEqual(CueLog.heard(w), List.of(Cue.ACK, Cue.DONE), Component.literal("the wearer hears the Lodge's debt laid on, then the rescue"));
					helper.assertValueEqual(sounds(toWearer, SoundEvents.ANVIL_USE).size(), 1, Component.literal("an anvil rings"));
					helper.assertTrue(TestUtil.Connected.only(toWearer, ClientboundLevelParticlesPacket.class).stream()
						.anyMatch(packet -> packet.particle().getType() == ParticleTypes.ELECTRIC_SPARK), "sparks");
					List<String> toRescuer = overlays(helperC.sent());
					helper.assertTrue(toRescuer.isEmpty(), "no line to the rescuer, neither «Выручаю» nor the end: " + toRescuer);
					helper.assertValueEqual(CueLog.heard(r), List.of(Cue.DONE), Component.literal("the rescuer hears the end"));
					// The palm of the rescuer came with the first look and went with the rescue; the wearer's bell went too
					List<SignsPayload> palm = s.signs.to(r);
					helper.assertTrue(palm.stream().anyMatch(p -> p.signs().contains(new Sign(SignIds.TOCSIN_RESCUE, 40, 40, Sign.NO_NUMBER))),
						"the palm with 2 s: " + palm);
					helper.assertTrue(s.signs.row(r).isEmpty(), "the rescuer's row is empty again: " + s.signs.row(r));
					helper.assertTrue(s.signs.sign(w, SignIds.TOCSIN) == null && s.signs.sign(w, SignIds.LODGE_DEBT) != null,
						"the bell is gone and the chain of «Долг Ложа» hangs: " + s.signs.row(w));
					s.signs.clear();
				}
				helper.assertTrue(w.getActiveEffects().isEmpty() && r.getActiveEffects().isEmpty(), "no vanilla effect on either");
			}
		}, "iron_heart");
		helper.succeed();
	}

	/**
	 * The rescue needs the same player to crouch without a break: standing up for one look starts the count over; a
	 * rescuer 4 blocks away, a spectator, a player who is himself on the edge and one who is not crouching count for nothing.
	 */
	@GameTest
	public void rescueNeedsAnUnbrokenCrouchWithinThreeBlocks(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (RescueScene s = new RescueScene(helper)) {
				ServerPlayer w = s.w();
				TestUtil.Connected nearC = s.add(3.5, 2.5);
				ServerPlayer r = nearC.player();
				s.lethal(1.0F, 10.0F);
				// Not crouching
				s.passes(60);
				helper.assertTrue(edge(w) != null && edge(w).rescuer().isEmpty(), "standing beside him is no rescue");
				// A crouch broken half way
				extendTerm(s, w);
				r.setShiftKeyDown(true);
				s.passes(30);
				helper.assertTrue(edge(w).rescuer().isPresent(), "counting");
				r.setShiftKeyDown(false);
				s.pass();
				helper.assertTrue(edge(w).rescuer().isEmpty(), "the break clears the count");
				extendTerm(s, w);
				r.setShiftKeyDown(true);
				s.passes(30);
				helper.assertTrue(edge(w) != null, "30 ticks again are not enough: the count started over");
				r.setShiftKeyDown(false);
				s.pass();

				// Too far, a spectator, one on the edge himself
				extendTerm(s, w);
				Vec3 far = w.position().add(4.0, 0.0, 0.0);
				r.snapTo(far.x, far.y, far.z);
				r.setShiftKeyDown(true);
				s.passes(20);
				helper.assertTrue(edge(w).rescuer().isEmpty(), "4 blocks is too far");
				Vec3 close = w.position().add(1.0, 0.0, 0.0);
				r.snapTo(close.x, close.y, close.z);
				r.setGameMode(GameType.SPECTATOR);
				s.passes(20);
				helper.assertTrue(edge(w).rescuer().isEmpty(), "a spectator does not rescue");
				r.setGameMode(GameType.SURVIVAL);
				r.setHealth(1.0F);
				r.setAttached(VeldarAttachments.EDGE, new EdgeState(5.0F, false, s.now + 100_000L, s.now + 100_000L, s.now + 100_000L, Optional.empty(), 0L, 100_000));
				s.passes(20);
				helper.assertTrue(edge(w).rescuer().isEmpty(), "a player on the edge lifts nobody");
				extendTerm(s, w);
				r.removeAttached(VeldarAttachments.EDGE);
				s.passes(20);
				helper.assertTrue(edge(w).rescuer().isPresent(), "off the edge he counts again");
				s.passes(24);
				helper.assertTrue(edge(w) == null && w.isAlive(), "and the rescue completes");
			}
		}, "iron_heart");
		helper.succeed();
	}

	/**
	 * The player who has crouched the longest beside him is not the one the count follows, the nearest qualifying one is:
	 * two crouching players, the nearer lifts him and is the one who is told.
	 */
	@GameTest
	public void nearestRescuerLifts(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (RescueScene s = new RescueScene(helper)) {
				TestUtil.Connected nearC = s.add(3.0, 2.5);
				TestUtil.Connected farC = s.add(4.5, 2.5);
				nearC.player().setShiftKeyDown(true);
				farC.player().setShiftKeyDown(true);
				s.lethal(1.0F, 4.0F);
				s.pass();
				helper.assertTrue(edge(s.w()).rescuer().equals(Optional.of(nearC.player().getUUID())), "the nearer one");
				s.passes(40);
				helper.assertTrue(edge(s.w()) == null, "lifted");
			}
		}, "iron_heart");
		helper.succeed();
	}

	/**
	 * A different player taking over the crouch starts the count over: A has crouched 30 ticks, stands up in the same look in
	 * which B crouches, and B is lifted only 40 ticks after his own first look, not after A's.
	 */
	@GameTest
	public void aNewRescuerStartsTheCountOver(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (RescueScene s = new RescueScene(helper)) {
				ServerPlayer w = s.w();
				ServerPlayer a = s.add(3.5, 2.5).player();
				ServerPlayer b = s.add(1.5, 2.5).player();
				s.lethal(1.0F, 10.0F);
				a.setShiftKeyDown(true);
				s.passes(30);
				helper.assertTrue(edge(w).rescuer().equals(Optional.of(a.getUUID())), "A is counting");
				a.setShiftKeyDown(false);
				b.setShiftKeyDown(true);
				s.pass();
				helper.assertTrue(edge(w).rescuer().equals(Optional.of(b.getUUID())), "B took over");
				s.passes(30);
				helper.assertTrue(edge(w) != null, "30 ticks of B are not 2 s, whatever A had counted");
				s.passes(12);
				helper.assertTrue(edge(w) == null && w.isAlive(), "B lifts him 40 ticks after his own first look");
			}
		}, "iron_heart");
		helper.succeed();
	}

	/**
	 * The reach is 3 blocks, the table's rescue_radius: a rescuer 2.9 blocks away lifts him and one 3.1 away counts for nothing;
	 * with the radius of the table at 5 the limits move to 4.9 and 5.1.
	 */
	@GameTest
	public void rescueReachIsThreeBlocksAndTheTables(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			reachCase(helper, 5.4, 5.6, "3 blocks");
			TestUtil.withTable(table -> {
				Map<Identifier, PowerDef> defs = new LinkedHashMap<>(table.defs());
				PowerDef old = defs.get(TOCSIN);
				Map<String, Float> params = new HashMap<>(old.params());
				params.put("rescue_radius", 5F);
				defs.put(TOCSIN, new PowerDef(TOCSIN, old.kind(), params, old.property(), old.strength(), old.silentInCombat(), old.drip(), old.defaultOn()));
				return new PowerTable(defs, table.masters(), table.rules(), table.revision());
			}, () -> reachCase(helper, 7.4, 7.6, "the table's 5 blocks"));
		}, "iron_heart");
		helper.succeed();
	}

	// A crouching player just in reach lifts the wearer, one just out of reach does not (x of the structure; the wearer is at 2.5)
	private static void reachCase(GameTestHelper helper, double inReach, double outOfReach, String what) {
		try (RescueScene s = new RescueScene(helper)) {
			ServerPlayer w = s.w();
			ServerPlayer in = s.add(inReach, 2.5).player();
			ServerPlayer out = s.add(outOfReach, 2.5).player();
			out.setShiftKeyDown(true);
			s.lethal(1.0F, 6.0F);
			s.passes(60);
			helper.assertTrue(edge(w) != null && edge(w).rescuer().isEmpty(), what + ": a rescuer just out of reach counts for nothing");
			extendTerm(s, w);
			out.setShiftKeyDown(false);
			in.setShiftKeyDown(true);
			s.passes(42);
			helper.assertTrue(edge(w) == null && w.isAlive(), what + ": a rescuer just in reach lifts him");
		}
	}

	/**
	 * A rescuer who goes to another world in the middle of the count is no rescuer, though the raw coordinates are the same: the
	 * count ends, and starts over when he is back.
	 */
	@GameTest
	public void aRescuerInAnotherWorldCountsForNothing(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (RescueScene s = new RescueScene(helper)) {
				ServerPlayer w = s.w();
				ServerPlayer r = s.add(3.5, 2.5).player();
				ServerLevel nether = s.server.getLevel(Level.NETHER);
				helper.assertTrue(nether != null, "the test world has a Nether");
				r.setShiftKeyDown(true);
				s.lethal(1.0F, 10.0F);
				s.passes(30);
				helper.assertTrue(edge(w).rescuer().equals(Optional.of(r.getUUID())), "counting");
				Vec3 at = r.position();
				r.teleportTo(nether, at.x, at.y, at.z, Set.of(), r.getYRot(), r.getXRot(), true);
				helper.assertTrue(r.level() == nether, "now in the Nether");
				r.setShiftKeyDown(true);
				s.passes(30);
				helper.assertTrue(edge(w) != null && edge(w).rescuer().isEmpty(), "the count ended: no rescue at 60 ticks, though he stands in the same place");
				r.teleportTo(s.level, at.x, at.y, at.z, Set.of(), r.getYRot(), r.getXRot(), true);
				r.setShiftKeyDown(true);
				s.passes(30);
				helper.assertTrue(edge(w) != null && edge(w).rescuer().isPresent(), "back, counting again");
				s.passes(14);
				helper.assertTrue(edge(w) == null && w.isAlive(), "and the rescue completes 2 s after his return");
			}
		}, "iron_heart");
		helper.succeed();
	}

	/**
	 * (2) Срок: after 40 s any debt left kills, however much health there is (the healing went into the debt, so nothing is left
	 * to pay it with). Debt 3, healed 1, set to 20 health: still on the edge at 798 ticks, dead at 800, of veldar:debt, with the
	 * Lodge's death message; the death node is not asked about it (the edge is not entered again by its own debt).
	 */
	@GameTest
	public void termKillsAnyDebtLeft(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (RescueScene s = new RescueScene(helper)) {
				ServerPlayer w = s.w();
				s.lethal(5.0F, 8.0F);
				helper.assertValueEqual(edge(w).debt(), 3.0F, Component.literal("debt"));
				w.heal(1.0F);
				helper.assertValueEqual(edge(w).debt(), 2.0F, Component.literal("healing paid 1"));
				// Health set outright (not healed) is high: it does not matter
				w.setHealth(20.0F);
				int[] asked = {0};
				try (DeathSaves.Registration spy = DeathSaves.register(0, "spy", (player, source, amount) -> {
					asked[0]++;
					return false;
				})) {
					s.passes(TERM - 2);
					helper.assertTrue(w.isAlive() && edge(w) != null, "alive on the edge at " + (TERM - 2) + " ticks");
					s.pass();
				}
				helper.assertFalse(w.isAlive(), "dead at the term: a debt of 2 on 20 health");
				helper.assertTrue(w.getLastDamageSource().is(DebtDamage.DEBT), "of the debt");
				helper.assertValueEqual(asked[0], 0, Component.literal("no saver was asked about the Lodge's own debt"));
				assertEdgeGone(helper, w, "dead");
				helper.assertFalse(LodgeDebt.active(w), "a dead player takes no «Долг Ложа»");
				helper.assertValueEqual(DebtDamage.debt(s.level).getLocalizedDeathMessage(w).getString(), w.getPlainTextName() + " не расплатился с Ложем",
					Component.literal("the death message"));
			}
		}, "iron_heart");
		helper.succeed();
	}

	/**
	 * A fraction of debt left kills too (it is not rounded away and the health is not compared with it): debt 0.4 on 10 health
	 * is dead at the term, and the absorption hearts are life but never an escape. A debt of 0 never reaches the term: the edge
	 * ends at the next pass with the health as it was, and «Долг Ложа» comes.
	 */
	@GameTest
	public void termBoundary(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (RescueScene s = new RescueScene(helper)) {
				ServerPlayer w = s.w();
				s.lethal(2.0F, 2.4F);
				helper.assertTrue(Math.abs(edge(w).debt() - 0.4F) < EPSILON, "debt 0.4: " + edge(w).debt());
				w.setHealth(10.0F);
				s.passes(TERM - 2);
				helper.assertTrue(w.isAlive(), "alive a pass before the term");
				s.pass();
				helper.assertFalse(w.isAlive(), "a debt of 0.4 kills at the term");
			}
			try (RescueScene s = new RescueScene(helper)) {
				ServerPlayer w = s.w();
				w.getAttribute(Attributes.MAX_ABSORPTION).setBaseValue(20.0);
				s.lethal(2.0F, 2.4F);
				// Absorption gained pays the debt; what the debt cannot take stays, and a fresh hit puts a debt on again
				w.setAbsorptionAmount(1.0F);
				helper.assertValueEqual(edge(w).debt(), 0.0F, Component.literal("paid"));
				helper.assertTrue(Math.abs(w.getAbsorptionAmount() - 0.6F) < EPSILON, "0.6 stays: " + w.getAbsorptionAmount());
				w.setAbsorptionAmount(0.0F);
				RescueScene.hit(w, s.level.damageSources().generic(), 0.4F);
				helper.assertTrue(Math.abs(edge(w).debt() - 0.4F) < EPSILON, "debt 0.4 again");
				w.setAbsorptionAmount(0.0F);
				w.setHealth(3.0F);
				s.passes(TERM - 2);
				helper.assertTrue(w.isAlive() && edge(w) != null, "alive on the edge");
				s.pass();
				helper.assertFalse(w.isAlive(), "the leftover debt kills at the term");
			}
			try (RescueScene s = new RescueScene(helper)) {
				ServerPlayer w = s.w();
				s.lethal(2.0F, 2.0F);
				helper.assertValueEqual(edge(w).debt(), 0.0F, Component.literal("an exact hit: no debt"));
				s.wearer.sent();
				CueLog.heard(w);
				s.pass();
				assertEdgeGone(helper, w, "no debt");
				helper.assertTrue(w.isAlive(), "no debt, he lives");
				helper.assertValueEqual(w.getHealth(), 1.0F, Component.literal("and his health is as it was"));
				helper.assertTrue(LodgeDebt.active(w), "but «Долг Ложа» still comes");
				helper.assertValueEqual(CueLog.heard(w), List.of(Cue.ACK, Cue.DONE), Component.literal("the Lodge's debt laid on, then the debt paid"));
			}
		}, "iron_heart");
		helper.succeed();
	}

	/**
	 * Absorption on the edge pays the debt one for one, as healing does: 4 absorption on debt 7 leaves debt 3 and no absorption;
	 * 5 on debt 3 leaves 2; a drop (a hit eating it) and a value set again are left alone; the rise is counted as the game
	 * clamps it (a maximum of 4: a set of 10 pays 4, not 10); a real Absorption effect pays through its start.
	 */
	@GameTest
	public void absorptionPaysTheDebt(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (RescueScene s = new RescueScene(helper)) {
				ServerPlayer w = s.w();
				w.getAttribute(Attributes.MAX_ABSORPTION).setBaseValue(20.0);
				s.lethal(1.0F, 8.0F);
				helper.assertValueEqual(edge(w).debt(), 7.0F, Component.literal("debt 7"));
				w.setAbsorptionAmount(4.0F);
				helper.assertValueEqual(edge(w).debt(), 3.0F, Component.literal("4 gained, debt 3"));
				helper.assertValueEqual(w.getAbsorptionAmount(), 0.0F, Component.literal("none of it stays"));
				w.setAbsorptionAmount(0.0F);
				helper.assertValueEqual(edge(w).debt(), 3.0F, Component.literal("no rise, nothing paid"));
				w.setAbsorptionAmount(5.0F);
				helper.assertValueEqual(edge(w).debt(), 0.0F, Component.literal("5 gained pays the 3"));
				helper.assertValueEqual(w.getAbsorptionAmount(), 2.0F, Component.literal("2 stay"));
				w.setAbsorptionAmount(1.0F);
				helper.assertValueEqual(w.getAbsorptionAmount(), 1.0F, Component.literal("a drop is let through"));
				w.setAbsorptionAmount(1.0F);
				helper.assertValueEqual(w.getAbsorptionAmount(), 1.0F, Component.literal("and the same value again"));
				helper.assertValueEqual(w.getHealth(), 1.0F, Component.literal("health is not touched by any of it"));
			}
			try (RescueScene s = new RescueScene(helper)) {
				ServerPlayer w = s.w();
				w.getAttribute(Attributes.MAX_ABSORPTION).setBaseValue(4.0);
				s.lethal(1.0F, 7.0F);
				helper.assertValueEqual(edge(w).debt(), 6.0F, Component.literal("debt 6"));
				w.setAbsorptionAmount(10.0F);
				helper.assertValueEqual(edge(w).debt(), 2.0F, Component.literal("a set of 10 under a maximum of 4 pays 4"));
				helper.assertValueEqual(w.getAbsorptionAmount(), 0.0F, Component.literal("nothing stays"));
			}
			// The real effect of a golden apple
			try (RescueScene s = new RescueScene(helper)) {
				ServerPlayer w = s.w();
				s.lethal(1.0F, 8.0F);
				helper.assertValueEqual(edge(w).debt(), 7.0F, Component.literal("debt 7"));
				w.addEffect(new MobEffectInstance(MobEffects.ABSORPTION, 2400, 0));
				helper.assertValueEqual(edge(w).debt(), 3.0F, Component.literal("the effect's 4 absorption paid 4 of the debt"));
				helper.assertValueEqual(w.getAbsorptionAmount(), 0.0F, Component.literal("none stays"));
				helper.assertValueEqual(w.getHealth(), 1.0F, Component.literal("health untouched"));
			}
		}, "iron_heart");
		helper.succeed();
	}

	/**
	 * Healing pays the debt one for one, whatever the source, and only what is over the debt reaches the health: heal 3 at debt 7
	 * leaves debt 4 and health 1; heal 9 at debt 7 clears it and leaves 2 over (health 3), the edge ends at the next pass with
	 * the health as the healing left it, «Долг Ложа» on, nothing collected. Fractions: three heals of 0.1 on 0.3 leave no
	 * sliver (the edge ends and the term never kills), a heal of 2.5 on 2 leaves 0.5 over. Regeneration's tick, a golden apple
	 * and a plain heal (what any power calls) go the same way. The debt of a PvP edge is paid as well.
	 */
	@GameTest
	public void healingPaysTheDebtOneForOne(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (RescueScene s = new RescueScene(helper)) {
				ServerPlayer w = s.w();
				s.lethal(1.0F, 8.0F);
				helper.assertValueEqual(edge(w).debt(), 7.0F, Component.literal("debt 7"));
				s.signs.clear();
				w.heal(3.0F);
				helper.assertValueEqual(edge(w).debt(), 4.0F, Component.literal("heal 3: debt 4"));
				helper.assertValueEqual(w.getHealth(), 1.0F, Component.literal("health 1"));
				helper.assertValueEqual(s.signs.sign(w, SignIds.TOCSIN).number(), 4, Component.literal("the bell's number follows the payment"));
				w.heal(0.0F);
				w.heal(-1.0F);
				helper.assertValueEqual(edge(w).debt(), 4.0F, Component.literal("a heal of nothing pays nothing"));
				helper.assertTrue(edge(w) != null, "still on the edge");
			}
			try (RescueScene s = new RescueScene(helper)) {
				ServerPlayer w = s.w();
				s.lethal(1.0F, 8.0F);
				w.heal(9.0F);
				helper.assertValueEqual(edge(w).debt(), 0.0F, Component.literal("heal 9: debt 0"));
				helper.assertValueEqual(w.getHealth(), 3.0F, Component.literal("2 over reach the health: 3"));
				s.wearer.sent();
				CueLog.heard(w);
				s.pass();
				assertEdgeGone(helper, w, "paid");
				helper.assertTrue(w.isAlive(), "alive");
				helper.assertValueEqual(w.getHealth(), 3.0F, Component.literal("the health as the healing left it, nothing collected"));
				helper.assertTrue(w.getLastDamageSource() == null || !w.getLastDamageSource().is(DebtDamage.DEBT), "no debt damage was dealt");
				helper.assertTrue(LodgeDebt.active(w), "«Долг Ложа»");
				helper.assertTrue(s.signs.sign(w, SignIds.TOCSIN) == null && s.signs.sign(w, SignIds.LODGE_DEBT) != null, "the bell is off and the chain hangs");
				helper.assertTrue(overlays(s.wearer.sent()).isEmpty(), "no line");
				helper.assertValueEqual(CueLog.heard(w), List.of(Cue.ACK, Cue.DONE), Component.literal("the Lodge's debt laid on, then the debt paid"));
				helper.assertFalse(CooldownService.ready(w, TOCSIN), "the cooldown goes on");
			}
			// Fractions
			try (RescueScene s = new RescueScene(helper)) {
				ServerPlayer w = s.w();
				s.lethal(1.0F, 2.0F);
				w.setAttached(VeldarAttachments.EDGE, edge(w).withDebt(0.3F));
				w.heal(0.1F);
				w.heal(0.1F);
				helper.assertTrue(edge(w).debt() > 0.0F, "0.1 still owed: " + edge(w).debt());
				w.heal(0.1F);
				helper.assertValueEqual(edge(w).debt(), 0.0F, Component.literal("three of 0.1 pay 0.3 to the last sliver"));
				s.pass();
				assertEdgeGone(helper, w, "paid by fractions");
				helper.assertTrue(w.isAlive() && w.getHealth() >= 1.0F, "alive");
			}
			try (RescueScene s = new RescueScene(helper)) {
				ServerPlayer w = s.w();
				s.lethal(1.0F, 3.0F);
				helper.assertValueEqual(edge(w).debt(), 2.0F, Component.literal("debt 2"));
				w.heal(2.5F);
				helper.assertValueEqual(w.getHealth(), 1.5F, Component.literal("0.5 over reaches the health"));
				helper.assertValueEqual(edge(w).debt(), 0.0F, Component.literal("paid"));
			}
			// Other sources: Regeneration's own tick, a golden apple
			try (RescueScene s = new RescueScene(helper)) {
				ServerPlayer w = s.w();
				w.getAttribute(Attributes.MAX_ABSORPTION).setBaseValue(20.0);
				s.lethal(1.0F, 11.0F);
				helper.assertValueEqual(edge(w).debt(), 10.0F, Component.literal("debt 10"));
				w.addEffect(new MobEffectInstance(MobEffects.REGENERATION, 200, 0));
				MobEffects.REGENERATION.value().applyEffectTick(s.level, w, 0);
				helper.assertValueEqual(edge(w).debt(), 9.0F, Component.literal("Regeneration's tick pays 1"));
				helper.assertValueEqual(w.getHealth(), 1.0F, Component.literal("and health stays"));
				new ItemStack(Items.GOLDEN_APPLE).finishUsingItem(s.level, w);
				helper.assertValueEqual(w.getHealth(), 1.0F, Component.literal("a golden apple does not heal him: health 1"));
				helper.assertTrue(edge(w).debt() <= 5.0F + EPSILON, "its 4 absorption paid at once: " + edge(w).debt());
				helper.assertValueEqual(w.getAbsorptionAmount(), 0.0F, Component.literal("no absorption stays while the debt is bigger"));
				helper.assertTrue(edge(w) != null, "still on the edge");
			}
			// A PvP edge is paid as well
			try (RescueScene s = new RescueScene(helper)) {
				ServerPlayer w = s.w();
				ServerPlayer attacker = s.add(2.5, 4.5).player();
				w.setHealth(1.0F);
				RescueScene.hit(w, s.level.damageSources().playerAttack(attacker), 6.0F);
				helper.assertTrue(edge(w).pvp(), "a PvP edge");
				w.heal(5.0F);
				s.pass();
				assertEdgeGone(helper, w, "a PvP edge paid");
				helper.assertTrue(w.isAlive(), "alive");
			}
			// Off the edge nothing is paid
			try (RescueScene s = new RescueScene(helper)) {
				ServerPlayer w = s.w();
				w.setHealth(5.0F);
				w.heal(3.0F);
				helper.assertValueEqual(w.getHealth(), 8.0F, Component.literal("off the edge healing is plain"));
			}
		}, "iron_heart");
		helper.succeed();
	}

	/**
	 * A collection the game refuses at the term (the few ticks while the client has not loaded the world, a dimension change) is
	 * no pardon: the edge stays on and the debt is tried again at every look, and taken when the game allows (a debt of 19 kills at
	 * the term). Refused for longer than the retry window (5 s past the term) it is let go: the edge ends, he lives, «Долг
	 * Ложа» comes. The same for a debt that filled the cap, the window counted from the hit that filled it.
	 */
	@GameTest
	public void aRefusedCollectionIsTriedAgain(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (RescueScene s = new RescueScene(helper)) {
				ServerPlayer w = s.w();
				s.lethal(1.0F, 21.0F);
				changingDimension(w, true);
				s.passes(TERM);
				helper.assertTrue(w.isAlive() && edge(w) != null, "refused at the term: still on the edge, not pardoned");
				s.passes(80);
				helper.assertTrue(w.isAlive() && edge(w) != null, "and still 4 s past the term");
				changingDimension(w, false);
				s.pass();
				helper.assertFalse(w.isAlive(), "taken as soon as the game allows");
				assertEdgeGone(helper, w, "dead");
			}
			try (RescueScene s = new RescueScene(helper)) {
				ServerPlayer w = s.w();
				s.lethal(1.0F, 21.0F);
				changingDimension(w, true);
				s.passes(TERM + 98);
				helper.assertTrue(w.isAlive() && edge(w) != null, "still tried again 98 ticks past the term");
				s.pass();
				helper.assertTrue(w.isAlive(), "refused 100 ticks past the term: let go");
				assertEdgeGone(helper, w, "let go");
				helper.assertTrue(LodgeDebt.active(w), "«Долг Ложа» comes since he lives");
			}
			// The cap: the debt filled early in the term is tried again for the window from that moment, not from the far-off term
			try (RescueScene s = new RescueScene(helper)) {
				ServerPlayer w = s.w();
				s.lethal(1.0F, 21.0F);
				RescueScene.hit(w, s.level.damageSources().generic(), 3.0F);
				changingDimension(w, true);
				s.passes(40);
				helper.assertTrue(w.isAlive() && edge(w) != null, "refused at the cap: tried again");
				changingDimension(w, false);
				s.pass();
				helper.assertFalse(w.isAlive(), "taken as soon as the game allows");
			}
			try (RescueScene s = new RescueScene(helper)) {
				ServerPlayer w = s.w();
				s.lethal(1.0F, 21.0F);
				RescueScene.hit(w, s.level.damageSources().generic(), 3.0F);
				changingDimension(w, true);
				s.passes(100);
				helper.assertTrue(w.isAlive(), "refused for the whole window of 5 s: let go");
				assertEdgeGone(helper, w, "let go at the cap");
			}
		}, "iron_heart");
		helper.succeed();
	}

	// ----- Leaving and crashing: the edge is paused, never forgiven

	// The player's file as the game would write it now (what a crash leaves behind if it comes after this moment)
	private static CompoundTag saved(RescueScene s, ServerPlayer player) {
		TagValueOutput out = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, s.level.registryAccess());
		player.saveWithoutId(out);
		return out.buildResult();
	}

	// Takes the field off every compound called key, anywhere in the tag; true when there was one that had it
	private static boolean strip(CompoundTag tag, String key, String field) {
		boolean found = false;
		for (String name : List.copyOf(tag.keySet())) {
			Tag child = tag.get(name);
			if (!(child instanceof CompoundTag compound)) continue;
			if (name.equals(key) && compound.contains(field)) {
				compound.remove(field);
				found = true;
			} else {
				found |= strip(compound, key, field);
			}
		}
		return found;
	}

	// A login from this file: the data loaded before the player is placed (loaded runs on the player at that moment), the scene's clock jumped by gap first
	private static TestUtil.Connected loginFrom(RescueScene s, TestUtil.Connected old, CompoundTag file, long gap, java.util.function.Consumer<ServerPlayer> loaded) {
		GameProfile profile = old.player().getGameProfile();
		s.now += gap;
		CommonListenerCookie cookie = CommonListenerCookie.createInitial(profile, false);
		ServerPlayer fresh = new ServerPlayer(s.server, s.level, profile, cookie.clientInformation());
		fresh.load(TagValueInput.create(ProblemReporter.DISCARDING, s.level.registryAccess(), file));
		loaded.accept(fresh);
		Connection connection = new Connection(PacketFlow.SERVERBOUND);
		EmbeddedChannel channel = new EmbeddedChannel(connection);
		s.server.getPlayerList().placeNewPlayer(connection, fresh, cookie);
		return s.swap(old, new TestUtil.Connected(fresh, channel));
	}

	// A relog with the clock jumped by gap between the leave and the login (a night offline, a restarted tick counter)
	private static TestUtil.Connected relogAfter(RescueScene s, TestUtil.Connected old, long gap) {
		GameProfile profile = old.player().getGameProfile();
		old.leave();
		CompoundTag file = s.server.getPlayerList().loadPlayerData(new NameAndId(profile.id(), profile.name())).orElseThrow();
		return loginFrom(s, old, file, gap, p -> { });
	}

	// A crash: the file captured earlier is what the login finds, whatever the leave of the old connection saved after it
	private static TestUtil.Connected crashAfter(RescueScene s, TestUtil.Connected old, CompoundTag file, long gap, java.util.function.Consumer<ServerPlayer> loaded) {
		old.leave();
		return loginFrom(s, old, file, gap, loaded);
	}

	/**
	 * Leaving on the edge does not forgive the debt: the player comes back on the same edge, debt 12, health 1, no PvP flag,
	 * the term with the ticks he had left (200 of 800 were spent), the slowdown and the bell sign back, the cooldown still
	 * running, no «Долг Ложа» until an outcome. The term then runs out in the game's time and kills the debt.
	 */
	@GameTest
	public void leavingPausesTheEdge(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (RescueScene s = new RescueScene(helper)) {
				s.lethal(1.0F, 13.0F);
				helper.assertValueEqual(edge(s.w()).debt(), 12.0F, Component.literal("debt 12"));
				s.passes(200);
				helper.assertValueEqual(edge(s.w()).remaining(), TERM - 200, Component.literal("every pass writes the ticks left"));
				// The leave comes between two passes: the ticks left are counted again at the leave
				s.now += 2;
				TestUtil.Connected back = relogAfter(s, s.wearer, 0);
				ServerPlayer w = back.player();
				helper.assertTrue(chats(back.sent()).isEmpty(), "no line at login: " + chats(back.sent()));
				helper.assertTrue(w.isAlive() && edge(w) != null, "back alive and still on the edge");
				EdgeState e = edge(w);
				helper.assertValueEqual(e.debt(), 12.0F, Component.literal("the debt is kept"));
				helper.assertValueEqual(w.getHealth(), 1.0F, Component.literal("the health stays 1"));
				helper.assertFalse(e.pvp(), "no PvP flag");
				helper.assertValueEqual(e.remaining(), TERM - 202, Component.literal("the term resumes with what was left"));
				helper.assertValueEqual(e.deadline(), s.now + TERM - 202, Component.literal("and the deadline is made from it"));
				helper.assertTrue(e.rescuer().isEmpty(), "no rescuer");
				helper.assertTrue(hasModifier(w, Attributes.MOVEMENT_SPEED, SLOW), "the slowdown is back");
				helper.assertValueEqual(s.signs.sign(w, SignIds.TOCSIN), new Sign(SignIds.TOCSIN, TERM, TERM - 202, 12), Component.literal("the bell sign is back with the ticks left"));
				helper.assertFalse(CooldownService.ready(w, TOCSIN), "the cooldown keeps running");
				helper.assertFalse(LodgeDebt.active(w), "no «Долг Ложа» before an outcome");
				helper.assertValueEqual(w.getMaxHealth(), 20.0F, Component.literal("the maximum is whole"));
				s.passes(TERM - 202 - 2);
				helper.assertTrue(w.isAlive() && edge(w) != null, "alive to the last pass of the term");
				s.pass();
				helper.assertFalse(w.isAlive(), "the debt kills at the term");
				helper.assertTrue(w.getLastDamageSource().is(DebtDamage.DEBT), "of veldar:debt");
			}
		}, "iron_heart");
		helper.succeed();
	}

		/**
	 * The ticks left only fall: a relog neither lengthens the term nor shortens it, spamming it changes nothing, and a term with
	 * 10 ticks left is not raised to anything: the relog keeps 10 and the debt is collected 10 ticks later.
	 */
	@GameTest
	public void relogsDoNotExtendTheTerm(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (RescueScene s = new RescueScene(helper)) {
				s.lethal(1.0F, 13.0F);
				s.passes(200);
				ServerPlayer w = relogAfter(s, s.wearer, 0).player();
				helper.assertValueEqual(edge(w).remaining(), 600, Component.literal("600 after the first relog"));
				s.passes(100);
				for (int i = 0; i < 4; i++) {
					w = relogAfter(s, s.wearer, 0).player();
					helper.assertValueEqual(edge(w).remaining(), 500, Component.literal("relog " + i + " leaves 500 and neither adds nor takes"));
					helper.assertValueEqual(edge(w).deadline(), s.now + 500, Component.literal("the deadline follows"));
				}
				s.passes(489);
				helper.assertValueEqual(edge(w).remaining(), 10, Component.literal("10 ticks left"));
				for (int i = 0; i < 3; i++) {
					w = relogAfter(s, s.wearer, 0).player();
					helper.assertValueEqual(edge(w).remaining(), 10, Component.literal("a relog does not raise 10 to 100"));
					helper.assertValueEqual(edge(w).deadline(), s.now + 10, Component.literal("the deadline is 10 ticks off"));
				}
				s.passes(6);
				helper.assertTrue(w.isAlive(), "alive until the term");
				s.passes(6);
				helper.assertFalse(w.isAlive(), "the debt is collected at the term, not 100 ticks later");
			}
		}, "iron_heart");
		helper.succeed();
	}

	/** Until the client has loaded the world the game refuses every hit: the clock stands still, the player does not die, then the term runs as usual. */
	@GameTest
	public void theClockStandsStillWhileTheClientHasNotLoaded(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (RescueScene s = new RescueScene(helper)) {
				s.lethal(1.0F, 13.0F);
				s.passes(200);
				ServerPlayer w = relogAfter(s, s.wearer, 0).player();
				clientLoading(w, true);
				helper.assertValueEqual(edge(w).remaining(), TERM - 200, Component.literal("resumed with what was left"));
				s.passes(TERM);
				helper.assertTrue(w.isAlive() && edge(w) != null, "not dead long past the term: the clock stood still");
				helper.assertValueEqual(edge(w).remaining(), TERM - 200, Component.literal("the ticks left did not fall"));
				clientLoading(w, false);
				s.passes(TERM - 200 - 2);
				helper.assertTrue(w.isAlive(), "loaded: alive to the last pass of the term");
				s.passes(2);
				helper.assertFalse(w.isAlive(), "loaded: the term runs and kills");
			}
		}, "iron_heart");
		helper.succeed();
	}

	/** Joining already dead or dying takes the edge off and puts nothing back; the bell does not ring twice at login. */
	@GameTest
	public void aDeadPlayerIsReleasedAtLoginAndTheBellWaits(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (RescueScene s = new RescueScene(helper)) {
				s.lethal(1.0F, 13.0F);
				s.passes(200);
				ServerPlayer w = relogAfter(s, s.wearer, 0).player();
				helper.assertValueEqual(edge(w).nextBell(), s.now + 40L, Component.literal("the first bell one period after the login pulse"));
			}
			try (RescueScene s = new RescueScene(helper)) {
				s.lethal(1.0F, 13.0F);
				s.passes(200);
				CompoundTag file = saved(s, s.w());
				file.putFloat("Health", 0.0F);
				ServerPlayer w = crashAfter(s, s.wearer, file, 0, p -> { }).player();
				helper.assertTrue(w.isDeadOrDying(), "joined dying");
				assertEdgeGone(helper, w, "dying at login");
			}
		}, "iron_heart");
		helper.succeed();
	}

	/**
	 * Only the time spent in the game is spent: a night offline (the clock far ahead) and a restarted server (the tick counter
	 * back at a small number) cost the edge nothing, and the term after them is the 500 ticks that were left.
	 */
	@GameTest
	public void theTermCountsOnlyOnlineTimeAcrossARestart(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (RescueScene s = new RescueScene(helper)) {
				s.lethal(1.0F, 13.0F);
				s.passes(200);
				ServerPlayer w = relogAfter(s, s.wearer, 1_000_000L).player();
				helper.assertValueEqual(edge(w).remaining(), 600, Component.literal("a long night offline costs nothing"));
				helper.assertValueEqual(edge(w).deadline(), s.now + 600, Component.literal("deadline from the new clock"));
				s.passes(100);
				w = relogAfter(s, s.wearer, -(s.now - 1_000L)).player();
				helper.assertTrue(s.now == 1_000L, "the tick counter restarted");
				helper.assertValueEqual(edge(w).remaining(), 500, Component.literal("a counter back at 1000 costs nothing"));
				helper.assertValueEqual(edge(w).deadline(), 1_500L, Component.literal("deadline from the restarted clock"));
				s.passes(498);
				helper.assertTrue(w.isAlive() && edge(w) != null, "alive to the last pass");
				s.pass();
				helper.assertFalse(w.isAlive(), "dead at the term of the online time");
			}
		}, "iron_heart");
		helper.succeed();
	}

	/**
	 * A server that crashed on the edge: the file was saved without any leave, and the ticks left are in it because every pass
	 * writes them (the attachment is there after loading, before the join). The login resumes the edge from them.
	 */
	@GameTest
	public void crashFileResumesTheEdge(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (RescueScene s = new RescueScene(helper)) {
				TestUtil.Connected oldC = s.wearer;
				s.lethal(1.0F, 13.0F);
				s.passes(100);
				CompoundTag crashed = saved(s, s.w());
				// The leave of the old connection is not part of the crash: the later pass shows the file is the captured one
				s.passes(200);
				List<Integer> inFile = new ArrayList<>();
				ServerPlayer w = crashAfter(s, oldC, crashed, 5_000L, p -> {
					helper.assertTrue(edge(p) != null, "the edge is in the saved file");
					inFile.add(edge(p).remaining());
				}).player();
				helper.assertValueEqual(inFile, List.of(TERM - 100), Component.literal("with the ticks of the last pass before the crash"));
				helper.assertTrue(w.isAlive() && edge(w) != null, "still on the edge after the login");
				helper.assertValueEqual(edge(w).debt(), 12.0F, Component.literal("with its debt"));
				helper.assertValueEqual(w.getHealth(), 1.0F, Component.literal("at 1 health"));
				helper.assertValueEqual(edge(w).deadline(), s.now + TERM - 100, Component.literal("deadline from the clock of the new run"));
				helper.assertTrue(hasModifier(w, Attributes.MOVEMENT_SPEED, SLOW), "slowed");
				helper.assertValueEqual(s.signs.sign(w, SignIds.TOCSIN), new Sign(SignIds.TOCSIN, TERM, TERM - 100, 12), Component.literal("and the bell sign"));
				helper.assertFalse(LodgeDebt.active(w), "no «Долг Ложа»");
			}
		}, "iron_heart");
		helper.succeed();
	}

	/** An old file, from before the ticks left were written, is still cleaned up at login: the health is raised to 4 and «Долг Ложа» is laid on. */
	@GameTest
	public void aLegacyFileWithoutRemainingIsStillCleanedUp(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (RescueScene s = new RescueScene(helper)) {
				TestUtil.Connected oldC = s.wearer;
				s.lethal(1.0F, 13.0F);
				CompoundTag legacy = saved(s, s.w());
				helper.assertTrue(strip(legacy, "veldar:edge", "remaining"), "the edge in the file had remaining and now has not");
				ServerPlayer fresh = crashAfter(s, oldC, legacy, 0L, p -> {
					helper.assertTrue(edge(p) != null && edge(p).remaining() == EdgeState.NO_REMAINING, "the old edge reads as no remaining");
				}).player();
				assertEdgeGone(helper, fresh, "after the login");
				helper.assertTrue(fresh.isAlive(), "alive");
				helper.assertValueEqual(fresh.getHealth(), 4.0F, Component.literal("never left at 1 health"));
				helper.assertValueEqual(fresh.getMaxHealth(), 16.0F, Component.literal("with «Долг Ложа» on the maximum"));
				helper.assertValueEqual(LodgeDebt.remaining(fresh), 12000, Component.literal("for 10 minutes"));
			}
		}, "iron_heart");
		helper.succeed();
	}

	/**
	 * A debt of 19 survives a leave, and the next hit after the login fills the cap: dead at the next pass, with the deadline
	 * of the cap counted from the hit.
	 */
	@GameTest
	public void leavingAtNineteenThenAHitKillsThroughTheCap(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (RescueScene s = new RescueScene(helper)) {
				s.lethal(1.0F, 40.0F);
				helper.assertValueEqual(edge(s.w()).debt(), 19.0F, Component.literal("debt 19"));
				ServerPlayer w = relogAfter(s, s.wearer, 0).player();
				helper.assertValueEqual(edge(w).debt(), 19.0F, Component.literal("19 kept through the relog"));
				RescueScene.hit(w, s.level.damageSources().generic(), 2.0F);
				helper.assertValueEqual(edge(w).debt(), 20.0F, Component.literal("the hit fills the cap"));
				s.pass();
				helper.assertFalse(w.isAlive(), "dead of the cap at the next pass");
				helper.assertTrue(w.getLastDamageSource().is(DebtDamage.DEBT), "of veldar:debt");
			}
		}, "iron_heart");
		helper.succeed();
	}

	/**
	 * A leave while the game refuses the collection (the retry window) does not forgive either: the edge comes back with the
	 * login grace and is collected when the game allows, at the cap and at the term alike.
	 */
	@GameTest
	public void leavingInTheRetryWindowForgivesNothing(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			// The cap
			try (RescueScene s = new RescueScene(helper)) {
				s.lethal(1.0F, 40.0F);
				RescueScene.hit(s.w(), s.level.damageSources().generic(), 3.0F);
				changingDimension(s.w(), true);
				s.pass();
				helper.assertTrue(s.w().isAlive() && edge(s.w()) != null, "refused: tried again");
				ServerPlayer w = relogAfter(s, s.wearer, 0).player();
				helper.assertTrue(w.isAlive() && edge(w) != null, "the leave did not forgive the debt");
				helper.assertValueEqual(edge(w).remaining(), 0, Component.literal("nothing left at the cap"));
				changingDimension(w, true);
				s.passes(90);
				helper.assertTrue(w.isAlive() && edge(w) != null, "still tried again inside the window");
				changingDimension(w, false);
				s.pass();
				helper.assertFalse(w.isAlive(), "collected as soon as the game allows");
			}
			// The term
			try (RescueScene s = new RescueScene(helper)) {
				s.lethal(1.0F, 5.0F);
				changingDimension(s.w(), true);
				s.passes(TERM);
				helper.assertTrue(s.w().isAlive() && edge(s.w()) != null, "refused at the term");
				ServerPlayer w = relogAfter(s, s.wearer, 0).player();
				helper.assertTrue(w.isAlive() && edge(w) != null, "not forgiven by the leave");
				helper.assertValueEqual(edge(w).remaining(), 0, Component.literal("past the term: nothing left"));
				s.pass();
				helper.assertFalse(w.isAlive(), "collected at the first pass");
			}
		}, "iron_heart");
		helper.succeed();
	}

	/** A leave drops the rescuer: the count of the crouch starts over after the login, and the rescuer's palm is gone at once. */
	@GameTest
	public void leavingDropsTheRescuer(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (RescueScene s = new RescueScene(helper)) {
				s.lethal(1.0F, 13.0F);
				ServerPlayer r = s.add(3.5, 2.5).player();
				r.setShiftKeyDown(true);
				s.passes(20);
				helper.assertTrue(edge(s.w()).rescuer().isPresent(), "the rescuer is counted");
				helper.assertTrue(s.signs.sign(r, SignIds.TOCSIN_RESCUE) != null, "with his palm");
				ServerPlayer w = relogAfter(s, s.wearer, 0).player();
				helper.assertTrue(edge(w).rescuer().isEmpty(), "no rescuer after the login");
				helper.assertTrue(s.signs.sign(r, SignIds.TOCSIN_RESCUE) == null, "the palm came off at the leave");
				s.pass();
				helper.assertTrue(edge(w).rescuer().isPresent(), "the crouch is counted anew");
				s.passes(36);
				helper.assertTrue(w.isAlive() && edge(w) != null, "20 ticks of the old count do not carry over");
				s.passes(4);
				helper.assertTrue(w.isAlive() && edge(w) == null, "and the rescue completes after the whole crouch");
			}
		}, "iron_heart");
		helper.succeed();
	}

	/** The PvP flag and its short term survive a leave: the debt death after the login is a player's kill for the obelisk. */
	@GameTest
	public void thePvpFlagSurvivesALeave(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			DEATH_FLAGS.clear();
			watchingDeaths = true;
			try (RescueScene s = new RescueScene(helper)) {
				ServerPlayer attacker = s.add(2.5, 4.5).player();
				s.w().setHealth(1.0F);
				RescueScene.hit(s.w(), s.level.damageSources().playerAttack(attacker), 6.0F);
				helper.assertTrue(edge(s.w()).pvp(), "a PvP edge");
				s.passes(100);
				ServerPlayer w = relogAfter(s, s.wearer, 0).player();
				helper.assertTrue(edge(w).pvp(), "the flag is kept");
				helper.assertValueEqual(edge(w).remaining(), PVP_TERM - 100, Component.literal("with the short term"));
				DEATH_FLAGS.clear();
				s.passes(PVP_TERM - 100 - 2);
				helper.assertTrue(w.isAlive(), "alive to the last pass");
				s.pass();
				helper.assertFalse(w.isAlive(), "dead of the debt");
				helper.assertValueEqual(new ArrayList<>(DEATH_FLAGS), List.of(true), Component.literal("the obelisk reads a player's kill"));
			} finally {
				watchingDeaths = false;
			}
		}, "iron_heart");
		helper.succeed();
	}

	/** An operator who made the player creative or spectator while he was away: the first pass after the login ends the edge with no debt and no penalty. */
	@GameTest
	public void creativeOrSpectatorAtLoginEndsTheEdge(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			for (GameType mode : List.of(GameType.CREATIVE, GameType.SPECTATOR)) {
				try (RescueScene s = new RescueScene(helper)) {
					s.lethal(1.0F, 13.0F);
					s.w().setGameMode(mode);
					ServerPlayer w = relogAfter(s, s.wearer, 0).player();
					helper.assertTrue(edge(w) != null, mode + ": resumed at the login");
					s.pass();
					assertEdgeGone(helper, w, mode + " at the first pass");
					helper.assertFalse(LodgeDebt.active(w), mode + ": no debt of the Lodge");
					helper.assertValueEqual(w.getHealth(), 1.0F, Component.literal("the health is left alone"));
				}
			}
		}, "iron_heart");
		helper.succeed();
	}

	/** The totem kept in the hand through a crash still meets the debt at the term after the login (health 1, absorption kept, edge gone). */
	@GameTest
	public void theTotemMeetsTheDebtAfterACrash(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (RescueScene s = new RescueScene(helper)) {
				s.w().setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.TOTEM_OF_UNDYING));
				s.lethal(1.0F, 5.0F);
				s.passes(100);
				// The test connection's leave empties the inventory, so the player comes back from the file of a crash, which keeps it
				CompoundTag file = saved(s, s.w());
				ServerPlayer w = crashAfter(s, s.wearer, file, 0, p -> { }).player();
				helper.assertTrue(w.getOffhandItem().is(Items.TOTEM_OF_UNDYING), "the totem is kept in the file");
				s.passes(TERM - 100 - 2);
				helper.assertTrue(w.isAlive() && edge(w) != null, "alive to the last pass");
				s.pass();
				helper.assertTrue(w.isAlive() && w.getOffhandItem().isEmpty(), "the totem met the debt left at the term");
				helper.assertValueEqual(w.getHealth(), 1.0F, Component.literal("totem health"));
				helper.assertValueEqual(w.getAbsorptionAmount(), 8.0F, Component.literal("totem absorption is not eaten by the debt"));
				assertEdgeGone(helper, w, "after the term");
			}
		}, "iron_heart");
		helper.succeed();
	}

	/**
	 * An operator who takes the player out of survival on the edge (creative, spectator) ends it at the next look with no
	 * debt, no «Долг Ложа» and no penalty.
	 */
	@GameTest
	public void creativeOnTheEdgeEndsItWithoutADebt(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (RescueScene s = new RescueScene(helper)) {
				ServerPlayer w = s.w();
				s.lethal(1.0F, 30.0F);
				w.setGameMode(GameType.CREATIVE);
				s.pass();
				assertEdgeGone(helper, w, "creative");
				helper.assertFalse(LodgeDebt.active(w), "no debt of the Lodge");
				helper.assertValueEqual(w.getHealth(), 1.0F, Component.literal("the health is left alone"));
			}
		}, "iron_heart");
		helper.succeed();
	}

	// ----- PvP

	/**
	 * A lethal hit from a player makes the edge 20 s (a pass at 398 ticks is still on the edge, at 400 the term); a rescue
	 *  * stands him up with 4 health and forgives nothing, collecting the whole debt with a floor of 1: debt 2 leaves 2, debt
	 *  * 19 leaves 1. The attacker's own combat clock runs; the victim's does not.
	 */
	@GameTest
	public void playerHitMakesAShortEdgeAndTheRescueForgivesNothing(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (RescueScene s = new RescueScene(helper)) {
				ServerPlayer w = s.w();
				TestUtil.Connected attackerC = s.add(2.5, 4.5);
				TestUtil.Connected helperC = s.add(3.5, 2.5);
				helperC.player().setShiftKeyDown(true);
				DamageSource blow = s.level.damageSources().playerAttack(attackerC.player());
				for (float[] row : new float[][] {{2, 2}, {19, 1}}) {
					CooldownService.resetAll(w);
					LodgeDebt.clear(w);
					w.setHealth(1.0F);
					RescueScene.hit(w, blow, 1.0F + row[0]);
					helper.assertTrue(w.isAlive() && edge(w) != null, "on the edge");
					helper.assertTrue(edge(w).pvp(), "a player's blow: PvP");
					helper.assertValueEqual(edge(w).deadline(), s.now + PVP_TERM, Component.literal("twenty seconds"));
					s.passes(40);
					helper.assertTrue(edge(w) != null, "not yet rescued");
					s.pass();
					helper.assertTrue(w.isAlive() && edge(w) == null, "rescued");
					helper.assertValueEqual(w.getHealth(), row[1], Component.literal("4 health, the whole debt " + row[0] + " collected, never under 1"));
				}
				helper.assertTrue(CombatClock.inCombat(attackerC.player()), "the attacker is in combat");
				helper.assertFalse(CombatClock.inCombat(w), "the victim is not");

				// The short term, and a debt left at it kills
				helperC.player().setShiftKeyDown(false);
				CooldownService.resetAll(w);
				LodgeDebt.clear(w);
				w.setHealth(1.0F);
				RescueScene.hit(w, blow, 3.0F);
				s.passes(PVP_TERM - 2);
helper.assertTrue(w.isAlive() && edge(w) != null, "on the edge at 398 ticks");
s.pass();
helper.assertTrue(edge(w) == null && !w.isAlive(), "the term at 400: the debt of 2 kills");
			}
		}, "iron_heart");
		helper.succeed();
	}

	// An arrow of a player is a player's hit; a mob's arrow and a pet's bite are not
	@GameTest
	public void whoStrokeDecidesTheTerm(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (RescueScene s = new RescueScene(helper)) {
				ServerPlayer w = s.w();
				ServerPlayer shooter = s.add(2.5, 4.5).player();
				Arrow arrow = new Arrow(s.level, shooter, new ItemStack(Items.ARROW), new ItemStack(Items.BOW));
				try {
					RescueScene.hit(w, s.level.damageSources().arrow(arrow, shooter), 30.0F);
					helper.assertTrue(edge(w) != null && edge(w).pvp(), "a player's arrow: PvP");
					w.removeAttached(VeldarAttachments.EDGE);
					CooldownService.resetAll(w);
					Zombie zombie = s.zombie(3.0);
					RescueScene.hit(w, s.level.damageSources().mobAttack(zombie), 30.0F);
					helper.assertTrue(edge(w) != null && !edge(w).pvp(), "a zombie's blow: not PvP");
					w.removeAttached(VeldarAttachments.EDGE);
					CooldownService.resetAll(w);
					RescueScene.hit(w, s.level.damageSources().arrow(arrow, zombie), 30.0F);
					helper.assertTrue(edge(w) != null && !edge(w).pvp(), "a skeleton's kind of arrow: not PvP");
				} finally {
					arrow.discard();
				}
			}
		}, "iron_heart");
		helper.succeed();
	}

	/**
	 * The wielder decides, not the type of the weapon: a zombie strikes with a spear under the type spear (a real blow through
	 * doHurtTarget), and so can any mob, with a mace; such a lethal hit is a mob's, the edge is the long one. The same types
	 * with a player behind them are PvP.
	 */
	@GameTest
	public void aMobsSpearOrMaceBlowIsNotPvp(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (RescueScene s = new RescueScene(helper)) {
				ServerPlayer w = s.w();
				ServerPlayer enemy = s.add(2.5, 4.5).player();
				Zombie zombie = s.zombie(30.0);
				zombie.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.IRON_SPEAR));
				w.setHealth(5.0F);
				w.damageCooldownTime = 0;
				helper.assertTrue(zombie.doHurtTarget(s.level, w), "the zombie struck with its spear");
				helper.assertTrue(w.getLastDamageSource().is(DamageTypes.SPEAR), "the blow is typed spear: " + w.getLastDamageSource().getMsgId());
				helper.assertTrue(edge(w) != null && !edge(w).pvp(), "a zombie's spear: not PvP");
				helper.assertValueEqual(edge(w).deadline(), s.now + TERM, Component.literal("the long edge"));
				Tocsin.release(w);
				CooldownService.resetAll(w);

				RescueScene.hit(w, RescueScene.typed(s.level, DamageTypes.MACE_SMASH, zombie), 30.0F);
				helper.assertTrue(edge(w) != null && !edge(w).pvp(), "a mob's mace smash: not PvP");
				Tocsin.release(w);
				CooldownService.resetAll(w);

				RescueScene.hit(w, RescueScene.typed(s.level, DamageTypes.SPEAR, enemy), 30.0F);
				helper.assertTrue(edge(w) != null && edge(w).pvp(), "a player's spear: PvP");
				helper.assertValueEqual(edge(w).deadline(), s.now + PVP_TERM, Component.literal("the short edge"));
				Tocsin.release(w);
				CooldownService.resetAll(w);

				RescueScene.hit(w, s.level.damageSources().mace(enemy), 30.0F);
				helper.assertTrue(edge(w) != null && edge(w).pvp(), "a player's mace smash: PvP");
			}
		}, "iron_heart");
		helper.succeed();
	}

	// ----- When the hit kills as usual

	/** The void is never saved: a hit of out_of_world kills, on the edge or off it, and starts no cooldown. */
	@GameTest
	public void theVoidIsNeverSaved(GameTestHelper helper) {
		helper.assertValueEqual(DamageTypes.FELL_OUT_OF_WORLD.identifier().toString(), "minecraft:out_of_world", Component.literal("the id of the void"));
		TestUtil.withMasters(helper, () -> {
			try (RescueScene s = new RescueScene(helper)) {
				ServerPlayer w = s.w();
				RescueScene.hit(w, s.level.damageSources().fellOutOfWorld(), 100.0F);
				helper.assertFalse(w.isAlive(), "dead of the void");
				helper.assertTrue(edge(w) == null, "no edge");
				helper.assertTrue(CooldownService.ready(w, TOCSIN), "and no cooldown started");
			}
			try (RescueScene s = new RescueScene(helper)) {
				ServerPlayer w = s.w();
				s.lethal(1.0F, 5.0F);
				helper.assertTrue(w.isAlive() && edge(w) != null, "on the edge");
				RescueScene.hit(w, s.level.damageSources().fellOutOfWorld(), 4.0F);
				helper.assertFalse(w.isAlive(), "the void kills a player on the edge as well");
			}
		}, "iron_heart");
		helper.succeed();
	}

	/** /kill is never saved either: LivingEntity.kill is a hurt of generic_kill, and it kills on the edge and off it. */
	@GameTest
	public void killCommandIsNeverSaved(GameTestHelper helper) {
		helper.assertValueEqual(DamageTypes.GENERIC_KILL.identifier().toString(), "minecraft:generic_kill", Component.literal("the id of /kill"));
		TestUtil.withMasters(helper, () -> {
			try (RescueScene s = new RescueScene(helper)) {
				ServerPlayer w = s.w();
				w.kill(s.level);
				helper.assertTrue(w.getLastDamageSource().is(DamageTypes.GENERIC_KILL), "kill() is generic_kill");
				helper.assertFalse(w.isAlive(), "dead of /kill");
				helper.assertTrue(edge(w) == null && CooldownService.ready(w, TOCSIN), "no edge, no cooldown");
			}
			try (RescueScene s = new RescueScene(helper)) {
				ServerPlayer w = s.w();
				s.lethal(1.0F, 5.0F);
				helper.assertTrue(w.isAlive() && edge(w) != null, "on the edge");
				w.kill(s.level);
				helper.assertFalse(w.isAlive(), "/kill kills a player on the edge");
			}
			// The real command, through the server's dispatcher
			try (RescueScene s = new RescueScene(helper)) {
				ServerPlayer w = s.w();
				TestUtil.Reply reply = TestUtil.command(s.server, s.server.createCommandSourceStack(), "kill " + w.getPlainTextName());
				helper.assertTrue(reply.succeeded(), "the command ran: " + reply.lines());
				helper.assertFalse(w.isAlive(), "dead of the real /kill");
				helper.assertTrue(w.getLastDamageSource().is(DamageTypes.GENERIC_KILL), "of generic_kill");
			}
		}, "iron_heart");
		helper.succeed();
	}

	/**
	 * While the power cools down a lethal hit kills normally: a second one after the first edge is over, and at the tier
	 * of the memory the cooldown is 15 minutes where it is 20 without.
	 */
	@GameTest
	public void cooldownStartsOnTheEdgeAndBlocksTheNextOne(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (RescueScene s = new RescueScene(helper)) {
				ServerPlayer w = s.w();
				TestUtil.Connected helperC = s.add(3.5, 2.5);
				helperC.player().setShiftKeyDown(true);
				s.lethal(1.0F, 5.0F);
				s.passes(42);
				helper.assertTrue(w.isAlive() && edge(w) == null, "rescued");
				helper.assertFalse(CooldownService.ready(w, TOCSIN), "the cooldown is running");
				helper.assertTrue(CooldownService.remainingTicks(w, TOCSIN) > 23000, "from the moment of the edge, not of its end");
				helper.assertTrue(s.lethal(10.0F, 50.0F), "a second lethal hit");
				helper.assertFalse(w.isAlive(), "kills normally during the cooldown");
			}
			try (RescueScene s = new RescueScene(helper, player -> ManaTestUtil.tiered(helper, "iron_heart", player.nameAndId(), 1, 2))) {
				s.lethal(5.0F, 9.0F);
				helper.assertTrue(s.w().isAlive() && edge(s.w()) != null, "on the edge at memory tier 2");
				helper.assertValueEqual(CooldownService.remainingTicks(s.w(), TOCSIN), 18000, Component.literal("tier 2: 15 minutes"));
			}
		}, "iron_heart");
		helper.succeed();
	}

	/**
	 * The power is silent in the combat clock: while the wearer's own clock runs a lethal hit kills, nothing starts, and the
	 * cooldown stays ready for after the clock.
	 */
	@GameTest
	public void silentInTheCombatClock(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (RescueScene s = new RescueScene(helper)) {
				ServerPlayer w = s.w();
				CombatClock.start(w);
				helper.assertTrue(CombatClock.inCombat(w), "in combat");
				s.lethal(5.0F, 50.0F);
				helper.assertFalse(w.isAlive(), "no edge in the combat clock");
				helper.assertTrue(edge(w) == null && CooldownService.ready(w, TOCSIN), "no edge, no cooldown");
			}
		}, "iron_heart");
		helper.succeed();
	}

	/** Strangers, unissued masters and blanks get nothing: the chest piece must sound for the one who wears it. */
	@GameTest
	public void onlyASoundingChestPieceSaves(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			// A stranger's: issued to someone else
			try (RescueScene s = new RescueScene(helper, player -> TestUtil.master(helper, "iron_heart", TestUtil.player(), 1))) {
				s.lethal(5.0F, 50.0F);
				helper.assertFalse(s.w().isAlive(), "a stranger's Железное Сердце does not save");
				helper.assertTrue(edge(s.w()) == null, "no edge");
			}
			// A stack whose master has no registry entry
			try (RescueScene s = new RescueScene(helper, player -> {
				ItemStack unissued = TestUtil.master(helper, "iron_heart", player.nameAndId(), 1);
				TestUtil.registry(helper).restore(TestUtil.id("iron_heart"), null);
				return unissued;
			})) {
				s.lethal(5.0F, 50.0F);
				helper.assertFalse(s.w().isAlive(), "an unissued master does not save");
			}
			// A blank: never issued
			try (RescueScene s = new RescueScene(helper, player -> new ItemStack(VeldarItems.IRON_HEART))) {
				s.lethal(5.0F, 50.0F);
				helper.assertFalse(s.w().isAlive(), "a blank does not save");
			}
			// Nothing worn
			try (RescueScene s = new RescueScene(helper, player -> ItemStack.EMPTY)) {
				s.lethal(5.0F, 50.0F);
				helper.assertFalse(s.w().isAlive(), "nobody in no chest piece is saved");
			}
			// The same piece in the hand grants nothing (it works only in its slot)
			try (RescueScene s = new RescueScene(helper, player -> ItemStack.EMPTY)) {
				s.w().setItemSlot(EquipmentSlot.MAINHAND, TestUtil.master(helper, "iron_heart", s.w().nameAndId(), 1));
				s.lethal(5.0F, 50.0F);
				helper.assertFalse(s.w().isAlive(), "held, it does not save");
			}
		}, "iron_heart");
		helper.succeed();
	}

	// ----- The totem

	/**
	 * Набат runs before the totem and spends nothing of it: a lethal hit puts the wearer on the edge with the totem still in
	 * his hand. At the term a debt that is left is met by the totem, which is spent then and saves him (health 1), and
	 * «Долг Ложа» comes since he lives.
	 */
	@GameTest
	public void totemIsKeptByTheEdgeAndSavesAfterTheTerm(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (RescueScene s = new RescueScene(helper)) {
				ServerPlayer w = s.w();
				w.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.TOTEM_OF_UNDYING));
				s.lethal(1.0F, 21.0F);
				helper.assertTrue(edge(w) != null, "the edge took the hit");
				helper.assertTrue(w.getOffhandItem().is(Items.TOTEM_OF_UNDYING), "the totem is not spent by the edge");
				helper.assertTrue(w.getActiveEffects().isEmpty(), "and the totem's effects are not given");
				s.passes(TERM);
				helper.assertTrue(w.isAlive(), "the totem saved him from the debt");
				helper.assertTrue(w.getOffhandItem().isEmpty(), "and was spent then");
				helper.assertValueEqual(w.getHealth(), 1.0F, Component.literal("totem health"));
				helper.assertValueEqual(w.getAbsorptionAmount(), 8.0F, Component.literal("totem absorption is not eaten by the debt"));
				helper.assertTrue(LodgeDebt.active(w), "«Долг Ложа» on a player who lives");
				assertEdgeGone(helper, w, "after the term");
			}
		}, "iron_heart");
		helper.succeed();
	}

	/**
	 * The numbers are the table's, not the code's: with the params of tocsin.json changed (cap 10, term 100 ticks, forgiveness
	 *  * 5, rescue health 8, Lodge debt of 2000 ticks and 2 health points) the cap (the first hit stops one short of it), the term,
	 *  * the forgiveness and the Lodge debt follow; the shipped table gives the documented ones again after.
	 */
	@GameTest
	public void numbersComeFromTheTable(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			TestUtil.withTable(table -> {
				Map<Identifier, PowerDef> defs = new LinkedHashMap<>(table.defs());
				PowerDef old = defs.get(TOCSIN);
				Map<String, Float> params = new HashMap<>(old.params());
				params.put("debt_cap", 10F);
				params.put("edge_ticks", 100F);
				params.put("forgive", 5F);
				params.put("rescue_health", 8F);
				params.put("lodge_ticks", 2000F);
				params.put("lodge_cut", 2F);
				defs.put(TOCSIN, new PowerDef(TOCSIN, old.kind(), params, old.property(), old.strength(), old.silentInCombat(), old.drip(), old.defaultOn()));
				return new PowerTable(defs, table.masters(), table.rules(), table.revision());
			}, () -> {
				try (RescueScene s = new RescueScene(helper)) {
					ServerPlayer w = s.w();
					TestUtil.Connected helperC = s.add(3.5, 2.5);
					helperC.player().setShiftKeyDown(true);
					s.lethal(1.0F, 51.0F);
					helper.assertValueEqual(edge(w).debt(), 9.0F, Component.literal("one short of the cap of the table"));
					helper.assertValueEqual(edge(w).deadline(), s.now + 100, Component.literal("the term of the table"));
					s.passes(42);
					helper.assertTrue(w.isAlive() && edge(w) == null, "rescued");
					helper.assertValueEqual(w.getHealth(), 4.0F, Component.literal("8 health, 5 of 9 forgiven, 4 collected: 4"));
				}
			});
		}, "iron_heart");
		helper.succeed();
	}

	// A player who died on the edge (the void) and leaves from the death screen stays dead: the leave takes the edge off and heals nobody
	@GameTest
	public void leavingDeadOnTheEdgeHealsNobody(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (RescueScene s = new RescueScene(helper)) {
				ServerPlayer w = s.w();
				s.lethal(1.0F, 5.0F);
				RescueScene.hit(w, s.level.damageSources().fellOutOfWorld(), 4.0F);
				helper.assertFalse(w.isAlive(), "dead on the edge");
				s.wearer.leave();
				helper.assertFalse(w.isAlive(), "still dead after the leave");
				helper.assertValueEqual(w.getHealth(), 0.0F, Component.literal("nobody was healed"));
				helper.assertTrue(edge(w) == null && !LodgeDebt.active(w), "no edge, no debt of the Lodge");
			}
		}, "iron_heart");
		helper.succeed();
	}

	// ----- The damage types

	/**
	 * veldar:debt and veldar:oath are data: registered, with the tags the rules need. The debt bypasses armor, enchantments,
	 * Resistance, a shield (through the armor tag) and the hurt cooldown, has no knockback and is never scaled; the oath is
	 * only knockback-free, and the wearer's armor counts. Behaviour: on hard difficulty, in armor 20 and inside the hurt
	 * cooldown, a debt of 4 takes exactly 4, where a generic hit of the same size is held off by the cooldown.
	 */
	@GameTest
	public void damageTypesAreDataWithTheRightTags(GameTestHelper helper) {
		ServerLevel level = helper.getLevel();
		var registry = level.registryAccess().lookupOrThrow(Registries.DAMAGE_TYPE);
		helper.assertTrue(registry.get(DebtDamage.DEBT).isPresent() && registry.get(DebtDamage.OATH).isPresent(), "both types are registered");
		DamageSource debt = DebtDamage.debt(level);
		helper.assertTrue(debt.is(DamageTypeTags.BYPASSES_ARMOR) && debt.is(DamageTypeTags.BYPASSES_ENCHANTMENTS) && debt.is(DamageTypeTags.BYPASSES_RESISTANCE)
			&& debt.is(DamageTypeTags.BYPASSES_COOLDOWN) && debt.is(DamageTypeTags.NO_KNOCKBACK) && debt.is(DamageTypeTags.BYPASSES_SHIELD), "the tags of the debt");
		helper.assertFalse(debt.scalesWithDifficulty(), "never scaled");
		helper.assertValueEqual(debt.getMsgId(), "veldar.debt", Component.literal("message id"));
		DamageSource oath = new DamageSource(registry.getOrThrow(DebtDamage.OATH));
		helper.assertTrue(oath.is(DamageTypeTags.NO_KNOCKBACK), "the oath has no knockback");
		helper.assertFalse(oath.is(DamageTypeTags.BYPASSES_ARMOR) || oath.is(DamageTypeTags.BYPASSES_ENCHANTMENTS) || oath.is(DamageTypeTags.BYPASSES_COOLDOWN),
			"and the wearer's armor and enchantments count");
		helper.assertFalse(oath.scalesWithDifficulty(), "not scaled");
		helper.assertValueEqual(oath.getMsgId(), "veldar.oath", Component.literal("oath message id"));

		MinecraftServer server = level.getServer();
		Difficulty before = server.getWorldData().getDifficulty();
		TestUtil.Connected c = TestUtil.connect(helper);
		try {
			server.setDifficulty(Difficulty.HARD, true);
			ServerPlayer p = c.player();
			p.setGameMode(GameType.SURVIVAL);
			p.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
			p.getAttribute(Attributes.ARMOR).setBaseValue(20.0);
			p.damageCooldownTime = 20;
			p.hurtServer(level, debt, 4.0F);
			helper.assertValueEqual(p.getHealth(), 16.0F, Component.literal("exactly 4: through armor 20, hard difficulty and the hurt cooldown"));
			p.hurtServer(level, level.damageSources().generic(), 4.0F);
			helper.assertValueEqual(p.getHealth(), 16.0F, Component.literal("a generic hit of the same size is held off by the cooldown"));
			helper.assertValueEqual(debt.getLocalizedDeathMessage(p).getString(), p.getPlainTextName() + " не расплатился с Ложем", Component.literal("debt death message"));
			helper.assertValueEqual(oath.getLocalizedDeathMessage(p).getString(), p.getPlainTextName() + " отдал последние сердца за друзей", Component.literal("oath death message"));
		} finally {
			server.setDifficulty(before, true);
			c.leave();
		}
		helper.succeed();
	}

	// ----- The node

	/**
	 * DeathSaves: Набат is the shipped saver; later savers keep the documented order (Набат, Порука, Вернуть) whatever the
	 * order of registration; one rescue per death (the first that saves, the others are not asked); a saver that throws is
	 * skipped and the next is tried; a saver that says it saved without healing is given 1 health; creative and spectator
	 * players are never offered; the void, /kill and the debt are never offered (the saveable test).
	 */
	@GameTest
	public void deathSavesNodeRules(GameTestHelper helper) {
		helper.assertValueEqual(DeathSaves.names(), List.of("tocsin", "surety", "return"), Component.literal("the shipped savers in priority order"));
		helper.assertTrue(DeathSaves.ORDER_TOCSIN < DeathSaves.ORDER_SURETY && DeathSaves.ORDER_SURETY < DeathSaves.ORDER_RETURN, "Набат, Порука, Вернуть");
		ServerLevel level = helper.getLevel();
		DeathSaves.Snapshot shipped = DeathSaves.snapshot();
		TestUtil.Connected c = TestUtil.connect(helper);
		try {
			ServerPlayer p = c.player();
			p.setGameMode(GameType.SURVIVAL);
			DeathSaves.clear();
			List<String> asked = new ArrayList<>();
			DeathSaves.register(DeathSaves.ORDER_RETURN, "return", (player, source, amount) -> {
				asked.add("return");
				return false;
			});
			DeathSaves.register(DeathSaves.ORDER_SURETY, "surety", (player, source, amount) -> {
				asked.add("surety");
				throw new IllegalStateException("a broken saver of a test");
			});
			DeathSaves.register(DeathSaves.ORDER_TOCSIN, "tocsin_stand_in", (player, source, amount) -> {
				asked.add("tocsin");
				return false;
			});
			helper.assertValueEqual(DeathSaves.names(), List.of("tocsin_stand_in", "surety", "return"), Component.literal("the order, however they were registered"));
			DamageSource generic = level.damageSources().generic();
			helper.assertTrue(ServerLivingEntityEvents.ALLOW_DEATH.invoker().allowDeath(p, generic, 5.0F), "nobody saves: the death goes ahead");
			helper.assertValueEqual(asked, List.of("tocsin", "surety", "return"), Component.literal("all asked in order, the thrower skipped"));

			asked.clear();
			DeathSaves.clear();
			DeathSaves.register(10, "first", (player, source, amount) -> {
				asked.add("first");
				return true;
			});
			DeathSaves.register(20, "second", (player, source, amount) -> {
				asked.add("second");
				return true;
			});
			p.setHealth(0.0F);
			helper.assertFalse(ServerLivingEntityEvents.ALLOW_DEATH.invoker().allowDeath(p, generic, 5.0F), "saved");
			helper.assertValueEqual(asked, List.of("first"), Component.literal("one rescue per death"));
			helper.assertValueEqual(p.getHealth(), 1.0F, Component.literal("a saver that did not heal is given 1 health"));

			asked.clear();
			for (DamageSource never : List.of(level.damageSources().fellOutOfWorld(), level.damageSources().genericKill(), DebtDamage.debt(level))) {
				helper.assertFalse(DeathSaves.saveable(never), never.getMsgId() + " is never saved");
				helper.assertTrue(ServerLivingEntityEvents.ALLOW_DEATH.invoker().allowDeath(p, never, 5.0F), never.getMsgId() + " goes ahead");
			}
			helper.assertTrue(DeathSaves.saveable(generic) && DeathSaves.saveable(level.damageSources().mobAttack(p)), "ordinary hits are saveable");
			helper.assertTrue(asked.isEmpty(), "no saver was asked about them: " + asked);

			for (GameType mode : List.of(GameType.CREATIVE, GameType.SPECTATOR)) {
				p.setGameMode(mode);
				helper.assertTrue(ServerLivingEntityEvents.ALLOW_DEATH.invoker().allowDeath(p, generic, 5.0F), mode + ": the death goes ahead");
			}
			helper.assertTrue(asked.isEmpty(), "and no saver was asked in creative or spectator: " + asked);
		} finally {
			DeathSaves.restore(shipped);
			c.leave();
		}
		helper.assertValueEqual(DeathSaves.names(), List.of("tocsin", "surety", "return"), Component.literal("the shipped node is back"));
		helper.succeed();
	}

	// ----- The real scheduler

	/**
	 * The pass is run by the server's own schedule on the real tick counter: a wearer put on the edge by a real hit, with a
	 * rescuer crouching beside him, is stood up some 40 ticks later without any call of the test, and the debt of the Lodge
	 * has started to count down.
	 */
	@GameTest(maxTicks = 120)
	public void schedulerRunsThePass(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			RescueScene s = new RescueScene(helper);
			// The real clock: the scene's seams are taken off again
			Tocsin.setClock(null);
			TestUtil.Connected helperC = s.add(3.5, 2.5);
			helperC.player().setShiftKeyDown(true);
			s.lethal(1.0F, 6.0F);
			helper.assertTrue(edge(s.w()) != null, "on the edge");
			helper.runAfterDelay(70, () -> {
				try {
					helper.assertTrue(edge(s.w()) == null, "stood up by the server's own passes");
					helper.assertTrue(s.w().isAlive(), "alive");
					int elapsed = 12000 - LodgeDebt.remaining(s.w());
					helper.assertTrue(LodgeDebt.active(s.w()) && elapsed % 20 == 0 && elapsed >= 20 && elapsed <= 40,
						"and the debt of the Lodge counts down by whole passes of 20 ticks, one or two by now: " + elapsed);
				} finally {
					s.close();
				}
				helper.succeed();
			});
		}, "iron_heart");
	}

	/**
	 * A pass of the Lodge's debt does not rewrite the modifier it has put (a fresh copy would mark the attribute dirty and send
	 * it to the client every second for ten minutes): the very same modifier is there after a pass; a bigger cut replaces it.
	 */
	@GameTest
	public void aLodgeDebtPassLeavesTheModifierAlone(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (RescueScene s = new RescueScene(helper)) {
				ServerPlayer w = s.w();
				LodgeDebt.apply(w, 4, 12000, false);
				AttributeModifier put = w.getAttribute(Attributes.MAX_HEALTH).getModifier(LODGE);
				helper.assertTrue(put != null && put.amount() == -4.0, "two hearts off: " + put);
				LodgeDebt.advance(w, 20);
				helper.assertValueEqual(LodgeDebt.remaining(w), 11980, Component.literal("a pass took 20 ticks"));
				helper.assertTrue(w.getAttribute(Attributes.MAX_HEALTH).getModifier(LODGE) == put, "the same modifier, not a fresh copy");
				LodgeDebt.apply(w, 6, 100, false);
				AttributeModifier bigger = w.getAttribute(Attributes.MAX_HEALTH).getModifier(LODGE);
				helper.assertTrue(bigger != put && bigger.amount() == -6.0, "a bigger cut replaces it: " + bigger);
				helper.assertValueEqual(LodgeDebt.remaining(w), 11980, Component.literal("and the longer time stands"));
			}
		}, "iron_heart");
		helper.succeed();
	}

	/**
	 * The server's own schedule counts the Lodge's debt down by 20 ticks at each of its passes (one on every tick whose count is a
	 * multiple of 20), not faster: 100 ticks later the debt has lost 20 times the number of passes that fell in between.
	 */
	@GameTest(maxTicks = 140)
	public void lodgeDebtRunsAtTheServersPace(GameTestHelper helper) {
		TestUtil.Connected c = TestUtil.connect(helper);
		ServerPlayer w = c.player();
		long start = helper.getLevel().getServer().getTickCount();
		LodgeDebt.apply(w, 4, 12000, false);
		helper.runAfterDelay(100, () -> {
			try {
				long end = helper.getLevel().getServer().getTickCount();
				// The pass is at the end of a server tick; the edges of the interval are uncertain by a tick either way
				long fewest = (end - 2) / 20 - start / 20;
				long most = end / 20 - (start - 1) / 20;
				long elapsed = 12000 - LodgeDebt.remaining(w);
				helper.assertTrue(elapsed % 20 == 0 && elapsed >= 20 * fewest && elapsed <= 20 * most,
					"20 ticks per pass: took " + elapsed + " over server ticks " + start + " to " + end);
			} finally {
				LodgeDebt.clear(w);
				c.leave();
			}
			helper.succeed();
		});
	}

	/**
	 * The debt has no killer of its own, so when the player it kills has a kill credit, vanilla asks for the death message with
	 * «.player» added: both keys exist and read as Russian text, never as a raw key. A player's blow and a zombie's give the
	 * credit; the oath reads the same way.
	 */
	@GameTest
	public void theDebtDeathNamesTheCreditedKiller(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (RescueScene s = new RescueScene(helper)) {
				ServerPlayer w = s.w();
				ServerPlayer attacker = s.add(2.5, 4.5).player();
				w.setHealth(1.0F);
				RescueScene.hit(w, s.level.damageSources().playerAttack(attacker), 6.0F);
				helper.assertTrue(w.isAlive() && edge(w) != null, "on the edge");
				s.wearer.sent();
				s.passes(PVP_TERM);
helper.assertFalse(w.isAlive(), "dead of the debt");
helper.assertValueEqual(deathScreen(s.wearer.sent()),
w.getPlainTextName() + " не расплатился с Ложем после схватки с " + attacker.getPlainTextName(), Component.literal("the death message with a player's credit"));
				DamageSource oath = new DamageSource(s.level.registryAccess().lookupOrThrow(Registries.DAMAGE_TYPE).getOrThrow(DebtDamage.OATH));
				helper.assertValueEqual(oath.getLocalizedDeathMessage(w).getString(),
					w.getPlainTextName() + " отдал последние сердца за друзей в схватке с " + attacker.getPlainTextName(), Component.literal("the oath's death message with the credit"));
			}
			try (RescueScene s = new RescueScene(helper)) {
				ServerPlayer w = s.w();
				Zombie zombie = s.zombie(30.0);
				w.setHealth(1.0F);
				w.damageCooldownTime = 0;
				zombie.doHurtTarget(s.level, w);
				helper.assertTrue(w.isAlive() && edge(w) != null, "on the edge by a zombie");
				s.wearer.sent();
				s.passes(TERM);
helper.assertFalse(w.isAlive(), "dead of the debt");
helper.assertValueEqual(deathScreen(s.wearer.sent()),
w.getPlainTextName() + " не расплатился с Ложем после схватки с " + zombie.getName().getString(), Component.literal("the death message with a mob's credit"));
			}
		}, "iron_heart");
		helper.succeed();
	}

	// ----- The signs row (0.2.5)

	/**
	 * The bell of the edge follows it: a bell with the debt on it and the term as its ring at the entry, the debt growing with
	 * every hit taken on the edge and shrinking with every payment, the ring running on the clock of the signs, gone when the
	 * edge ends; and «Долг Ложа» hangs after it.
	 */
	@GameTest
	public void theBellSignFollowsTheEdge(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (RescueScene s = new RescueScene(helper)) {
				ServerPlayer w = s.w();
				s.signs.clear();
				s.lethal(5.0F, 12.0F);
				helper.assertValueEqual(s.signs.sign(w, SignIds.TOCSIN), new Sign(SignIds.TOCSIN, TERM, TERM, 7), Component.literal("a bell, the debt 7, the term 800 ticks"));
				s.passes(200);
				helper.assertValueEqual(SignService.signs(w).getFirst(), new Sign(SignIds.TOCSIN, TERM, TERM - 200, 7), Component.literal("the ring has run a quarter"));
				helper.assertTrue(s.hit(s.level.damageSources().generic(), 4.0F), "a hit on the edge");
				helper.assertValueEqual(edge(w).debt(), 11.0F, Component.literal("the debt grows"));
				helper.assertValueEqual(s.signs.sign(w, SignIds.TOCSIN), new Sign(SignIds.TOCSIN, TERM, TERM - 200, 11), Component.literal("the number follows, the ring runs on"));
				w.heal(2.0F);
				helper.assertValueEqual(s.signs.sign(w, SignIds.TOCSIN), new Sign(SignIds.TOCSIN, TERM, TERM - 200, 9), Component.literal("and follows a payment as well"));
				int told = s.signs.to(w).size();
				s.passes(20);
				helper.assertValueEqual(s.signs.to(w).size(), told, Component.literal("a second of the edge sends nothing: the client counts the ring"));

				Tocsin.release(w);
				helper.assertTrue(s.signs.sign(w, SignIds.TOCSIN) == null, "the bell goes when the edge is let go");
			}
			// Ends of the edge by the debt paid at once (an exact hit): the bell comes off and the chain goes on
			try (RescueScene s = new RescueScene(helper)) {
				ServerPlayer w = s.w();
				s.lethal(5.0F, 5.0F);
				helper.assertValueEqual(edge(w).debt(), 0.0F, Component.literal("no debt"));
				s.pass();
				helper.assertTrue(w.isAlive() && edge(w) == null, "no debt: the edge ends and he lives");
				helper.assertTrue(s.signs.sign(w, SignIds.TOCSIN) == null, "the bell is off");
				helper.assertValueEqual(s.signs.sign(w, SignIds.LODGE_DEBT), new Sign(SignIds.LODGE_DEBT, 12000, 12000, 2), Component.literal("the chain: two hearts for ten minutes"));
			}
			// And by a payment
			try (RescueScene s = new RescueScene(helper)) {
				ServerPlayer w = s.w();
				s.lethal(1.0F, 7.0F);
				helper.assertTrue(s.signs.sign(w, SignIds.TOCSIN) != null, "on the edge");
				w.heal(6.0F);
				s.pass();
				helper.assertTrue(edge(w) == null && s.signs.sign(w, SignIds.TOCSIN) == null, "paid: no bell");
				helper.assertTrue(s.signs.sign(w, SignIds.LODGE_DEBT) != null, "the chain");
			}
		}, "iron_heart");
		helper.succeed();
	}

	/** The signs go to the one they hang on: the wearer's bell is not told to the rescuer, and the rescuer's palm not to the wearer. */
	@GameTest
	public void theSignsGoOnlyToTheirOwners(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (RescueScene s = new RescueScene(helper)) {
				ServerPlayer w = s.w();
				TestUtil.Connected helperC = s.add(3.5, 2.5);
				ServerPlayer r = helperC.player();
				r.setShiftKeyDown(true);
				s.lethal(1.0F, 10.0F);
				s.passes(4);
				helper.assertTrue(s.signs.sign(w, SignIds.TOCSIN) != null && s.signs.sign(r, SignIds.TOCSIN) == null, "the bell is the wearer's");
				helper.assertTrue(s.signs.sign(r, SignIds.TOCSIN_RESCUE) != null && s.signs.sign(w, SignIds.TOCSIN_RESCUE) == null, "the palm is the rescuer's");
				helper.assertValueEqual(s.signs.sign(r, SignIds.TOCSIN_RESCUE), new Sign(SignIds.TOCSIN_RESCUE, 40, 40, Sign.NO_NUMBER),
					Component.literal("told with two seconds of the crouch before him"));
				helper.assertValueEqual(SignService.signs(r), List.of(new Sign(SignIds.TOCSIN_RESCUE, 40, 38, Sign.NO_NUMBER)),
					Component.literal("and the ring has run the two ticks of the second look since (the server's own count)"));
			}
		}, "iron_heart");
		helper.succeed();
	}

	/**
	 * The palm of the rescuer comes off when he stands up, when he goes out of reach, when another takes his place, and when the edge
	 * ends some other way; it is hung once, not sent again every look.
	 */
	@GameTest
	public void thePalmComesOffWhenTheCrouchEnds(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (RescueScene s = new RescueScene(helper)) {
				ServerPlayer w = s.w();
				TestUtil.Connected nearC = s.add(3.5, 2.5);
				TestUtil.Connected otherC = s.add(1.5, 2.5);
				ServerPlayer r = nearC.player();
				ServerPlayer other = otherC.player();
				s.lethal(1.0F, 10.0F);
				r.setShiftKeyDown(true);
				s.signs.clear();
				s.passes(10);
				helper.assertValueEqual(s.signs.to(r).size(), 1, Component.literal("the palm is told once for five looks"));
				helper.assertTrue(s.signs.sign(r, SignIds.TOCSIN_RESCUE) != null, "hung");
				r.setShiftKeyDown(false);
				s.pass();
				helper.assertTrue(s.signs.sign(r, SignIds.TOCSIN_RESCUE) == null, "he stood up: the palm is off");
				helper.assertTrue(edge(w) != null, "and the edge goes on");

				// A closer one takes over only after the first has stopped
				extendTerm(s, w);
				r.setShiftKeyDown(true);
				s.passes(4);
				helper.assertTrue(s.signs.sign(r, SignIds.TOCSIN_RESCUE) != null, "the first again");
				r.snapTo(r.getX() + 20.0, r.getY(), r.getZ());
				other.setShiftKeyDown(true);
				s.pass();
				helper.assertTrue(s.signs.sign(r, SignIds.TOCSIN_RESCUE) == null, "out of reach: the palm is off");
				helper.assertTrue(s.signs.sign(other, SignIds.TOCSIN_RESCUE) != null, "and the one who is near wears it");

				// The edge ends by the debt paid while he crouches: his palm goes with it
w.heal(20.0F);
s.pass();
helper.assertTrue(edge(w) == null, "paid");
				helper.assertTrue(s.signs.sign(other, SignIds.TOCSIN_RESCUE) == null, "no palm left on the one who crouched");
				helper.assertTrue(SignService.signs(other).isEmpty() && SignService.signs(r).isEmpty(), "nothing hangs on either");
			}
		}, "iron_heart");
		helper.succeed();
	}

	/** «Долг Ложа» as a sign: hung when laid on with the hearts and the time, off when paid or cleared, the larger of two debts shown. */
	@GameTest
	public void theChainShowsTheLodgeDebt(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (RescueScene s = new RescueScene(helper)) {
				ServerPlayer w = s.w();
				s.signs.clear();
				LodgeDebt.apply(w, 4, 12000, true);
				helper.assertValueEqual(s.signs.sign(w, SignIds.LODGE_DEBT), new Sign(SignIds.LODGE_DEBT, 12000, 12000, 2), Component.literal("two hearts, ten minutes"));
				LodgeDebt.advance(w, 20);
				s.now += 20;
				helper.assertValueEqual(SignService.signs(w).getFirst(), new Sign(SignIds.LODGE_DEBT, 12000, 11980, 2), Component.literal("a second of play later"));
				helper.assertValueEqual(s.signs.to(w).size(), 1, Component.literal("a second of play told nothing"));
				// A bigger debt over it: the larger cut and the longer time are shown
				LodgeDebt.apply(w, 8, 18000, false);
				helper.assertValueEqual(s.signs.sign(w, SignIds.LODGE_DEBT), new Sign(SignIds.LODGE_DEBT, 18000, 18000, 4), Component.literal("four hearts, fifteen minutes: the ring is the longer one"));
				LodgeDebt.clear(w);
				helper.assertTrue(s.signs.sign(w, SignIds.LODGE_DEBT) == null, "cleared: off");
				LodgeDebt.apply(w, 2, 40, false);
				LodgeDebt.advance(w, 40);
				helper.assertTrue(s.signs.sign(w, SignIds.LODGE_DEBT) == null && !LodgeDebt.active(w), "paid: off");
			}
		}, "iron_heart");
		helper.succeed();
	}

	// The edge is stored under its own attachment type and not copied to the next life
	@GameTest
	public void edgeAndDebtAreNotCopiedOnDeath(GameTestHelper helper) {
		helper.assertValueEqual(VeldarAttachments.EDGE.identifier().toString(), "veldar:edge", Component.literal("edge id"));
		helper.assertValueEqual(VeldarAttachments.LODGE_DEBT.identifier().toString(), "veldar:lodge_debt", Component.literal("debt id"));
		helper.assertTrue(VeldarAttachments.EDGE.isPersistent() && !VeldarAttachments.EDGE.copyOnDeath(), "the edge is saved, not copied on death");
		helper.assertTrue(VeldarAttachments.LODGE_DEBT.isPersistent() && !VeldarAttachments.LODGE_DEBT.copyOnDeath(), "the debt is saved, not copied on death");
		helper.succeed();
	}
}
