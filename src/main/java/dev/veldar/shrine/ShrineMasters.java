package dev.veldar.shrine;

import java.util.List;

import dev.veldar.Veldar;
import dev.veldar.master.Masters;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;

enum ShrineMasters {
	DRY_WIND("dry_wind", 100, 7, 0xff9a5c),
	WINDFALL("windfall", 94, 8, 0xc98e4c),
	STORM_PETREL("storm_petrel", 80, 7, 0xa2c9ff),
	GREAT_SERPENT("great_serpent", 84, 6, 0xc2c86a),
	EARTH_RUMBLE("earth_rumble", 90, 8, 0xd8a06a),
	NIGHT_HAG("night_hag", 76, 6, 0xc38cf7),
	IRON_HEART("iron_heart", 108, 8, 0xb9c7d6),
	STARFALL("starfall", 82, 7, 0xaaa2ff),
	SNAKE_TONGUE("snake_tongue", 78, 5, 0x75e7ae),
	LODESTAR("lodestar", 80, 6, 0xffe6a3);

	private final Identifier id;
	final int health;
	final int damage;
	final int color;

	ShrineMasters(String path, int health, int damage, int color) {
		this.id = Veldar.id(path);
		this.health = health;
		this.damage = damage;
		this.color = color;
	}

	Identifier id() {
		return id;
	}

	static ShrineMasters byId(Identifier id) {
		for (var master : values()) if (master.id.equals(id)) return master;
		throw new IllegalArgumentException("Unknown shrine master " + id);
	}

	static ShrineMasters legacy(ServerLevel level, BlockPos site) {
		var masters = Masters.all();
		return byId(masters.get(siteRandom(level, site).nextInt(masters.size())).id());
	}

	static ShrineMasters select(ServerLevel level, BlockPos site, BlockPos arena) {
		var offset = arena.subtract(site);
		int distance = Math.abs(offset.getX()) + Math.abs(offset.getZ());
		List<ShrineMasters> pool = switch (distance) {
			case 4 -> List.of(DRY_WIND, WINDFALL, STORM_PETREL);
			case 6 -> List.of(GREAT_SERPENT, EARTH_RUMBLE, NIGHT_HAG);
			case 8 -> List.of(IRON_HEART, STARFALL);
			case 2 -> List.of(SNAKE_TONGUE, LODESTAR);
			default -> List.of(values());
		};
		var legacy = legacy(level, site);
		if (pool.contains(legacy)) return legacy;
		return pool.get(siteRandom(level, site).nextInt(pool.size()));
	}

	private static RandomSource siteRandom(ServerLevel level, BlockPos site) {
		return RandomSource.create(level.getSeed() ^ site.asLong());
	}
}
