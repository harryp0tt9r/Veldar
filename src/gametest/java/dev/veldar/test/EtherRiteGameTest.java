package dev.veldar.test;

import dev.veldar.sign.Feedback;
import dev.veldar.sign.SignService;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.ToLongFunction;

import com.mojang.serialization.JsonOps;
import com.google.gson.JsonParser;

import net.minecraft.commands.arguments.EntityAnchorArgument.Anchor;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CampfireBlock;
import net.minecraft.world.level.block.CandleBlock;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.LightBlock;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.gametest.v1.GameTest;

import dev.veldar.fx.VeldarSound;
import dev.veldar.fx.Mote;
import dev.veldar.artifact.Artifacts;
import dev.veldar.artifact.Notch;
import dev.veldar.crystal.CrystalKind;
import dev.veldar.data.ManaGrowth;
import dev.veldar.data.VeldarAttachments;
import dev.veldar.item.Svetets;
import dev.veldar.item.VeldarItems;
import dev.veldar.mana.ManaRules;
import dev.veldar.mana.ManaService;
import dev.veldar.net.ManaPayload;
import dev.veldar.rite.EtherRite;
import dev.veldar.rite.EtherRites;
import dev.veldar.rite.LightPillar;
import dev.veldar.rite.RiteService;
import dev.veldar.rite.RiteStructure;
import dev.veldar.text.Cues.Cue;

/**
 * The first Ether rite, «Обряд пробуждения» in the «кострище» (0.2.5, docs/MANA_CORE.md «Обряды Эфира», docs/dev/MANA_ECONOMY.md
 * «Ether rites»): the structure checked part by part against the pattern of the data, the click that starts it (sneaking, an empty
 * main hand, a block that is a rite's centre), the 200 ticks of the hold on a clock the test moves, what breaks it and what does
 * not, what the end gives (the flag, +8 reserve, the Ether untouched, the beacon, the pinned Зарубка on the own masters, the pillar)
 * and what a second time and a second player do. Players are real survival players of the player list on a rig that records the
 * payloads of the Ether; the structure stands in the test area and is taken down after each test.
 */
public class EtherRiteGameTest {
	private static final BlockPos CENTRE = new BlockPos(7, 1, 7);
	private static final BlockPos BASIN_CENTRE = new BlockPos(3, 1, 3);
	private static final int[][] CORNERS = {{2, -2}, {2, 2}, {-2, 2}, {-2, -2}};

	// The structure of the test area and the clocks of a test: set up in the constructor, taken down by close
	private static final class Scene implements AutoCloseable {
		final GameTestHelper helper;
		final ServerLevel level;
		final MinecraftServer server;
		final BlockPos centre;
		long now = 50_000;
		private final boolean fakeClock;
		private final ToLongFunction<MinecraftServer> before;
		private final List<BlockPos> built = new ArrayList<>();
		final List<TestUtil.Connected> players = new ArrayList<>();

		Scene(GameTestHelper helper, boolean build) {
			this(helper, build, true);
		}

		/**
		 * fakeClock: the service counts on `now`, which tick() moves, inside one synchronous step. Without it the scene leaves the
		 * service on the server's own tick counter and its scheduler (a test that runs over many ticks): it holds no global state but
		 * the blocks and its own players, so another test's step cannot clear what it started.
		 */
		Scene(GameTestHelper helper, boolean build, boolean fakeClock) {
			this(helper, build, fakeClock, CENTRE);
		}

		Scene(GameTestHelper helper, boolean build, boolean fakeClock, BlockPos relativeCentre) {
			this.helper = helper;
			this.level = helper.getLevel();
			this.server = level.getServer();
			this.centre = helper.absolutePos(relativeCentre);
			this.fakeClock = fakeClock;
			this.before = fakeClock ? RiteService.setClock(s -> now) : null;
			if (build) build();
		}

		// A lit campfire, four pillars of two cobblestones, a candle on each
		void build() {
			put(centre, Blocks.CAMPFIRE.defaultBlockState());
			for (int[] corner : CORNERS) {
				put(centre.offset(corner[0], 0, corner[1]), Blocks.COBBLESTONE.defaultBlockState());
				put(centre.offset(corner[0], 1, corner[1]), Blocks.COBBLESTONE.defaultBlockState());
				put(centre.offset(corner[0], 2, corner[1]), Blocks.CANDLE.defaultBlockState());
			}
		}

		void put(BlockPos pos, BlockState state) {
			level.setBlockAndUpdate(pos, state);
			if (!built.contains(pos)) built.add(pos);
		}

		BlockPos corner(int i, int up) {
			return centre.offset(CORNERS[i][0], up, CORNERS[i][1]);
		}

		// A survival player of the player list one block south of the campfire, loaded, with an empty hand, sneaking
		TestUtil.Connected player() {
			TestUtil.Connected c = TestUtil.connect(helper);
			ServerPlayer p = c.player();
			p.setGameMode(GameType.SURVIVAL);
			p.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
			p.snapTo(centre.getX() + 0.5, centre.getY(), centre.getZ() + 1.5);
			p.setShiftKeyDown(true);
			players.add(c);
			c.sent();
			return c;
		}

		InteractionResult click(ServerPlayer p) {
			return click(p, centre, InteractionHand.MAIN_HAND);
		}

		InteractionResult click(ServerPlayer p, BlockPos at, InteractionHand hand) {
			BlockHitResult hit = new BlockHitResult(Vec3.atCenterOf(at), Direction.UP, at, false);
			return UseBlockCallback.EVENT.invoker().interact(p, p.level(), hand, hit);
		}

		// The clock moves, then the server's pass looks at the holds
		void tick(long ticks) {
			now += ticks;
			RiteService.pass(server);
		}

