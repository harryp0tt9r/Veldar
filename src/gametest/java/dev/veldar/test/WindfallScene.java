package dev.veldar.test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.ToLongFunction;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import dev.veldar.cooldown.CooldownService;
import dev.veldar.mana.ManaService;
import dev.veldar.power.LoadoutService;
import dev.veldar.power.PowerEffects;
import dev.veldar.power.Toggles;
import dev.veldar.power.table.PowerTable;
import dev.veldar.power.table.PowerTables;
import dev.veldar.windfall.Undercut;

/**
 * What the tests of the Подруб share (0.2.11): an owner who is a real survival player of the player list (so the warning
 * reaches him and the chop pass sees him) with the genuine axe at stage 1 in his hand, the toggle on and a full flask; a floor
 * of grass at y = 0 under and round the structure (x and z from -3 to 10, so a line of five logs fits on any of the eight
 * sides; what stood there is put back by close) and any number of trees on it; the clock of the falls on a counter the test
 * moves. Coordinates are those of the structure (8 x 8 x 8; the floor row is y = 0, a player stands at y = 1). The standard
 * tree stands at x = 3, z = 3 and the owner west of it, so its trunk lies east. close puts everything back and everyone leaves.
 * The clock and the memory of laid logs are global, so a scene is taken and given back inside one synchronous step (and the
 * master registry saved by TestUtil.withMasters), except the scene of the test that runs on the real clock. A scene passes and
 * finishes only its owner's falls, so a fall of that test never feels a clock of another scene.
 */
final class WindfallScene implements AutoCloseable {
	static final BlockState LOG = Blocks.OAK_LOG.defaultBlockState();
	static final BlockState LEAF = Blocks.OAK_LEAVES.defaultBlockState();
	// The floor reaches this far each way round the structure
	static final int LOW = -3;
	static final int HIGH = 10;

	final GameTestHelper helper;
	final MinecraftServer server;
	final ServerLevel level;
	final TestUtil.Connected owner;
	long now = 100_000;
	private boolean ownerLeft;
	private final ToLongFunction<MinecraftServer> clockBefore;
	private final Difficulty difficulty;
	private final PowerTable tableBefore;
	private final Map<BlockPos, BlockState> floorBefore = new LinkedHashMap<>();
	private final List<Entity> spawned = new ArrayList<>();
	private final List<TestUtil.Connected> others = new ArrayList<>();

	/** The owner stands at (0.5, 1, 3.5): west of a tree at x = 3, z = 3. */
	WindfallScene(GameTestHelper helper) {
		this(helper, true);
	}

	/** With manualClock false the falls run on the server's own tick counter. */
	WindfallScene(GameTestHelper helper, boolean manualClock) {
		this.helper = helper;
		this.server = helper.getLevel().getServer();
		this.level = helper.getLevel();
		this.difficulty = server.getWorldData().getDifficulty();
		// The shipped axe has no Подруб since 0.2.13 (off for play): the scene gives it back, and close takes it away
		tableBefore = PowerTables.server();
		PowerTable edited = PowerTables.publish(TestUtil.withAxeUndercut(tableBefore));
		PowerEffects.reconcile(edited);
		LoadoutService.invalidateAll();
		server.setDifficulty(Difficulty.NORMAL, true);
		clockBefore = manualClock ? Undercut.setClock(s -> now) : null;
		owner = connect(0.5, 3.5);
		ServerPlayer p = player();
		p.setItemSlot(EquipmentSlot.MAINHAND, TestUtil.master(helper, "windfall", p.nameAndId(), 1));
		Toggles.set(p, Undercut.POWER, true);
		ManaService.fill(p);
		CooldownService.resetAll(p);
		ground();
		owner.sent();
	}

	ServerPlayer player() {
		return owner.player();
	}

	/** Another survival player of the list, loaded, standing at this place of the structure. */
	TestUtil.Connected add(double x, double z) {
		TestUtil.Connected c = connect(x, z);
		others.add(c);
		return c;
	}

	private TestUtil.Connected connect(double x, double z) {
		TestUtil.Connected c = TestUtil.connect(helper);
		ServerPlayer p = c.player();
		p.setGameMode(GameType.SURVIVAL);
		p.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
		Vec3 at = helper.absoluteVec(new Vec3(x, 1, z));
		p.snapTo(at.x, at.y, at.z);
		p.setOnGround(true);
		return c;
	}

	BlockPos at(int x, int y, int z) {
		return helper.absolutePos(new BlockPos(x, y, z));
	}

	void set(int x, int y, int z, BlockState state) {
		level.setBlock(at(x, y, z), state, Block.UPDATE_ALL);
	}

	void set(int x, int y, int z, Block block) {
		set(x, y, z, block.defaultBlockState());
	}

	// Placed without letting the neighbours react: for blocks that would pop off, flow or fall at once
	void put(int x, int y, int z, BlockState state) {
		level.setBlock(at(x, y, z), state, Block.UPDATE_CLIENTS);
	}

	void put(int x, int y, int z, Block block) {
		put(x, y, z, block.defaultBlockState());
	}

	BlockState get(int x, int y, int z) {
		return level.getBlockState(at(x, y, z));
	}

