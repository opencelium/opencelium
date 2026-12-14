package io.opencelium.core.icon.image;

import java.awt.image.BufferedImage;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.core.testsupport.fixture.ImageFiles;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The EXIF orientation of a photo: the field with the tag 274 in the first directory of the TIFF structure of the EXIF
 * data, in the APP1 segment of a JPEG file. The values 1 to 8 give the 8 orientations, in both byte orders of TIFF.
 * Each other case gives the orientation {@link ExifOrientation#TOP_LEFT}, which turns nothing: a segment without EXIF
 * data, a first directory without the field, a value outside 1 to 8, and a damaged segment. Each read stays inside the
 * segment, so a damaged segment never gives an exception: a segment that ends early, a first directory outside the
 * segment, an unknown byte order, and any damaged byte.
 * <p>
 * An orientation shows a decoded image upright: the definition of each value says on which side of the shown image
 * the first row and the first column of the stored image go. The 5 to 8 swap the width and the height.
 */
class ExifOrientationTest {

	/**
	 * EXIF data with only the orientation 6, in big-endian order: the identifier, the TIFF header with the first
	 * directory at 8, 1 field with the tag 274, the type SHORT, 1 value and the value 6, and no next directory.
	 */
	private static final byte[] ONLY_THE_ORIENTATION_6 = { 'E', 'x', 'i', 'f', 0, 0, 'M', 'M', 0, 42, 0, 0, 0, 8, 0, 1,
			0x01, 0x12, 0, 3, 0, 0, 0, 1, 0, 6, 0, 0, 0, 0, 0, 0 };

	/** The length of {@link #ONLY_THE_ORIENTATION_6} up to the end of the value 6. */
	private static final int END_OF_THE_VALUE = 26;

	/** The stored test image of 3 × 2 pixels, row by row: each letter is 1 colour. */
	private static final String STORED = "ABC/DEF";

	private static final String LETTERS = "ABCDEF";

	private static final int[] COLOURS = { 0xFF0000, 0x00FF00, 0x0000FF, 0xFFFF00, 0x00FFFF, 0xFF00FF };

	@ParameterizedTest(name = "the value {1} in the byte order {0}")
	@MethodSource("orientations")
	void ofGivesTheOrientationOfTheFieldWhenTheFirstDirectoryHoldsIt(ByteOrder byteOrder, int value,
			ExifOrientation orientation) {
		assertThat(ExifOrientation.of(ImageFiles.exif(byteOrder, value))).isEqualTo(orientation);
	}

	/** Each value of the field in both byte orders. The EXIF data also hold the camera make and a GPS directory. */
	static Stream<Arguments> orientations() {
		List<Arguments> cases = new ArrayList<>();
		for (ByteOrder byteOrder : List.of(ByteOrder.BIG_ENDIAN, ByteOrder.LITTLE_ENDIAN)) {
			cases.add(arguments(byteOrder, 1, ExifOrientation.TOP_LEFT));
			cases.add(arguments(byteOrder, 2, ExifOrientation.TOP_RIGHT));
			cases.add(arguments(byteOrder, 3, ExifOrientation.BOTTOM_RIGHT));
			cases.add(arguments(byteOrder, 4, ExifOrientation.BOTTOM_LEFT));
			cases.add(arguments(byteOrder, 5, ExifOrientation.LEFT_TOP));
			cases.add(arguments(byteOrder, 6, ExifOrientation.RIGHT_TOP));
			cases.add(arguments(byteOrder, 7, ExifOrientation.RIGHT_BOTTOM));
			cases.add(arguments(byteOrder, 8, ExifOrientation.LEFT_BOTTOM));
		}
		return cases.stream();
	}

	@Test
	void ofGivesTheOrientationWhenTheFirstDirectoryHoldsOnlyTheOrientation() {
		assertThat(ExifOrientation.of(ONLY_THE_ORIENTATION_6)).isEqualTo(ExifOrientation.RIGHT_TOP);
	}

	@ParameterizedTest
	@MethodSource("byteOrders")
	void ofGivesTopLeftWhenTheFirstDirectoryHasNoOrientation(ByteOrder byteOrder) {
		assertThat(ExifOrientation.of(ImageFiles.exifWithoutOrientation(byteOrder)))
			.isEqualTo(ExifOrientation.TOP_LEFT);
	}

	@ParameterizedTest
	@ValueSource(ints = { 0, 9, 0xFFFF })
	void ofGivesTopLeftWhenTheValueIsNotOneToEight(int value) {
		assertThat(ExifOrientation.of(ImageFiles.exif(ByteOrder.BIG_ENDIAN, value)))
			.isEqualTo(ExifOrientation.TOP_LEFT);
	}

	/** An APP1 segment of XMP data, and an empty segment. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("segmentsWithoutExifData")
	void ofGivesTopLeftWhenTheSegmentHoldsNoExifData(String description, byte[] segment) {
		assertThat(ExifOrientation.of(segment)).isEqualTo(ExifOrientation.TOP_LEFT);
	}

	static Stream<Arguments> segmentsWithoutExifData() {
		byte[] xmp = "http://ns.adobe.com/xap/1.0/\0<x:xmpmeta xmlns:x=\"adobe:ns:meta/\"/>"
			.getBytes(StandardCharsets.UTF_8);
		return Stream.of(arguments("XMP data", xmp), arguments("an empty segment", new byte[0]));
	}

	@ParameterizedTest(name = "the byte order {0}")
	@ValueSource(strings = { "XX", "IM", "MI" })
	void ofGivesTopLeftWhenTheByteOrderIsUnknown(String byteOrder) {
		byte[] segment = ImageFiles.exif(ByteOrder.BIG_ENDIAN, 6);
		byte[] mark = byteOrder.getBytes(StandardCharsets.ISO_8859_1);
		System.arraycopy(mark, 0, segment, ImageFiles.EXIF_TIFF_START, mark.length);

		assertThat(ExifOrientation.of(segment)).isEqualTo(ExifOrientation.TOP_LEFT);
	}

	/**
	 * The place of the first directory counts from the TIFF header, as an unsigned number of 4 bytes. The places point
	 * to the end of the segment, to its last byte, and far after it, also with the first bit set.
	 */
	@ParameterizedTest(name = "{0} in the byte order {1}")
	@MethodSource("placesOutsideTheSegment")
	void ofGivesTopLeftWhenTheFirstDirectoryIsOutsideTheSegment(String description, ByteOrder byteOrder,
			int firstDirectory) {
		byte[] segment = ImageFiles.exif(byteOrder, 6);
		ByteBuffer.wrap(segment).order(byteOrder).putInt(ImageFiles.EXIF_TIFF_START + 4, firstDirectory);

		assertThat(ExifOrientation.of(segment)).isEqualTo(ExifOrientation.TOP_LEFT);
	}

	static Stream<Arguments> placesOutsideTheSegment() {
		List<Arguments> cases = new ArrayList<>();
		for (ByteOrder byteOrder : List.of(ByteOrder.BIG_ENDIAN, ByteOrder.LITTLE_ENDIAN)) {
			int tiffLength = ImageFiles.exif(byteOrder, 6).length - ImageFiles.EXIF_TIFF_START;
			cases.add(arguments("the end of the segment", byteOrder, tiffLength));
			cases.add(arguments("the last byte of the segment", byteOrder, tiffLength - 1));
			cases.add(arguments("the place 7FFFFFFF", byteOrder, 0x7FFFFFFF));
			cases.add(arguments("the place 80000000", byteOrder, 0x80000000));
			cases.add(arguments("the place FFFFFFF8", byteOrder, 0xFFFFFFF8));
			cases.add(arguments("the place FFFFFFFF", byteOrder, 0xFFFFFFFF));
		}
		return cases.stream();
	}

	@Test
	void ofGivesTopLeftWhenTheSegmentEndsBeforeTheEndOfTheValue() {
		for (int length = 0; length < END_OF_THE_VALUE; length++) {
			byte[] segment = Arrays.copyOf(ONLY_THE_ORIENTATION_6, length);

			assertThat(ExifOrientation.of(segment)).as("the orientation of the first %d bytes", length)
				.isEqualTo(ExifOrientation.TOP_LEFT);
		}
	}

	/**
	 * A segment that ends after the value can give the orientation or none, by the fields of the directory that it
	 * holds; it never gives another orientation or an exception.
	 */
	@ParameterizedTest
	@MethodSource("byteOrders")
	void ofGivesTopLeftOrTheOrientationWhenTheSegmentEndsAtAnyByte(ByteOrder byteOrder) {
		byte[] segment = ImageFiles.exif(byteOrder, 6);
		for (int length = 0; length < segment.length; length++) {
			byte[] start = Arrays.copyOf(segment, length);

			assertThat(ExifOrientation.of(start)).as("the orientation of the first %d bytes", length)
				.isIn(ExifOrientation.TOP_LEFT, ExifOrientation.RIGHT_TOP);
		}
	}

	/** Each byte of the segment in turn gets the value 00, 80 or FF: a damaged place, count, type or value. */
	@ParameterizedTest
	@MethodSource("byteOrders")
	void ofGivesAnOrientationWithoutAnExceptionWhenAnyByteOfTheSegmentIsDamaged(ByteOrder byteOrder) {
		byte[] segment = ImageFiles.exif(byteOrder, 6);
		for (int index = 0; index < segment.length; index++) {
			for (byte damaged : new byte[] { 0, (byte) 0x80, (byte) 0xFF }) {
				byte[] copy = segment.clone();
				copy[index] = damaged;

				assertThat(ExifOrientation.of(copy)).as("the orientation with the byte %02X at the index %d", damaged,
						index)
					.isNotNull();
			}
		}
	}

	static Stream<ByteOrder> byteOrders() {
		return Stream.of(ByteOrder.BIG_ENDIAN, ByteOrder.LITTLE_ENDIAN);
	}

	/**
	 * @param shown the image as it shows, row by row, with the letters of the stored image {@value #STORED}
	 */
	@ParameterizedTest(name = "{0} shows {1}")
	@MethodSource("shownImages")
	void uprightGivesTheImageAsItShowsWhenTheOrientationTurnsOrMirrorsIt(ExifOrientation orientation, String shown) {
		BufferedImage upright = orientation.upright(image(STORED));

		assertThat(layoutOf(upright)).isEqualTo(shown);
	}

	/**
	 * The shown image of each orientation, from the definition of the value: the side of the shown image where row 0
	 * and column 0 of the stored image go.
	 */
	static Stream<Arguments> shownImages() {
		return Stream.of(arguments(ExifOrientation.TOP_LEFT, "ABC/DEF"),
				arguments(ExifOrientation.TOP_RIGHT, "CBA/FED"),
				arguments(ExifOrientation.BOTTOM_RIGHT, "FED/CBA"),
				arguments(ExifOrientation.BOTTOM_LEFT, "DEF/ABC"),
				arguments(ExifOrientation.LEFT_TOP, "AD/BE/CF"),
				arguments(ExifOrientation.RIGHT_TOP, "DA/EB/FC"),
				arguments(ExifOrientation.RIGHT_BOTTOM, "FC/EB/DA"),
				arguments(ExifOrientation.LEFT_BOTTOM, "CF/BE/AD"));
	}

	/** @return an image whose rows are the parts of the layout between the slashes, each letter 1 pixel */
	private static BufferedImage image(String layout) {
		String[] rows = layout.split("/");
		BufferedImage image = new BufferedImage(rows[0].length(), rows.length, BufferedImage.TYPE_INT_RGB);
		for (int y = 0; y < rows.length; y++) {
			for (int x = 0; x < rows[y].length(); x++) {
				image.setRGB(x, y, COLOURS[LETTERS.indexOf(rows[y].charAt(x))]);
			}
		}
		return image;
	}

	/** @return the rows of the image with a slash between them, each pixel as its letter, or ? for another colour */
	private static String layoutOf(BufferedImage image) {
		StringBuilder layout = new StringBuilder();
		for (int y = 0; y < image.getHeight(); y++) {
			if (y > 0) {
				layout.append('/');
			}
			for (int x = 0; x < image.getWidth(); x++) {
				layout.append(letterOf(image.getRGB(x, y) & 0xFFFFFF));
			}
		}
		return layout.toString();
	}

	private static char letterOf(int rgb) {
		for (int i = 0; i < COLOURS.length; i++) {
			if (COLOURS[i] == rgb) {
				return LETTERS.charAt(i);
			}
		}
		return '?';
	}

}