		@Override
		public void close() {
			if (fakeClock) LightPillar.clear();
			// A player who leaves is forgotten by the service (ServerPlayerEvents.LEAVE), his hold and his throttle with him
			for (TestUtil.Connected c : players) {
				ServerPlayer p = c.player();
				p.removeAttached(VeldarAttachments.MANA_GROWTH);
				ManaTestUtil.done(p);
				c.leave();
			}
			for (BlockPos pos : built) level.setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState());
			if (fakeClock) RiteService.setClock(before);
		}
	}

	private static List<String> chats(List<Object> sent) {
		return TestUtil.Connected.only(sent, ClientboundSystemChatPacket.class).stream().filter(packet -> !packet.overlay())
			.map(packet -> packet.content().getString()).toList();
	}

	// The mod's own lines: a world change brings vanilla's advancement lines too
	private static List<String> ours(List<Object> sent) {
		return chats(sent).stream().filter(line -> line.startsWith("[Наследие] ")).toList();
	}

	private static List<String> overlays(List<Object> sent) {
		return TestUtil.Connected.only(sent, ClientboundSystemChatPacket.class).stream().filter(ClientboundSystemChatPacket::overlay)
			.map(packet -> packet.content().getString()).toList();
	}

	private static EtherRite awakening(GameTestHelper helper) {
		EtherRite rite = EtherRites.byOrder(1).orElse(null);
		if (rite == null) helper.fail("the awakening rite is not loaded");
		return rite;
	}

	private static boolean done(ServerPlayer p) {
		return VeldarAttachments.growth(p).awakening();
	}

	// ----- The data

	/** The shipped file: +8, 200 ticks, 3 blocks, the four corners at +-2, the campfires, the stone tag, two high, the candles. */
	@GameTest
	public void theRiteDataIsTheShippedOne(GameTestHelper helper) {
		EtherRite rite = awakening(helper);
		helper.assertValueEqual(rite.id(), TestUtil.id("awakening"), Component.literal("the file's id"));
		helper.assertValueEqual(List.of(rite.order(), rite.gain(), rite.holdTicks(), rite.breakDistance()), List.of(1, 8, 200, 3), Component.literal("order, gain, hold, distance"));
		helper.assertValueEqual(rite.pattern().pillarHeight(), 2, Component.literal("pillars two high"));
		helper.assertValueEqual(rite.pattern().field(), 5, Component.literal("a field of 5 by 5"));
		helper.assertValueEqual(rite.pattern().corners().size(), 4, Component.literal("four corners"));
		helper.assertTrue(rite.pattern().lit() && rite.pattern().centre().location().equals(Identifier.withDefaultNamespace("campfires")), "a lit campfire of the vanilla tag");
		helper.assertValueEqual(rite.pattern().pillar().location(), TestUtil.id("rite_pillar"), Component.literal("our stone tag"));
		helper.assertValueEqual(rite.pattern().topper().location(), Identifier.withDefaultNamespace("candles"), Component.literal("the candles of the vanilla tag"));
		helper.assertValueEqual(EtherRites.gain(1), 8, Component.literal("the gain of rite 1"));
		// What a reload reads from the jar's files includes all four rites from the release
		Map<Integer, EtherRite> read = EtherRites.read(helper.getLevel().getServer().getResourceManager());
		helper.assertTrue(read.size() == 4 && read.get(1) != null && read.get(1).equals(rite), "the reload reads the shipped file: " + read);
		helper.assertValueEqual(EtherRites.gain(2), 6, Component.literal("the gain of saturation"));
		helper.assertValueEqual(EtherRites.gain(3), 6, Component.literal("the gain of abyss"));
		helper.assertValueEqual(EtherRites.gain(4), 6, Component.literal("the gain of ascension"));
		// A file with a gain out of range, or without a pattern, is no rite
		Identifier id = TestUtil.id("bad");
		String good = "{\"order\":1,\"gain\":8,\"hold_ticks\":200,\"break_distance\":3,\"pattern\":{\"centre\":\"#minecraft:campfires\",\"lit\":true,"
			+ "\"corners\":[[2,2]],\"pillar\":\"#veldar:rite_pillar\",\"pillar_height\":2,\"topper\":\"#minecraft:candles\"}}";
		helper.assertTrue(EtherRite.fileCodec(id).parse(JsonOps.INSTANCE, JsonParser.parseString(good)).isSuccess(), "the control parses");
		for (String bad : List.of(good.replace("\"gain\":8", "\"gain\":-1"), good.replace("\"order\":1", "\"order\":5"), good.replace("\"hold_ticks\":200", "\"hold_ticks\":0"),
				good.replace("\"corners\":[[2,2]]", "\"corners\":[]"), good.replace("\"corners\":[[2,2]]", "\"corners\":[[2]]"), good.replace("\"pillar_height\":2", "\"pillar_height\":0"),
				good.replace("#veldar:rite_pillar", "veldar:rite_pillar"), "{}")) {
			helper.assertTrue(EtherRite.fileCodec(id).parse(JsonOps.INSTANCE, JsonParser.parseString(bad)).isError(), "refused: " + bad);
		}
		helper.succeed();
	}

	// ----- The structure

	/** A built «кострище» stands; each part that is missing or wrong is named, in the order the plan lists them. */
	@GameTest
	public void theStructureIsCheckedPartByPart(GameTestHelper helper) {
		try (Scene s = new Scene(helper, true)) {
			RitePatternHolder p = new RitePatternHolder(awakening(helper));
			helper.assertTrue(p.check(s) == null, "the built one stands");
			// The soul campfire, any stone of the tag, any colour of candle, lit or not
			s.put(s.centre, Blocks.SOUL_CAMPFIRE.defaultBlockState());
			s.put(s.corner(0, 0), Blocks.MOSSY_STONE_BRICKS.defaultBlockState());
			s.put(s.corner(0, 1), Blocks.CHISELED_STONE_BRICKS.defaultBlockState());
			s.put(s.corner(1, 1), Blocks.CRACKED_STONE_BRICKS.defaultBlockState());
			s.put(s.corner(1, 2), Blocks.DYED_CANDLE.red().defaultBlockState().setValue(CandleBlock.LIT, true));
			s.put(s.corner(2, 2), Blocks.DYED_CANDLE.white().defaultBlockState());
			s.put(s.corner(3, 0), Blocks.MOSSY_COBBLESTONE.defaultBlockState());
			helper.assertTrue(p.check(s) == null, "soul campfire, other stones and candles of other colours are good");
			s.build();

			// The centre
			s.put(s.centre, Blocks.CAMPFIRE.defaultBlockState().setValue(CampfireBlock.LIT, false));
			p.expect(helper, s, RiteStructure.Kind.CENTRE, -1, "an unlit campfire");
			s.put(s.centre, Blocks.SOUL_CAMPFIRE.defaultBlockState().setValue(CampfireBlock.LIT, false));
			p.expect(helper, s, RiteStructure.Kind.CENTRE, -1, "an unlit soul campfire");
			s.put(s.centre, Blocks.AIR.defaultBlockState());
			p.expect(helper, s, RiteStructure.Kind.CENTRE, -1, "no campfire");
			s.put(s.centre, Blocks.FURNACE.defaultBlockState());
			p.expect(helper, s, RiteStructure.Kind.CENTRE, -1, "a furnace is not a fire");
			s.put(s.centre, Blocks.CAMPFIRE.defaultBlockState());

			// Every corner on its own: a pillar one high, of dirt, of a stone outside the tag, with a hole in the middle; no candle, a torch
			for (int i = 0; i < 4; i++) {
				s.put(s.corner(i, 1), Blocks.AIR.defaultBlockState());
				p.expect(helper, s, RiteStructure.Kind.PILLAR, i, "corner " + i + ": a pillar one high");
				s.put(s.corner(i, 1), Blocks.DIRT.defaultBlockState());
				p.expect(helper, s, RiteStructure.Kind.PILLAR, i, "corner " + i + ": a pillar of dirt on top");
				s.put(s.corner(i, 1), Blocks.COBBLESTONE.defaultBlockState());
				s.put(s.corner(i, 0), Blocks.STONE.defaultBlockState());
				p.expect(helper, s, RiteStructure.Kind.PILLAR, i, "corner " + i + ": smooth stone is not of the tag");
				s.put(s.corner(i, 0), Blocks.COBBLESTONE.defaultBlockState());
				s.put(s.corner(i, 2), Blocks.AIR.defaultBlockState());
				p.expect(helper, s, RiteStructure.Kind.TOPPER, i, "corner " + i + ": no candle");
				s.put(s.corner(i, 2), Blocks.TORCH.defaultBlockState());
				p.expect(helper, s, RiteStructure.Kind.TOPPER, i, "corner " + i + ": a torch is no candle");
				s.put(s.corner(i, 2), Blocks.CANDLE.defaultBlockState());
				helper.assertTrue(p.check(s) == null, "corner " + i + " mended: the structure stands");
			}
			// The first part that is wrong is the one named: an unlit fire before a broken pillar, corner 1 before corner 2
			s.put(s.corner(2, 0), Blocks.AIR.defaultBlockState());
			s.put(s.corner(1, 2), Blocks.AIR.defaultBlockState());
			p.expect(helper, s, RiteStructure.Kind.TOPPER, 1, "corner 1 comes before corner 2");
			s.put(s.centre, Blocks.CAMPFIRE.defaultBlockState().setValue(CampfireBlock.LIT, false));
			p.expect(helper, s, RiteStructure.Kind.CENTRE, -1, "the fire comes before every corner");
		}
		helper.succeed();
	}

	// The pattern of the data and how a test looks at a structure through it
	private record RitePatternHolder(EtherRite rite) {
		RiteStructure.Missing check(Scene s) {
			return RiteStructure.check(s.level, s.centre, rite.pattern());
		}

		void expect(GameTestHelper helper, Scene s, RiteStructure.Kind kind, int corner, String what) {
			RiteStructure.Missing missing = check(s);
			helper.assertTrue(missing != null && missing.kind() == kind && missing.corner() == corner, what + ": " + missing);
		}
	}

	// ----- The click

	/** Sneaking with an empty main hand on the campfire starts the hold and eats the click; anything less does nothing. */
	@GameTest
	public void onlyASneakingEmptyHandStartsIt(GameTestHelper helper) {
		try (Scene s = new Scene(helper, true)) {
			TestUtil.Connected c = s.player();
			ServerPlayer p = c.player();

			p.setShiftKeyDown(false);
			helper.assertTrue(s.click(p) == InteractionResult.PASS && !RiteService.holding(p), "standing: the click passes, nothing starts");
			p.setShiftKeyDown(true);
			p.setItemSlot(net.minecraft.world.entity.EquipmentSlot.MAINHAND, new ItemStack(Items.STICK));
			helper.assertTrue(s.click(p) == InteractionResult.PASS && !RiteService.holding(p), "an item in the hand: nothing");
			p.setItemSlot(net.minecraft.world.entity.EquipmentSlot.MAINHAND, ItemStack.EMPTY);
			helper.assertTrue(s.click(p, s.centre, InteractionHand.OFF_HAND) == InteractionResult.PASS && !RiteService.holding(p), "the off hand: nothing");
			helper.assertTrue(s.click(p, s.corner(0, 0), InteractionHand.MAIN_HAND) == InteractionResult.PASS && !RiteService.holding(p), "a pillar is no centre");
			p.setGameMode(GameType.SPECTATOR);
			helper.assertTrue(s.click(p) == InteractionResult.PASS && !RiteService.holding(p), "a spectator: nothing");
			p.setGameMode(GameType.SURVIVAL);
			helper.assertTrue(chats(c.sent()).isEmpty(), "and no line for any of them");
			helper.assertTrue(CueLog.heard(p).isEmpty(), "and no cue for any of them");

			helper.assertTrue(s.click(p) == InteractionResult.SUCCESS, "sneaking, empty hand, the campfire: the click is eaten");
			helper.assertTrue(RiteService.holding(p), "the hold has begun");
			List<Object> started = c.sent();
			helper.assertTrue(chats(started).isEmpty(), "no start line");
			helper.assertTrue(TestUtil.Connected.only(started, ClientboundSoundPacket.class).stream()
				.anyMatch(packet -> packet.getSound().value().location().equals(VeldarSound.RITE_START.id())), "the chime is the start");
			helper.assertFalse(done(p), "nothing is given yet");
			helper.assertValueEqual(ManaRules.reserve(p), 10, Component.literal("the reserve is the birth reserve"));
		}
		helper.succeed();
	}

	/** Creative may do the rite (a builder trying it out); a spectator cannot click. */
	@GameTest
	public void creativeMayDoIt(GameTestHelper helper) {
		try (Scene s = new Scene(helper, true); ManaTestUtil.Rig rig = new ManaTestUtil.Rig()) {
			TestUtil.Connected c = s.player();
			ServerPlayer p = c.player();
			p.setGameMode(GameType.CREATIVE);
			helper.assertTrue(s.click(p) == InteractionResult.SUCCESS && RiteService.holding(p), "creative starts it");
			s.tick(200);
			helper.assertTrue(done(p), "and it is done");
		}
		helper.succeed();
	}

	// ----- The refusals

	/** A wrong structure marks the missing part and corner at most once in two seconds. */
	@GameTest
	public void aWrongStructureShowsThePlanAndNamesTheFirstMissingPart(GameTestHelper helper) {
		try (Scene s = new Scene(helper, true); SignTestUtil.Rig signs = new SignTestUtil.Rig(server -> s.now)) {
			TestUtil.Connected c = s.player();
			ServerPlayer p = c.player();
			s.put(s.corner(1, 2), Blocks.AIR.defaultBlockState());
			helper.assertTrue(s.click(p) == InteractionResult.SUCCESS, "the click is eaten");
			helper.assertFalse(RiteService.holding(p), "no hold");
			helper.assertValueEqual(signs.sign(p, Feedback.RITE_TOPPER.id).number(), 2, Component.literal("the second candle"));
			signs.clear();
			helper.assertTrue(s.click(p) == InteractionResult.SUCCESS && signs.to(p).isEmpty(), "holding does not repeat the sign");
			s.now += 39;
			s.click(p);
			helper.assertTrue(signs.to(p).isEmpty(), "not at 39 ticks");
			s.now += 1;
			s.click(p);
			helper.assertValueEqual(signs.sign(p, Feedback.RITE_TOPPER.id).number(), 2, Component.literal("again at 40 ticks"));
			s.put(s.corner(1, 2), Blocks.CANDLE.defaultBlockState());
			s.put(s.corner(3, 1), Blocks.AIR.defaultBlockState());
			s.now += 40;
			s.click(p);
			helper.assertValueEqual(signs.sign(p, Feedback.RITE_PILLAR.id).number(), 4, Component.literal("the fourth pillar"));
			s.put(s.corner(3, 1), Blocks.COBBLESTONE.defaultBlockState());
			s.put(s.centre, Blocks.CAMPFIRE.defaultBlockState().setValue(CampfireBlock.LIT, false));
			s.now += 40;
			s.click(p);
			helper.assertTrue(signs.sign(p, Feedback.RITE_CENTRE.id) != null, "the centre fire");
			helper.assertTrue(TestUtil.Connected.only(c.sent(), ClientboundSystemChatPacket.class).isEmpty(), "no structure messages");
		}
		helper.succeed();
	}

	// ----- The hold and what it gives

	/**
	 * 200 ticks of the hold, the first 199 give nothing; the 200th sets the flag, the reserve goes from 10 to 18, the Ether stays
	 * what it was (the new depth is empty), the client is told the new reserve, the completion sign says 18, the countdown comes
	 * every second on the sign, a light pillar and a sound mark it.
	 */
	@GameTest
	public void twoHundredTicksGiveEightAndLeaveTheEtherAlone(GameTestHelper helper) {
		try (Scene s = new Scene(helper, true); ManaTestUtil.Rig rig = new ManaTestUtil.Rig(); SignTestUtil.Rig signs = new SignTestUtil.Rig(server -> s.now)) {
			TestUtil.Connected c = s.player();
			ServerPlayer p = c.player();
			ManaService.set(p, 500);
			s.click(p);
			c.sent();
			rig.clear();
			s.tick(199);
			helper.assertTrue(RiteService.holding(p) && !done(p), "199 ticks: still holding, nothing given");
			helper.assertValueEqual(ManaRules.reserve(p), 10, Component.literal("the reserve is the same"));
			helper.assertTrue(overlays(c.sent()).isEmpty(), "no action bar");
			helper.assertValueEqual(signs.sign(p, Feedback.RITE.id).number(), 1, Component.literal("one second left"));
			helper.assertValueEqual(rig.payloads().size(), 0, Component.literal("no payload yet"));

			s.tick(1);
			helper.assertFalse(RiteService.holding(p), "the hold is over");
			helper.assertTrue(done(p), "the flag is set");
			helper.assertValueEqual(ManaRules.reserve(p), 18, Component.literal("10 + 8"));
			helper.assertValueEqual(ManaRules.growth(p), 8, Component.literal("the growth is the rite's 8"));
			helper.assertValueEqual(ManaService.centi(p), 500, Component.literal("the Ether is what it was: the new depth is empty"));
			ManaPayload told = rig.payloads().getLast();
			helper.assertTrue(told.centi() == 500 && told.maxCenti() == 1800 && !told.spent(), "the client is told the new reserve and the same Ether: " + told);
			List<Object> sent = c.sent();
			helper.assertTrue(chats(sent).isEmpty() && overlays(sent).isEmpty(), "no text when done");
			helper.assertTrue(signs.sign(p, Feedback.RITE.id) == null, "the countdown ends");
			helper.assertValueEqual(signs.sign(p, Feedback.DONE.id).number(), 18, Component.literal("the new reserve"));
			helper.assertTrue(CueLog.heard(p).isEmpty(), "and no cue");
			helper.assertValueEqual(LightPillar.activeAt(s.level, Vec3.atBottomCenterOf(s.centre)), 1L, Component.literal("a light pillar is lit"));
			helper.assertTrue(TestUtil.Connected.only(sent, ClientboundSoundPacket.class).stream()
				.anyMatch(packet -> packet.getSound().value().location().equals(VeldarSound.RITE_FINISH.id())), "and a sound");
			// It does not count again after the hold
			s.tick(60);
			helper.assertValueEqual(ManaRules.reserve(p), 18, Component.literal("nothing more came"));
			helper.assertTrue(VeldarAttachments.MANA_GROWTH.isPersistent() && VeldarAttachments.MANA_GROWTH.copyOnDeath(), "saved and copied on death");
		}
		helper.succeed();
	}

	/** The Зарубка «Пробуждение: день N» is pinned on every master the player owns and carries, and on no one else's. */
	@GameTest
	public void theNotchGoesOnTheOwnMastersOnly(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (Scene s = new Scene(helper, true); ManaTestUtil.Rig rig = new ManaTestUtil.Rig()) {
				TestUtil.Connected c = s.player();
				ServerPlayer p = c.player();
				ItemStack held = TestUtil.master(helper, "great_serpent", p.nameAndId(), 1);
				ItemStack packed = TestUtil.master(helper, "dry_wind", p.nameAndId(), 1);
				ItemStack another = TestUtil.master(helper, "starfall", TestUtil.player(), 1);
				ItemStack plain = new ItemStack(Items.DIAMOND_SWORD);
				// Not in the selected hotbar slot: the hand must be empty for the click
				p.getInventory().setItem(5, held);
				p.getInventory().setItem(17, packed);
				p.getInventory().setItem(18, another);
				p.getInventory().setItem(19, plain);
				int notches = Artifacts.notches(held).size();
				s.click(p);
				s.tick(200);
				int day = Notch.day(s.server) + 1;
				for (ItemStack mine : List.of(held, packed)) {
					helper.assertValueEqual(Artifacts.notches(mine).size(), notches + 1, Component.literal("one notch more on " + mine.getItem()));
					Notch notch = Artifacts.notches(mine).entries().getLast();
					helper.assertTrue(notch.pinned() && notch.kind().equals(Notch.AWAKENING), "pinned, of the kind: " + notch);
					helper.assertValueEqual(notch.text().getString(), "Пробуждение: день " + day, Component.literal("its text"));
					helper.assertValueEqual(notch.who().orElse(null), p.getUUID(), Component.literal("the player it is about"));
				}
				helper.assertValueEqual(Artifacts.notches(another).size(), 1, Component.literal("another's master: only its own «Вручена»"));
				helper.assertTrue(Artifacts.notches(plain).isEmpty(), "a plain sword has none");
				helper.assertTrue(done(p), "the rite counted for the player with masters as for any");
			}
		}, "great_serpent", "dry_wind", "starfall");
		helper.succeed();
	}

	/** A player with no master item at all does the rite as well: «Эфир у всех». */
	@GameTest
	public void noMasterItemIsNeeded(GameTestHelper helper) {
		try (Scene s = new Scene(helper, true); ManaTestUtil.Rig rig = new ManaTestUtil.Rig()) {
			TestUtil.Connected c = s.player();
			ServerPlayer p = c.player();
			s.click(p);
			s.tick(200);
			helper.assertValueEqual(ManaRules.reserve(p), 18, Component.literal("18 with nothing in the pack"));
		}
		helper.succeed();
	}

	/** The second time is refused with the REFUSE cue, and adds nothing; the cue is not spammed. */
	@GameTest
	public void aSecondTimeIsRefused(GameTestHelper helper) {
		try (Scene s = new Scene(helper, true); ManaTestUtil.Rig rig = new ManaTestUtil.Rig()) {
			TestUtil.Connected c = s.player();
			ServerPlayer p = c.player();
			s.click(p);
			s.tick(200);
			c.sent();
			s.now += 100;
			CueLog.heard(p);
			helper.assertTrue(s.click(p) == InteractionResult.SUCCESS, "the click is eaten");
			helper.assertValueEqual(chats(c.sent()), List.of(), Component.literal("no line"));
			helper.assertValueEqual(CueLog.heard(p), List.of(Cue.REFUSE), Component.literal("the refusal sounds"));
			helper.assertFalse(RiteService.holding(p), "no hold");
			s.click(p);
			helper.assertTrue(CueLog.heard(p).isEmpty(), "not twice in a row");
			s.now += 40;
			s.click(p);
			s.tick(300);
			helper.assertValueEqual(ManaRules.reserve(p), 18, Component.literal("still 18"));
			helper.assertValueEqual(LightPillar.activeAt(s.level, Vec3.atBottomCenterOf(s.centre)), 1L, Component.literal("one pillar only"));
		}
		helper.succeed();
	}

	/** While he holds, the same player clicking again is told so, and the clock of the first hold is not restarted. */
	@GameTest
	public void aHolderIsToldHeAlreadyHolds(GameTestHelper helper) {
		try (Scene s = new Scene(helper, true); ManaTestUtil.Rig rig = new ManaTestUtil.Rig()) {
			TestUtil.Connected c = s.player();
			ServerPlayer p = c.player();
			s.click(p);
			s.tick(100);
			c.sent();
			CueLog.heard(p);
			s.click(p);
			helper.assertValueEqual(chats(c.sent()), List.of(), Component.literal("no line"));
			helper.assertValueEqual(CueLog.heard(p), List.of(Cue.REFUSE), Component.literal("the refusal sounds"));
			helper.assertValueEqual(RiteService.held(p), 100L, Component.literal("the hold is not restarted"));
			s.tick(100);
			helper.assertTrue(done(p), "it ends at 200 from the first click");
		}
		helper.succeed();
	}

	// ----- What breaks it

	/**
	 * A move of more than three blocks from where he began, damage, a broken structure, a logout and a death end the hold: nothing
	 * is given and nothing spent. Two blocks, a sneak off and a distant block placed do not.
	 */
	@GameTest
	public void theHoldBreaks(GameTestHelper helper) {
		try (Scene s = new Scene(helper, true); ManaTestUtil.Rig rig = new ManaTestUtil.Rig()) {
			// Moving: 2 blocks is fine, 3.5 is not
			TestUtil.Connected c = s.player();
			ServerPlayer p = c.player();
			ManaService.set(p, 700);
			s.click(p);
			c.sent();
			CueLog.heard(p);
			p.snapTo(p.getX() + 2.0, p.getY(), p.getZ());
			p.setShiftKeyDown(false);
			s.tick(20);
			helper.assertTrue(RiteService.holding(p), "two blocks away, standing up: still holding");
			p.snapTo(p.getX() + 1.5, p.getY(), p.getZ());
			s.tick(1);
			helper.assertFalse(RiteService.holding(p), "3.5 blocks from the start: broken");
			helper.assertValueEqual(chats(c.sent()), List.of(), Component.literal("no line"));
			helper.assertValueEqual(CueLog.heard(p), List.of(Cue.INTERRUPT), Component.literal("the break sounds"));
			s.tick(300);
			helper.assertTrue(!done(p) && ManaService.centi(p) == 700 && ManaRules.reserve(p) == 10, "nothing given, nothing spent");
			helper.assertValueEqual(LightPillar.activeAt(s.level, Vec3.atBottomCenterOf(s.centre)), 0L, Component.literal("no pillar"));

			// Exactly three blocks is within reach
			p.snapTo(s.centre.getX() + 0.5, s.centre.getY(), s.centre.getZ() + 1.5);
			p.setShiftKeyDown(true);
			s.click(p);
			p.snapTo(p.getX() + 3.0, p.getY(), p.getZ());
			s.tick(1);
			helper.assertTrue(RiteService.holding(p), "three blocks exactly: within the reach");
			RiteService.forget(p.getUUID());

			// Damage
			p.snapTo(s.centre.getX() + 0.5, s.centre.getY(), s.centre.getZ() + 1.5);
			s.click(p);
			c.sent();
			CueLog.heard(p);
			p.damageCooldownTime = 0;
			p.hurtServer(s.level, s.level.damageSources().generic(), 2.0F);
			helper.assertFalse(RiteService.holding(p), "damage ends the hold");
			helper.assertValueEqual(CueLog.heard(p), List.of(Cue.INTERRUPT), Component.literal("a hurt hold breaks with the cue"));
			s.tick(300);
			helper.assertFalse(done(p), "and nothing is given");

			// A hit that a shield took whole reaches the event with damageTaken 0 and blocked set (Fabric fires AFTER_DAMAGE at the tail of
			// LivingEntity.hurtServer with the amount left after the block; hurtServer(..., 0.0F) itself never gets there, Player.hurtServer
			// returns before). The event is fired by hand with what a blocked hit carries, and with what a hit that got through carries
			p.setHealth(20.0F);
			p.snapTo(s.centre.getX() + 0.5, s.centre.getY(), s.centre.getZ() + 1.5);
			s.click(p);
			c.sent();
			ServerLivingEntityEvents.AFTER_DAMAGE.invoker().afterDamage(p, s.level.damageSources().generic(), 4.0F, 0.0F, true);
			helper.assertTrue(RiteService.holding(p), "a hit that the shield took whole does not break it");
			helper.assertTrue(chats(c.sent()).isEmpty() && CueLog.heard(p).isEmpty(), "and says nothing");
			ServerLivingEntityEvents.AFTER_DAMAGE.invoker().afterDamage(p, s.level.damageSources().generic(), 4.0F, 3.0F, false);
			helper.assertFalse(RiteService.holding(p), "a hit that got through does");

			// The structure, looked at once a second: a candle taken at 10 ticks is noticed by the look at 20
			s.click(p);
			c.sent();
			CueLog.heard(p);
			s.put(s.corner(2, 2), Blocks.AIR.defaultBlockState());
			s.tick(19);
			helper.assertTrue(RiteService.holding(p), "the look is once a second: not yet at 19");
			s.tick(1);
			helper.assertFalse(RiteService.holding(p), "at 20 the missing candle is seen");
			helper.assertValueEqual(CueLog.heard(p), List.of(Cue.INTERRUPT), Component.literal("a broken structure ends it with the cue"));
			s.put(s.corner(2, 2), Blocks.CANDLE.defaultBlockState());
			s.tick(300);
			helper.assertFalse(done(p), "and nothing is given");

			// A campfire put out ends it too
			s.click(p);
			s.put(s.centre, Blocks.CAMPFIRE.defaultBlockState().setValue(CampfireBlock.LIT, false));
			s.tick(20);
			helper.assertFalse(RiteService.holding(p), "an unlit campfire");
			s.put(s.centre, Blocks.CAMPFIRE.defaultBlockState());
		}
		helper.succeed();
	}

	/** A logout or a death forgets the hold with no line; the next time he starts afresh. */
	@GameTest
	public void logoutAndDeathEndTheHoldQuietly(GameTestHelper helper) {
		try (Scene s = new Scene(helper, true); ManaTestUtil.Rig rig = new ManaTestUtil.Rig()) {
			TestUtil.Connected leaving = s.player();
			ServerPlayer gone = leaving.player();
			s.click(gone);
			helper.assertTrue(RiteService.holding(gone), "holding");
			leaving.leave();
			helper.assertFalse(RiteService.holding(gone), "the logout ended it");
			s.players.remove(leaving);
			s.tick(300);
			helper.assertFalse(done(gone), "nothing was given to a player who left");

			TestUtil.Connected dying = s.player();
			ServerPlayer dead = dying.player();
			s.click(dead);
			dying.sent();
			CueLog.heard(dead);
			dead.setHealth(0.0F);
			dead.kill(s.level);
			s.tick(1);
			helper.assertFalse(RiteService.holding(dead), "death ended it");
			s.tick(300);
			helper.assertFalse(done(dead), "nothing given to the dead");
			helper.assertTrue(CueLog.heard(dead).isEmpty(), "no cue for one who is gone");
		}
		helper.succeed();
	}

	/**
	 * A change of world and a switch to spectator end the hold with the INTERRUPT cue. In the Nether at the same x and z the
	 * player is within the reach of where he began and the campfire's place holds a block of the other world's, so it is this check
	 * that ends it, before the move and before the look at the structure.
	 */
	@GameTest
	public void aChangeOfWorldOrOfModeBreaksIt(GameTestHelper helper) {
		try (Scene s = new Scene(helper, true); ManaTestUtil.Rig rig = new ManaTestUtil.Rig()) {
			TestUtil.Connected c = s.player();
			ServerPlayer p = c.player();
			ServerLevel nether = s.server.getLevel(Level.NETHER);
			helper.assertTrue(nether != null, "the test world has a Nether");

			helper.assertTrue(s.click(p) == InteractionResult.SUCCESS && RiteService.holding(p), "holding");
			c.sent();
			CueLog.heard(p);
			Vec3 at = p.position();
			p.teleportTo(nether, at.x, at.y, at.z, Set.of(), p.getYRot(), p.getXRot(), true);
			try {
				helper.assertTrue(p.level() == nether, "now in the Nether");
				s.tick(1);
				helper.assertFalse(RiteService.holding(p), "the hold is over");
				helper.assertValueEqual(ours(c.sent()), List.of(), Component.literal("with no line"));
			helper.assertValueEqual(CueLog.heard(p), List.of(Cue.INTERRUPT), Component.literal("with the cue"));
			} finally {
				p.teleportTo(s.level, at.x, at.y, at.z, Set.of(), p.getYRot(), p.getXRot(), true);
			}
			helper.assertTrue(p.level() == s.level, "back");
			s.tick(300);
			helper.assertFalse(done(p), "nothing was given");

			// A spectator holds nothing
			p.setShiftKeyDown(true);
			helper.assertTrue(s.click(p) == InteractionResult.SUCCESS && RiteService.holding(p), "holding again");
			c.sent();
			CueLog.heard(p);
			p.setGameMode(GameType.SPECTATOR);
			s.tick(1);
			helper.assertFalse(RiteService.holding(p), "a spectator's hold is over");
			helper.assertValueEqual(CueLog.heard(p), List.of(Cue.INTERRUPT), Component.literal("with the same cue"));
			p.setGameMode(GameType.SURVIVAL);
			s.tick(300);
			helper.assertFalse(done(p), "and nothing was given");
		}
		helper.succeed();
	}

	/**
	 * «Присесть внутри строения» (docs/MANA_CORE.md): the click of a player whose block lies outside the 5 by 5 field of the pillars is
	 * eaten with a line and starts nothing; from the edge of the field it starts. A wrong structure shows its plan to him all the same.
	 */
	@GameTest
	public void theRiteStartsFromInsideTheStructureOnly(GameTestHelper helper) {
		try (Scene s = new Scene(helper, true)) {
			TestUtil.Connected c = s.player();
			ServerPlayer p = c.player();
			for (int[] away : new int[][] {{3, 0}, {-3, 0}, {0, 3}, {0, -3}, {3, 3}, {-3, -3}}) {
				p.snapTo(s.centre.getX() + 0.5 + away[0], s.centre.getY(), s.centre.getZ() + 0.5 + away[1]);
				s.now += RiteService.LINE_WINDOW;
				String where = "at " + away[0] + ", " + away[1];
				helper.assertTrue(s.click(p) == InteractionResult.SUCCESS, where + ": the click is eaten");
				helper.assertFalse(RiteService.holding(p), where + ": no hold");
				helper.assertValueEqual(chats(c.sent()), List.of(), Component.literal(where + ": no line"));
				helper.assertValueEqual(CueLog.heard(p), List.of(Cue.REFUSE), Component.literal(where + ": the refusal sounds"));
			}
			// A wrong structure shows its plan, from outside as from inside
			s.put(s.corner(1, 2), Blocks.AIR.defaultBlockState());
			s.now += RiteService.LINE_WINDOW;
			s.click(p);
			helper.assertTrue(chats(c.sent()).isEmpty() && SignService.has(p, Feedback.RITE_TOPPER.id), "the missing candle sign");
			helper.assertTrue(CueLog.heard(p).isEmpty(), "no cue with the plan");
			s.put(s.corner(1, 2), Blocks.CANDLE.defaultBlockState());
			// The edge of the field is inside: two blocks from the campfire along an axis, and the far corner column
			for (int[] edge : new int[][] {{2, 0}, {-2, 1}, {0, 2}, {1, -2}, {2, 2}}) {
				p.snapTo(s.centre.getX() + 0.5 + edge[0], s.centre.getY(), s.centre.getZ() + 0.5 + edge[1]);
				RiteService.forget(p.getUUID());
				String where = "at " + edge[0] + ", " + edge[1];
				helper.assertTrue(s.click(p) == InteractionResult.SUCCESS && RiteService.holding(p), where + ": inside, it starts");
			}
		}
		helper.succeed();
	}

	/**
	 * The hold on the real clock and the real scheduler, as in the game: no test clock, nothing driven by hand. The click comes after ten
	 * ticks (the other tests of this class move a clock of their own, each inside one step). The scheduler ends the rite on the tick the
	 * count reaches 200 (it runs the pass every tick), the flag is set and the beacon sounds; the light pillar burns for about three seconds
	 * and goes out (its own task): the particles the player is sent start with the end of the rite and stop 60 ticks later.
	 * <p>
	 * It runs in a batch of its own (the environment veldar-test:real_clock is the default one under another name, and a batch is a
	 * group of tests that run together, the batches one after another): the other tests of this class step the rite service and the
	 * pillars on a clock of their own and would finish or clear what this one has running.
	 */
	@GameTest(maxTicks = 330, environment = "veldar-test:real_clock")
	public void theRiteRunsOnTheRealScheduler(GameTestHelper helper) {
		Scene s = new Scene(helper, true, false);
		TestUtil.Connected c = s.player();
		ServerPlayer p = c.player();
		long[] lastHeld = {-1};
		boolean[] gone = {false};
		long[] firstParticle = {-1};
		long[] lastParticle = {-1};
		int[] particles = {0};
		double[] top = {-1000.0};
		int[] beacons = {0};
		helper.onEachTick(() -> {
			long count = RiteService.held(p);
			if (count >= 0 && !gone[0]) lastHeld[0] = count;
			else if (lastHeld[0] >= 0) gone[0] = true;
			List<Object> sent = c.sent();
			if (TestUtil.Connected.only(sent, ClientboundSoundPacket.class).stream()
				.anyMatch(packet -> packet.getSound().value().location().equals(VeldarSound.RITE_FINISH.id()))) beacons[0]++;
			for (ClientboundLevelParticlesPacket packet : TestUtil.Connected.only(sent, ClientboundLevelParticlesPacket.class)) {
				// The pillar's own: dust of the crystals' colours and white sparks over the campfire (other tests' particles may reach the player)
				boolean ours = packet.particle() instanceof Mote mote && mote.shape() == Mote.Shape.FACET || packet.particle().equals(Mote.GLINT);
				if (!ours || Math.hypot(packet.x() - (s.centre.getX() + 0.5), packet.z() - (s.centre.getZ() + 0.5)) >= 1.0) continue;
				particles[0]++;
				if (firstParticle[0] < 0) firstParticle[0] = helper.getTick();
				lastParticle[0] = helper.getTick();
				top[0] = Math.max(top[0], packet.y());
			}
		});
		helper.runAfterDelay(10, () -> {
			try {
				helper.assertTrue(s.click(p) == InteractionResult.SUCCESS && RiteService.holding(p), "the click starts the hold");
			} catch (RuntimeException | Error e) {
				s.close();
				throw e;
			}
		});
		helper.runAfterDelay(300, () -> {
			try {
				helper.assertTrue(done(p), "the flag is set by the scheduler alone");
				helper.assertValueEqual(ManaRules.reserve(p), 18, Component.literal("10 + 8"));
				helper.assertTrue(beacons[0] >= 1, "the beacon sounded at the end of the rite");
				helper.assertTrue(lastHeld[0] >= 199 && lastHeld[0] <= 200, "it ended on the tick the count reached 200, not on a slower round: " + lastHeld[0]);
				helper.assertTrue(particles[0] >= 100 && top[0] > s.centre.getY() + 20.0, "the pillar burned and climbed: " + particles[0] + " particles up to " + top[0]);
				long burned = lastParticle[0] - firstParticle[0];
				helper.assertTrue(burned >= 50 && burned <= 64, "for about three seconds: " + burned + " ticks");
				helper.assertTrue(lastParticle[0] <= 290, "and it is out well before the end: last particle at " + lastParticle[0]);
			} finally {
				s.close();
			}
			helper.succeed();
		});
	}

	// ----- A built structure serves everyone

	/** A second player at the same «кострище» gets his own +8 once; the first is still refused. */
	@GameTest
	public void aSecondPlayerGetsHisOwnEight(GameTestHelper helper) {
		try (Scene s = new Scene(helper, true); ManaTestUtil.Rig rig = new ManaTestUtil.Rig()) {
			TestUtil.Connected a = s.player();
			TestUtil.Connected b = s.player();
			s.click(a.player());
			s.tick(200);
			helper.assertTrue(done(a.player()) && !done(b.player()), "the first is done, the second is not");
			helper.assertValueEqual(ManaRules.reserve(b.player()), 10, Component.literal("the second has his own reserve"));
			helper.assertTrue(s.click(b.player()) == InteractionResult.SUCCESS && RiteService.holding(b.player()), "the second starts at the same campfire");
			s.tick(200);
			helper.assertTrue(done(b.player()), "and finishes");
			helper.assertTrue(ManaRules.reserve(a.player()) == 18 && ManaRules.reserve(b.player()) == 18, "18 each, not 26");
			b.sent();
			CueLog.heard(b.player());
			s.click(b.player());
			helper.assertValueEqual(chats(b.sent()), List.of(), Component.literal("no line"));
			helper.assertValueEqual(CueLog.heard(b.player()), List.of(Cue.REFUSE), Component.literal("and refused the second time"));
		}
		helper.succeed();
	}

	/** Two players hold at once, each on his own count. */
	@GameTest
	public void twoHoldAtOnce(GameTestHelper helper) {
		try (Scene s = new Scene(helper, true); ManaTestUtil.Rig rig = new ManaTestUtil.Rig()) {
			TestUtil.Connected a = s.player();
			TestUtil.Connected b = s.player();
			s.click(a.player());
			s.tick(100);
			s.click(b.player());
			s.tick(100);
			helper.assertTrue(done(a.player()) && !done(b.player()) && RiteService.holding(b.player()), "the first is through at 200, the second halfway");
			s.tick(100);
			helper.assertTrue(done(b.player()), "the second at his own 200");
		}
		helper.succeed();
	}

	// ----- The light pillar

	/** About three seconds of dust in the five crystal colours and white sparks, then nothing; heard and seen by those near. */
	@GameTest
	public void theLightPillarBurnsThreeSecondsInFiveColours(GameTestHelper helper) {
		try (Scene s = new Scene(helper, false)) {
			TestUtil.Connected c = s.player();
			long[] clock = {1000};
			ToLongFunction<MinecraftServer> before = LightPillar.setClock(server -> clock[0]);
			try {
				c.sent();
				LightPillar.start(s.level, Vec3.atBottomCenterOf(s.centre));
				List<ClientboundLevelParticlesPacket> all = new ArrayList<>();
				for (int age = 0; age <= 62; age += 2) {
					clock[0] = 1000 + age;
					LightPillar.pass(s.server);
					all.addAll(TestUtil.Connected.only(c.sent(), ClientboundLevelParticlesPacket.class));
				}
				List<Integer> colours = all.stream().filter(packet -> packet.particle() instanceof Mote mote && mote.shape() == Mote.Shape.FACET).map(packet -> ((Mote) packet.particle()).rgb()).distinct().sorted().toList();
				helper.assertValueEqual(colours, java.util.Arrays.stream(LightPillar.COLORS).boxed().sorted().toList(), Component.literal("the five colours of the crystals"));
				helper.assertTrue(all.stream().anyMatch(packet -> packet.particle().equals(Mote.GLINT)), "white sparks");
				double top = all.stream().mapToDouble(ClientboundLevelParticlesPacket::y).max().orElse(0.0);
				double bottom = all.stream().mapToDouble(ClientboundLevelParticlesPacket::y).min().orElse(0.0);
				helper.assertTrue(bottom < s.centre.getY() + 1.0 && top > s.centre.getY() + 20.0, "it climbs from the fire to a column: " + bottom + " to " + top);
				helper.assertValueEqual(LightPillar.activeAt(s.level, Vec3.atBottomCenterOf(s.centre)), 0L, Component.literal("and is out after three seconds"));
				helper.assertTrue(all.stream().allMatch(packet -> Math.hypot(packet.x() - (s.centre.getX() + 0.5), packet.z() - (s.centre.getZ() + 0.5)) < 1.0), "over the centre of the campfire");
			} finally {
				LightPillar.setClock(before);
			}
		}
		helper.succeed();
	}

	/** Several rites in the data: the click takes the first one the player has not done among those whose centre it hit. */
	@GameTest
	public void theClickPicksTheNextRiteOfTheBlock(GameTestHelper helper) {
		Map<Integer, EtherRite> shipped = Map.copyOf(EtherRites.all());
		try (Scene s = new Scene(helper, true); ManaTestUtil.Rig rig = new ManaTestUtil.Rig()) {
			EtherRite one = awakening(helper);
			// A rite 2 on the same centre block, a gain of 6 and a hold of 10 ticks, whose pattern is the first corner of the same structure
			EtherRite two = new EtherRite(TestUtil.id("saturation"), 2, 6, 10, 3, new dev.veldar.rite.RitePattern(one.pattern().centre(), true, one.pattern().corners().subList(0, 1),
				one.pattern().pillar(), one.pattern().pillarHeight(), one.pattern().topper()));
			EtherRites.publish(Map.of(1, one, 2, two));
			try {
				TestUtil.Connected c = s.player();
				ServerPlayer p = c.player();
				// Rite 2 is not offered before rite 1: the click is for rite 1
				s.click(p);
				s.tick(200);
				helper.assertTrue(VeldarAttachments.growth(p).awakening() && !VeldarAttachments.growth(p).saturation(), "rite 1 first");
				helper.assertValueEqual(ManaRules.reserve(p), 18, Component.literal("10 + 8"));
				s.now += 100;
				s.click(p);
				s.tick(10);
				helper.assertTrue(VeldarAttachments.growth(p).saturation(), "then rite 2 at the same campfire");
				helper.assertValueEqual(ManaRules.reserve(p), 24, Component.literal("10 + 8 + 6"));
			} finally {
				EtherRites.publish(shipped);
			}
		}
		helper.succeed();
	}

	/** The rite service refuses a rite out of order or a second time when asked directly, whatever called it. */
	@GameTest
	public void completeRefusesOutOfOrderAndTwice(GameTestHelper helper) {
		Map<Integer, EtherRite> shipped = Map.copyOf(EtherRites.all());
		try (Scene s = new Scene(helper, true); ManaTestUtil.Rig rig = new ManaTestUtil.Rig()) {
			EtherRite one = awakening(helper);
			EtherRite two = new EtherRite(TestUtil.id("saturation"), 2, 6, 10, 3, one.pattern());
			EtherRites.publish(Map.of(1, one, 2, two));
			try {
				ServerPlayer p = s.player().player();
				helper.assertFalse(RiteService.complete(p, two, s.centre), "rite 2 before rite 1");
				helper.assertTrue(ManaRules.reserve(p) == 10 && !VeldarAttachments.growth(p).saturation(), "nothing happened");
				helper.assertTrue(RiteService.complete(p, one, s.centre), "rite 1");
				helper.assertFalse(RiteService.complete(p, one, s.centre), "rite 1 again");
				helper.assertValueEqual(ManaRules.reserve(p), 18, Component.literal("8 once"));
				helper.assertTrue(RiteService.complete(p, two, s.centre), "now rite 2");
				helper.assertValueEqual(ManaRules.reserve(p), 24, Component.literal("and 6"));
			} finally {
				EtherRites.publish(shipped);
			}
		}
		helper.succeed();
	}
	@GameTest(skyAccess = true)
	public void saturationChecksWaterAndTheWholeWell(GameTestHelper helper) {
		try (Scene s = new Scene(helper, false, true, BASIN_CENTRE)) {
			buildWell(s);
			EtherRite rite = EtherRites.byOrder(2).orElseThrow();
			var pattern = rite.pattern();
			var missing = RiteStructure.check(s.level, s.centre, pattern);
			helper.assertTrue(missing == null, "complete well: " + missing + " (centre " + s.level.getBlockState(s.centre) + ")");
			s.put(s.centre, Blocks.WATER.defaultBlockState().setValue(LiquidBlock.LEVEL, 1));
			helper.assertTrue(RiteStructure.check(s.level, s.centre, pattern).kind() == RiteStructure.Kind.CENTRE, "flowing water");
			s.put(s.centre, Blocks.WATER.defaultBlockState());
			s.put(s.centre.above(3), Blocks.STONE.defaultBlockState());
			helper.assertTrue(RiteStructure.check(s.level, s.centre, pattern).kind() == RiteStructure.Kind.SKY, "roof");
			s.put(s.centre.above(3), Blocks.AIR.defaultBlockState());
			s.put(s.centre.north(), Blocks.STONE.defaultBlockState());
			helper.assertTrue(RiteStructure.check(s.level, s.centre, pattern).kind() == RiteStructure.Kind.RING, "wrong brick");
			s.put(s.centre.north(), Blocks.STONE_BRICKS.defaultBlockState());
			BlockPos top = s.centre.offset(1, 1, 1);
			s.put(top, Blocks.AIR.defaultBlockState());
			helper.assertTrue(RiteStructure.check(s.level, s.centre, pattern).kind() == RiteStructure.Kind.RING_TOP, "missing Svetets");
			s.put(top, Blocks.LANTERN.defaultBlockState());
			helper.assertTrue(RiteStructure.check(s.level, s.centre, pattern).kind() == RiteStructure.Kind.RING_TOP,
				"a vanilla lantern cannot replace a Svetets");
			s.put(top, Svetets.AMBER.block().defaultBlockState());
			helper.assertTrue(RiteStructure.check(s.level, s.centre, pattern) == null, "all five colors work in the well");
			for (int x = -1; x <= 1; x++) {
				for (int z = -1; z <= 1; z++) {
					if (x != 0 || z != 0) s.put(s.centre.offset(x, 0, z), Blocks.AIR.defaultBlockState());
				}
			}
			ServerPlayer player = wellPlayer(s);
			player.setAttached(VeldarAttachments.MANA_GROWTH, ManaGrowth.EMPTY.with(1));
			helper.assertTrue(clickWater(s, player) == InteractionResult.PASS, "an ordinary water source does not intercept the solid click");
		}
		helper.succeed();
	}

	@GameTest(skyAccess = true)
	public void saturationUsesRealClickAndSpendsOneSharedOfferingOnce(GameTestHelper helper) {
		try (Scene s = new Scene(helper, false, true, BASIN_CENTRE)) {
			buildWell(s);
			ServerPlayer first = wellPlayer(s);
			ServerPlayer second = wellPlayer(s);
			helper.assertTrue(clickWater(s, first) == InteractionResult.PASS, "requires awakening");
			for (ServerPlayer player : List.of(first, second)) {
				player.setAttached(VeldarAttachments.MANA_GROWTH, ManaGrowth.EMPTY.with(1));
			}
			ItemEntity ingot = offering(s, VeldarItems.VELADIUM_INGOT, 2);
			ItemEntity amber = offering(s, CrystalKind.AMBER.shard(), 2);
			ItemEntity jacinth = offering(s, CrystalKind.JACINTH.shard(), 2);
			ItemEntity supplement = null;
			try {
				clickWater(s, first);
				helper.assertFalse(RiteService.holding(first), "shards of different kinds do not add up");
				helper.assertTrue(ingot.getItem().getCount() == 2, "a partial offering is untouched");
				supplement = offering(s, CrystalKind.AMBER.shard(), 3);
				int ether = ManaService.centi(first);
				helper.assertTrue(clickWater(s, first) == InteractionResult.SUCCESS && RiteService.holding(first),
					"sneak-click through water to the solid basin floor starts saturation");
				clickWater(s, second);
				helper.assertTrue(RiteService.holding(second), "a shared structure accepts a second player");
				s.tick(199);
				helper.assertTrue(ingot.getItem().getCount() == 2 && amber.isAlive(), "nothing is consumed during the hold");
				s.tick(1);
				int completed = (VeldarAttachments.growth(first).saturation() ? 1 : 0)
					+ (VeldarAttachments.growth(second).saturation() ? 1 : 0);
				helper.assertValueEqual(completed, 1, Component.literal("one offering pays for just one player"));
				helper.assertValueEqual(ingot.getItem().getCount(), 1, Component.literal("one ingot spent"));
				int remaining = (amber.isAlive() ? amber.getItem().getCount() : 0)
					+ (supplement.isAlive() ? supplement.getItem().getCount() : 0);
				helper.assertTrue(remaining == 1 && jacinth.getItem().getCount() == 2, "four matching shards spent and other shards untouched");
				ServerPlayer winner = VeldarAttachments.growth(first).saturation() ? first : second;
				helper.assertTrue(ManaRules.reserve(winner) == 24 && ManaService.centi(winner) == ether, "six reserve with no refill");
				clickWater(s, winner);
				helper.assertFalse(RiteService.holding(winner), "saturation cannot be repeated");
			} finally {
				ingot.discard();
				amber.discard();
				jacinth.discard();
				if (supplement != null) supplement.discard();
			}
		}
		helper.succeed();
	}

	@GameTest(skyAccess = true)
	public void saturationCancelsOnFinalCheckReloadAndRelog(GameTestHelper helper) {
		Map<Integer, EtherRite> shipped = EtherRites.all();
		try (Scene s = new Scene(helper, false, true, BASIN_CENTRE)) {
			buildWell(s);
			ServerPlayer player = wellPlayer(s);
			TestUtil.Connected connection = s.players.getLast();
			player.setAttached(VeldarAttachments.MANA_GROWTH, ManaGrowth.EMPTY.with(1));
			ItemEntity ingot = offering(s, VeldarItems.VELADIUM_INGOT, 1);
			ItemEntity shards = offering(s, CrystalKind.AMBER.shard(), 4);
			try {
				clickWater(s, player);
				s.tick(199);
				s.put(s.centre.north(), Blocks.AIR.defaultBlockState());
				s.tick(1);
				helper.assertFalse(RiteService.holding(player) || VeldarAttachments.growth(player).saturation(), "final structure check cancels");
				helper.assertTrue(ingot.isAlive() && shards.isAlive(), "cancelled structure spends nothing");
				s.put(s.centre.north(), Blocks.STONE_BRICKS.defaultBlockState());
				clickWater(s, player);
				helper.assertTrue(RiteService.holding(player), "restored well starts again");
				EtherRites.publish(Map.of(1, shipped.get(1), 3, shipped.get(3)));
				s.tick(200);
				helper.assertFalse(RiteService.holding(player) || VeldarAttachments.growth(player).saturation(), "removed definition cancels");
				helper.assertTrue(ingot.isAlive() && shards.isAlive(), "reload spends nothing");
				EtherRites.publish(shipped);
				clickWater(s, player);
				helper.assertTrue(RiteService.holding(player), "the registered rite can start again");
				s.players.remove(connection);
				TestUtil.Connected returned = ManaTestUtil.relog(helper, connection);
				s.players.add(returned);
				s.tick(200);
				helper.assertFalse(RiteService.holding(returned.player()), "a new login has no hold");
				helper.assertValueEqual(VeldarAttachments.growth(returned.player()), ManaGrowth.EMPTY.with(1), Component.literal("relog preserves only completed rites"));
				helper.assertTrue(ingot.isAlive() && shards.isAlive(), "relog spends nothing");
			} finally {
				EtherRites.publish(shipped);
				ingot.discard();
				shards.discard();
			}
		}
		helper.succeed();
	}

	@GameTest(maxTicks = 140)
	public void abyssChecksHeightLightAndInventoryOffering(GameTestHelper helper) {
		EtherRite rite = EtherRites.byOrder(3).orElseThrow();
		Scene s = new Scene(helper, false, false, BASIN_CENTRE);
		BlockPos centre = new BlockPos(s.centre.getX(), -17, s.centre.getZ());
		Map<BlockPos, BlockState> original = new LinkedHashMap<>();
		Runnable cleanup = () -> {
			try {
				s.close();
			} finally {
				original.forEach(s.level::setBlockAndUpdate);
			}
		};
		helper.runBeforeTestEnd(cleanup);
		// A sealed chamber allows exact block-light levels even in the flat, sunlit test world.
		for (BlockPos pos : BlockPos.betweenClosed(centre.offset(-3, -1, -3), centre.offset(3, 3, 3))) {
			original.put(pos.immutable(), s.level.getBlockState(pos));
			int dx = Math.abs(pos.getX() - centre.getX());
			int dz = Math.abs(pos.getZ() - centre.getZ());
			int dy = pos.getY() - centre.getY();
			if (dx == 3 || dz == 3 || dy == -1 || dy == 3) s.put(pos.immutable(), Blocks.STONE.defaultBlockState());
			else if (dy == 0 && Math.max(dx, dz) == 2) s.put(pos.immutable(), Blocks.DEEPSLATE_BRICKS.defaultBlockState());
			else s.put(pos.immutable(), Blocks.AIR.defaultBlockState());
		}
		s.put(centre, Blocks.SCULK_CATALYST.defaultBlockState());
		// Two steps away so the catalyst masks the incoming block-light value at the intervening cell.
		BlockPos lamp = centre.east().above();
		s.put(lamp, Blocks.LIGHT.defaultBlockState().setValue(LightBlock.LEVEL, 6));
		helper.startSequence()
			.thenWaitUntil(() -> helper.assertValueEqual(s.level.getBrightness(LightLayer.BLOCK, lamp), 6,
				Component.literal("level six source is two air steps away")))
			.thenExecute(() -> {
				try {
					helper.assertValueEqual(s.level.getMaxLocalRawBrightness(centre), 6, Component.literal("vanilla reading includes the catalyst's own light"));
					helper.assertValueEqual(RiteStructure.check(s.level, centre, rite.pattern()), new RiteStructure.Missing(RiteStructure.Kind.LIGHT, -1), Component.literal("four light is too bright"));
					s.put(centre.above(), Blocks.SCULK_CATALYST.defaultBlockState());
					helper.assertTrue(RiteStructure.check(s.level, centre.above(), rite.pattern()).kind() == RiteStructure.Kind.HEIGHT, "Y = -16 is too high");
					s.put(centre.above(), Blocks.AIR.defaultBlockState());
					s.put(lamp, Blocks.LIGHT.defaultBlockState().setValue(LightBlock.LEVEL, 5));
				} catch (RuntimeException | AssertionError e) {
					cleanup.run();
					throw e;
				}
			})
			.thenWaitUntil(() -> helper.assertValueEqual(s.level.getBrightness(LightLayer.BLOCK, lamp), 5,
				Component.literal("level five source is two air steps away")))
			.thenExecute(() -> {
				try {
					helper.assertTrue(RiteStructure.check(s.level, centre, rite.pattern()) == null, "three external light at Y = -17 is valid");
					s.put(centre.north(2), Blocks.DEEPSLATE_TILES.defaultBlockState());
					helper.assertTrue(RiteStructure.check(s.level, centre, rite.pattern()).kind() == RiteStructure.Kind.RING, "tiles do not replace bricks");
					s.put(centre.north(2), Blocks.DEEPSLATE_BRICKS.defaultBlockState());
					verifyAbyssPayment(s, centre);
				} finally {
					cleanup.run();
				}
			})
			.thenSucceed();
	}

	private static void verifyAbyssPayment(Scene s, BlockPos centre) {
		GameTestHelper helper = s.helper;
		ServerPlayer player = s.player().player();
		player.snapTo(centre.getX() + 0.5, centre.getY(), centre.getZ() + 1.5);
		ItemStack ingots = new ItemStack(VeldarItems.VELADIUM_INGOT, 2);
		ItemStack wrong = new ItemStack(CrystalKind.AMBER.shard(), 6);
		ItemStack right = new ItemStack(CrystalKind.MORION.shard(), 7);
		player.getInventory().setItem(10, ingots);
		player.getInventory().setItem(11, wrong);
		player.setAttached(VeldarAttachments.MANA_GROWTH, ManaGrowth.EMPTY.with(1));
		helper.assertTrue(s.click(player, centre, InteractionHand.MAIN_HAND) == InteractionResult.PASS, "requires saturation");
		player.setAttached(VeldarAttachments.MANA_GROWTH, ManaGrowth.EMPTY.with(1).with(2));
		s.click(player, centre, InteractionHand.MAIN_HAND);
		helper.assertFalse(RiteService.holding(player), "requires morion");
		player.getInventory().setItem(12, right);
		long[] clock = {50_000};
		ToLongFunction<MinecraftServer> before = RiteService.setClock(server -> clock[0]);
		try {
			s.click(player, centre, InteractionHand.MAIN_HAND);
			helper.assertTrue(RiteService.holding(player), "valid pit and offering");
			clock[0] += 299;
			RiteService.pass(s.server);
			helper.assertTrue(RiteService.holding(player) && right.getCount() == 7, "the hold is 300 ticks, with no payment yet");
			player.getInventory().setItem(12, ItemStack.EMPTY);
			clock[0]++;
			RiteService.pass(s.server);
			helper.assertTrue(ingots.getCount() == 2 && !VeldarAttachments.growth(player).abyss(), "removing Morion cancels without losing ingots");
			player.getInventory().setItem(12, right);
			ManaService.fill(player);
			s.click(player, centre, InteractionHand.MAIN_HAND);
			clock[0] += 300;
			RiteService.pass(s.server);
			helper.assertTrue(VeldarAttachments.growth(player).abyss(), "abyss awarded");
			helper.assertTrue(right.getCount() == 1 && ingots.getCount() == 1 && wrong.getCount() == 6, "only exact offering spent");
			helper.assertTrue(ManaRules.reserve(player) == 30 && ManaService.centi(player) == 2400, "six reserve with no refill");
		} finally {
			RiteService.setClock(before);
		}
	}

	private static void buildWell(Scene s) {
		s.put(s.centre.below(), Blocks.STONE_BRICKS.defaultBlockState());
		int corner = 0;
		for (int x = -1; x <= 1; x++) {
			for (int z = -1; z <= 1; z++) {
				if (x == 0 && z == 0) continue;
				s.put(s.centre.offset(x, 0, z), Blocks.STONE_BRICKS.defaultBlockState());
				if (x != 0 && z != 0) s.put(s.centre.offset(x, 1, z), Svetets.values()[corner++].block().defaultBlockState());
			}
		}
		s.put(s.centre, Blocks.WATER.defaultBlockState());
	}

	private static ServerPlayer wellPlayer(Scene s) {
		ServerPlayer p = s.player().player();
		p.snapTo(s.centre.getX() + 0.5, s.centre.getY() + 1, s.centre.getZ() + 1.5);
		p.lookAt(Anchor.EYES, Vec3.atBottomCenterOf(s.centre));
		return p;
	}

	private static InteractionResult clickWater(Scene s, ServerPlayer player) {
		BlockHitResult hit = (BlockHitResult) player.pick(player.blockInteractionRange(), 1.0F, false);
		s.helper.assertValueEqual(hit.getBlockPos(), s.centre.below(), Component.literal("vanilla dry ray hits the basin floor"));
		return UseBlockCallback.EVENT.invoker().interact(player, s.level, InteractionHand.MAIN_HAND, hit);
	}

	private static ItemEntity offering(Scene s, Item item, int count) {
		ItemEntity entity = new ItemEntity(s.level, s.centre.getX() + 0.5, s.centre.getY() + 0.6,
			s.centre.getZ() + 0.5, new ItemStack(item, count));
		s.level.addFreshEntity(entity);
		return entity;
	}


	@GameTest(skyAccess = true)
	public void ascensionChecksSpirePaysFiveKindsAndPersists(GameTestHelper helper) {
		try (Scene s = new Scene(helper, false, true, BASIN_CENTRE)) {
			var pattern = EtherRites.byOrder(4).orElseThrow().pattern();
			BlockPos candle = new BlockPos(s.centre.getX(), 153, s.centre.getZ());
			var alloy = dev.veldar.item.VeldarBlocks.VELADIUM_BLOCK.defaultBlockState();
			for (int down = 1; down <= 3; down++) s.put(candle.below(down), alloy);
			s.put(candle, Blocks.CANDLE.defaultBlockState());
			helper.assertValueEqual(RiteStructure.check(s.level, candle, pattern),
				new RiteStructure.Missing(RiteStructure.Kind.SPIRE_HEIGHT, -1), "spire base at Y=150 is rejected");
			s.put(candle, alloy);
			candle = candle.above();
			s.put(candle, Blocks.CANDLE.defaultBlockState());
			helper.assertTrue(RiteStructure.check(s.level, candle, pattern) == null, "spire base at Y=151 is valid");
			s.put(candle.below(2), Blocks.IRON_BLOCK.defaultBlockState());
			helper.assertValueEqual(RiteStructure.check(s.level, candle, pattern),
				new RiteStructure.Missing(RiteStructure.Kind.SPIRE, -1), "every block must be Veladium");
			s.put(candle.below(2), alloy);
			BlockPos roof = candle.above(2);
			s.put(roof, Blocks.GLASS.defaultBlockState());
			helper.assertValueEqual(RiteStructure.check(s.level, candle, pattern),
				new RiteStructure.Missing(RiteStructure.Kind.SKY, -1), "glass covers the sky");
			s.put(roof, Blocks.AIR.defaultBlockState());

			ServerPlayer player = s.player().player();
			player.snapTo(candle.getX() + 0.5, candle.getY() - 2, candle.getZ() + 1.5);
			var growth = ManaGrowth.EMPTY.with(1).with(2);
			player.setAttached(VeldarAttachments.MANA_GROWTH, growth);
			CrystalKind[] kinds = CrystalKind.values();
			List<ItemStack> offerings = new ArrayList<>();
			for (int i = 0; i < kinds.length; i++) {
				ItemStack stack = new ItemStack(kinds[i].shard(), 5);
				offerings.add(stack);
				player.getInventory().setItem(10 + i, stack);
			}
			s.click(player, candle, InteractionHand.MAIN_HAND);
			helper.assertFalse(RiteService.holding(player), "abyss is required");
			player.setAttached(VeldarAttachments.MANA_GROWTH, growth.with(3));
			ManaService.fill(player);
			int ether = ManaService.centi(player);
			int lastSlot = 10 + kinds.length - 1;
			ItemStack last = offerings.getLast();
			player.getInventory().setItem(lastSlot, ItemStack.EMPTY);
			s.click(player, candle, InteractionHand.MAIN_HAND);
			helper.assertFalse(RiteService.holding(player), "the other four kinds cannot cover the fifth");
			player.getInventory().setItem(lastSlot, last);
			s.click(player, candle, InteractionHand.MAIN_HAND);
			helper.assertTrue(RiteService.holding(player), "the normal use callback starts the spire");
			s.tick(299);
			helper.assertTrue(RiteService.holding(player) && offerings.stream().allMatch(stack -> stack.getCount() == 5),
				"nothing is paid before tick 300");
			s.put(roof, Blocks.STONE.defaultBlockState());
			s.tick(1);
			helper.assertFalse(RiteService.holding(player) || VeldarAttachments.growth(player).ascension(), "a roof cancels the hold");
			helper.assertTrue(offerings.stream().allMatch(stack -> stack.getCount() == 5), "a broken hold leaves every shard");
			s.put(roof, Blocks.AIR.defaultBlockState());
			s.click(player, candle, InteractionHand.MAIN_HAND);
			player.getInventory().setItem(lastSlot, ItemStack.EMPTY);
			s.tick(300);
			helper.assertTrue(!VeldarAttachments.growth(player).ascension()
				&& offerings.stream().allMatch(stack -> stack.getCount() == 5), "incomplete payment at the end leaves all stacks intact");

			last.setCount(3);
			player.getInventory().setItem(lastSlot, last);
			var extra = new ItemStack(last.getItem(), 2);
			player.getInventory().setItem(lastSlot + 1, extra);
			s.click(player, candle, InteractionHand.MAIN_HAND);
			s.tick(300);
			helper.assertTrue(offerings.stream().limit(kinds.length - 1).allMatch(stack -> stack.getCount() == 1)
				&& last.isEmpty() && extra.getCount() == 1, "exactly four of each kind, including a split stack");
			helper.assertValueEqual(VeldarAttachments.growth(player), growth.with(3).with(4), "only the ascension flag was added");
			helper.assertTrue(ManaRules.reserve(player) == 36 && ManaService.centi(player) == ether, "six reserve without refilling Ether");
			s.click(player, candle, InteractionHand.MAIN_HAND);
			helper.assertFalse(RiteService.holding(player), "the completed rite refuses repeat");
			TestUtil.Connected returned = ManaTestUtil.relogKeepingInventory(helper, s.players.removeLast());
			s.players.add(returned);
			helper.assertValueEqual(VeldarAttachments.growth(returned.player()), growth.with(3).with(4), "the saved attachment retains all four rites");
			helper.assertValueEqual(ManaRules.reserve(returned.player()), 36, "reloading the player preserves exactly one award");
			returned.player().setShiftKeyDown(true);
			for (int i = 0; i < kinds.length; i++) {
				returned.player().getInventory().setItem(10 + i, new ItemStack(kinds[i].shard(), 4));
			}
			helper.assertTrue(s.click(returned.player(), candle, InteractionHand.MAIN_HAND).consumesAction(),
				"the candle recognizes the returning player");
			s.tick(300);
			helper.assertFalse(RiteService.holding(returned.player()), "a stored completion refuses another attempt");
		}
		helper.succeed();
	}
}