	/**
	 * Grass at y = 0 and air over it up to y = 12, from LOW to HIGH each way; the blocks that stood there (the barrier walls
	 * of the structure among them) are noted for close.
	 */
	private void ground() {
		for (int x = LOW; x <= HIGH; x++) {
			for (int z = LOW; z <= HIGH; z++) {
				for (int y = 0; y <= 12; y++) {
					BlockPos pos = at(x, y, z);
					floorBefore.put(pos, level.getBlockState(pos));
					level.setBlock(pos, y == 0 ? Blocks.GRASS_BLOCK.defaultBlockState() : Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
				}
			}
		}
	}

	/** Air over the whole floor again, from y = 1 to 8 (what a test built is gone). */
	void clear() {
		for (int x = LOW; x <= HIGH; x++) {
			for (int z = LOW; z <= HIGH; z++) {
				for (int y = 1; y <= 8; y++) put(x, y, z, Blocks.AIR);
				put(x, 0, z, Blocks.GRASS_BLOCK);
			}
		}
	}

	/** Moves the owner to this place of the structure (feet at y = 1). */
	void stand(double x, double z) {
		Vec3 at = helper.absoluteVec(new Vec3(x, 1, z));
		player().snapTo(at.x, at.y, at.z);
		player().setOnGround(true);
	}

	/**
	 * A tree on the floor at x, z of logs of this block (upright) at y = 1 to height, and this many leaves within two blocks of
	 * the column (a ring round the top log, then a block round the log over it), natural unless persistent. Returns the bottom log.
	 */
	BlockPos tree(int x, int z, int height, int leaves, boolean persistent, BlockState log) {
		for (int y = 1; y <= height; y++) set(x, y, z, log);
		int placed = 0;
		for (int layer = 0; layer < 2 && placed < leaves; layer++) {
			for (int dx = -1; dx <= 1 && placed < leaves; dx++) {
				for (int dz = -1; dz <= 1 && placed < leaves; dz++) {
					if (layer == 0 && dx == 0 && dz == 0) continue;
					set(x + dx, height + layer, z + dz, LEAF.setValue(LeavesBlock.PERSISTENT, persistent));
					placed++;
				}
			}
		}
		return at(x, 1, z);
	}

	BlockPos tree(int x, int z, int height, int leaves, boolean persistent) {
		return tree(x, z, height, leaves, persistent, LOG);
	}

	/** A tree with a full natural crown (8 leaves). */
	BlockPos tree(int x, int z, int height) {
		return tree(x, z, height, 8, false);
	}

	/** The standard tree: five oak logs at x = 3, z = 3 with a full natural crown. */
	BlockPos tree() {
		return tree(3, 3, 5);
	}

	/** The owner breaks the block through the game mode, as a client's break would: false when the Подруб took it over. */
	boolean chop(BlockPos pos) {
		return player().gameMode.destroyBlock(pos);
	}

	/** The clock moves and the owner's falls get their pass (the falls of a test on the game's clock are not touched). */
	void advance(int ticks) {
		now += ticks;
		Undercut.pass(server, player().getUUID());
	}

	/** The clock runs until none of the owner's trees is on its way down (at most 200 passes of two ticks). */
	void finish() {
		for (int i = 0; i < 200 && Undercut.pending(player().getUUID()) > 0; i++) advance(2);
	}

	/** The blocks of this tag over the floor from LOW to HIGH each way and y = 1 to 12. */
	int count(TagKey<Block> tag) {
		int n = 0;
		for (int x = LOW; x <= HIGH; x++) {
			for (int y = 1; y <= 12; y++) {
				for (int z = LOW; z <= HIGH; z++) {
					if (get(x, y, z).is(tag)) n++;
				}
			}
		}
		return n;
	}

	int logs() {
		return count(BlockTags.LOGS);
	}

	int leaves() {
		return count(BlockTags.LEAVES);
	}

	/** The item entities on the floor of the scene. */
	List<ItemEntity> items() {
		Vec3 c = helper.absoluteVec(new Vec3(3.5, 3, 3.5));
		return level.getEntitiesOfClass(ItemEntity.class, new AABB(c, c).inflate(14));
	}

	/** The items lying about are swept away. */
	void sweepItems() {
		for (ItemEntity item : items()) item.discard();
	}

	/** An entity of this type standing still, feet at y = 1 unless dy says otherwise. */
	<T extends Entity> T spawn(EntityType<T> type, double x, double z) {
		return spawn(type, x, 0.0, z);
	}

	<T extends Entity> T spawn(EntityType<T> type, double x, double dy, double z) {
		T entity = type.create(level, EntitySpawnReason.COMMAND);
		Vec3 at = helper.absoluteVec(new Vec3(x, 1 + dy, z));
		entity.snapTo(at.x, at.y, at.z);
		if (entity instanceof Mob mob) mob.setNoAi(true);
		level.addFreshEntity(entity);
		spawned.add(entity);
		return entity;
	}

	/** The owner leaves the game now, his trees on their way down as they are (close does not make him leave again). */
	void leaveOwner() {
		if (ownerLeft) return;
		ownerLeft = true;
		ManaTestUtil.done(player());
		owner.leave();
	}

	@Override
	public void close() {
		for (ItemEntity item : items()) item.discard();
		for (Entity entity : spawned) entity.discard();
		for (TestUtil.Connected c : others) {
			Undercut.forget(c.player().getUUID());
			ManaTestUtil.done(c.player());
			c.leave();
		}
		Undercut.forget(player().getUUID());
		leaveOwner();
		floorBefore.forEach((pos, state) -> level.setBlock(pos, state, Block.UPDATE_CLIENTS));
		server.setDifficulty(difficulty, true);
		if (clockBefore != null) Undercut.setClock(clockBefore);
		PowerTables.restore(tableBefore);
		PowerEffects.reconcile(tableBefore);
		LoadoutService.invalidateAll();
	}
}
