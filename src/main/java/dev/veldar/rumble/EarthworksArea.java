package dev.veldar.rumble;

import net.minecraft.util.StringRepresentable;

/** Footprint from the aimed face, with width across the aim and length away from it. */
public enum EarthworksArea implements StringRepresentable {
	SINGLE("single", 1, 1),
	LANE("lane", 1, 3),
	ROW("row", 3, 1),
	STRIP("strip", 3, 2),
	SQUARE("square", 3, 3);

	public static final int MAX_CELLS = 9;
	public static final EnumCodec<EarthworksArea> CODEC = StringRepresentable.fromEnum(EarthworksArea::values);

	private final String id;
	private final int width;
	private final int length;

	EarthworksArea(String id, int width, int length) {
		this.id = id;
		this.width = width;
		this.length = length;
	}

	@Override
	public String getSerializedName() {
		return id;
	}

	public int width() {
		return width;
	}

	public int length() {
		return length;
	}
}
