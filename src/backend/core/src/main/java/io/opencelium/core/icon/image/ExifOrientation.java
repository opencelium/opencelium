package io.opencelium.core.icon.image;

import java.awt.AlphaComposite;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;

/**
 * The orientation of a photo in its EXIF data. A camera stores a photo as its sensor reads it and writes in the field
 * Orientation how to show it. The constants are the values 1 to 8 of the field, in that order. A name gives the sides
 * of the shown image where the first row and the first column of the stored image go.
 */
enum ExifOrientation {

	/** The stored image is upright. */
	TOP_LEFT(false),

	/** The stored image is mirrored from left to right. */
	TOP_RIGHT(false),

	/** The stored image is upside down. */
	BOTTOM_RIGHT(false),

	/** The stored image is mirrored from top to bottom. */
	BOTTOM_LEFT(false),

	/** The rows of the stored image are the columns of the shown image. */
	LEFT_TOP(true),

	/** The stored image shows upright after a quarter turn clockwise. */
	RIGHT_TOP(true),

	RIGHT_BOTTOM(true),

	/** The stored image shows upright after a quarter turn anticlockwise. */
	LEFT_BOTTOM(true);

	private static final byte[] IDENTIFIER = { 'E', 'x', 'i', 'f', 0, 0 };

	/** The byte order, the number 42 and the place of the first directory. */
	private static final int TIFF_HEADER_LENGTH = 8;

	private static final int TIFF_NUMBER = 42;

	/** The number of fields, at the start of a directory. */
	private static final int COUNT_LENGTH = 2;

	/** The tag, the type, the number of values and the value or its place. */
	private static final int FIELD_LENGTH = 12;

	private static final int TAG_ORIENTATION = 274;

	private static final int TYPE_SHORT = 3;

	private final boolean swapsAxes;

	ExifOrientation(boolean swapsAxes) {
		this.swapsAxes = swapsAxes;
	}

	/**
	 * An APP1 segment can hold other data too, for example XMP.
	 *
	 * @param from the index of the first byte after the marker and the length of the segment
	 */
	static boolean startsExifData(byte[] data, int from, int to) {
		return to - from >= IDENTIFIER.length
				&& Arrays.equals(data, from, from + IDENTIFIER.length, IDENTIFIER, 0, IDENTIFIER.length);
	}

	/**
	 * Each read stays inside the segment, so a damaged segment gives no orientation and no exception.
	 *
	 * @param segment the data of an APP1 segment, after its marker and its length
	 * @return {@link #TOP_LEFT} also when the segment has no EXIF data or no valid orientation field
	 */
	static ExifOrientation of(byte[] segment) {
		if (!startsExifData(segment, 0, segment.length)) {
			return TOP_LEFT;
		}
		return ofTiff(ByteBuffer.wrap(segment, IDENTIFIER.length, segment.length - IDENTIFIER.length).slice());
	}

	/**
	 * Each place that the structure gives is compared with the size of the structure before the read, as a number
	 * without a sign.
	 */
	private static ExifOrientation ofTiff(ByteBuffer tiff) {
		int size = tiff.remaining();
		if (size < TIFF_HEADER_LENGTH) {
			return TOP_LEFT;
		}
		boolean littleEndian = tiff.get(0) == 'I' && tiff.get(1) == 'I';
		boolean bigEndian = tiff.get(0) == 'M' && tiff.get(1) == 'M';
		if (!littleEndian && !bigEndian) {
			return TOP_LEFT;
		}
		tiff.order(littleEndian ? ByteOrder.LITTLE_ENDIAN : ByteOrder.BIG_ENDIAN);
		if (unsignedShort(tiff, 2) != TIFF_NUMBER) {
			return TOP_LEFT;
		}
		long directory = Integer.toUnsignedLong(tiff.getInt(4));
		if (directory + COUNT_LENGTH > size) {
			return TOP_LEFT;
		}
		int fields = unsignedShort(tiff, (int) directory);
		for (int i = 0; i < fields; i++) {
			long field = directory + COUNT_LENGTH + (long) i * FIELD_LENGTH;
			if (field + FIELD_LENGTH > size) {
				return TOP_LEFT;
			}
			if (unsignedShort(tiff, (int) field) == TAG_ORIENTATION) {
				return ofField(tiff, (int) field);
			}
		}
		return TOP_LEFT;
	}

	/** A SHORT fills the first 2 bytes of the value of the field. */
	private static ExifOrientation ofField(ByteBuffer tiff, int field) {
		boolean oneShort = unsignedShort(tiff, field + 2) == TYPE_SHORT && tiff.getInt(field + 4) == 1;
		if (!oneShort) {
			return TOP_LEFT;
		}
		int value = unsignedShort(tiff, field + 8);
		ExifOrientation[] orientations = values();
		return value >= 1 && value <= orientations.length ? orientations[value - 1] : TOP_LEFT;
	}

	private static int unsignedShort(ByteBuffer tiff, int at) {
		return Short.toUnsignedInt(tiff.getShort(at));
	}

	/** @return the same object for {@link #TOP_LEFT}, else a new image with an alpha channel */
	BufferedImage upright(BufferedImage image) {
		if (this == TOP_LEFT) {
			return image;
		}
		int width = image.getWidth();
		int height = image.getHeight();
		BufferedImage shown = new BufferedImage(swapsAxes ? height : width, swapsAxes ? width : height,
				BufferedImage.TYPE_INT_ARGB);
		Graphics2D graphics = shown.createGraphics();
		try {
			// A turn by a quarter and a mirror copy each pixel to 1 pixel, so the nearest pixel is exact.
			graphics.setComposite(AlphaComposite.Src);
			graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION,
					RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
			graphics.drawImage(image, transformOf(width, height), null);
		}
		finally {
			graphics.dispose();
		}
		return shown;
	}

	private AffineTransform transformOf(int width, int height) {
		// The arguments are m00, m10, m01, m11, m02 and m12, with the shown x = m00 * x + m01 * y + m02 and the shown
		// y = m10 * x + m11 * y + m12.
		return switch (this) {
			case TOP_LEFT -> new AffineTransform();
			case TOP_RIGHT -> new AffineTransform(-1, 0, 0, 1, width, 0);
			case BOTTOM_RIGHT -> new AffineTransform(-1, 0, 0, -1, width, height);
			case BOTTOM_LEFT -> new AffineTransform(1, 0, 0, -1, 0, height);
			case LEFT_TOP -> new AffineTransform(0, 1, 1, 0, 0, 0);
			case RIGHT_TOP -> new AffineTransform(0, 1, -1, 0, height, 0);
			case RIGHT_BOTTOM -> new AffineTransform(0, -1, -1, 0, height, width);
			case LEFT_BOTTOM -> new AffineTransform(0, -1, 1, 0, 0, width);
		};
	}

}
