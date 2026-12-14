package io.opencelium.core.icon.image;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.zip.CRC32;

import org.junit.jupiter.api.Test;

import io.opencelium.core.testsupport.fixture.ImageFiles;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The EXIF orientation in the header of an image file. The header of a JPEG file takes it from the first APP1 segment
 * with EXIF data, wherever that segment stands among the segments of the file, so a photo that has an XMP segment before
 * its EXIF segment still turns. The EXIF chunk of a PNG file does not turn the image.
 */
class ImageHeaderTest {

	/** The marker of an APP1 segment of a JPEG file. */
	private static final int APP1 = 0xE1;

	/** The length of the start marker of a JPEG file. */
	private static final int JPEG_START_LENGTH = 2;

	/** The end of the header of a PNG file: the signature and the chunk {@code IHDR} with its 13 bytes of data. */
	private static final int END_OF_PNG_HEADER = 33;

	@Test
	void ofGivesTheOrientationWhenAnXmpSegmentComesBeforeTheExifSegment() {
		byte[] xmp = "http://ns.adobe.com/xap/1.0/\0<x:xmpmeta xmlns:x=\"adobe:ns:meta/\"/>"
			.getBytes(StandardCharsets.UTF_8);
		byte[] file = withSegmentAtTheStart(ImageFiles.photo(100, 50, 6), APP1, xmp);

		assertThat(ImageHeader.of(file).orElseThrow().orientation()).isEqualTo(ExifOrientation.RIGHT_TOP);
	}

	@Test
	void ofGivesTheOrientationOfTheFirstExifSegmentWhenTheFileHasTwo() {
		byte[] firstInTheFile = ImageFiles.exif(ByteOrder.BIG_ENDIAN, 3);
		byte[] file = withSegmentAtTheStart(ImageFiles.photo(100, 50, 6), APP1, firstInTheFile);

		assertThat(ImageHeader.of(file).orElseThrow().orientation()).isEqualTo(ExifOrientation.BOTTOM_RIGHT);
	}

	@Test
	void ofGivesTopLeftWhenTheJpegHasNoExifSegment() {
		assertThat(ImageHeader.of(ImageFiles.jpeg(100, 50)).orElseThrow().orientation())
			.isEqualTo(ExifOrientation.TOP_LEFT);
	}

	@Test
	void ofGivesTopLeftWhenThePngHasAnExifChunkWithTheOrientation6() {
		byte[] exif = ImageFiles.exif(ByteOrder.BIG_ENDIAN, 6);
		byte[] chunk = exifChunk(Arrays.copyOfRange(exif, ImageFiles.EXIF_TIFF_START, exif.length));
		byte[] png = ImageFiles.png(100, 50);
		ByteArrayOutputStream file = new ByteArrayOutputStream();
		file.write(png, 0, END_OF_PNG_HEADER);
		file.writeBytes(chunk);
		file.write(png, END_OF_PNG_HEADER, png.length - END_OF_PNG_HEADER);

		assertThat(ImageFiles.chunkTypesOf(file.toByteArray())).contains("eXIf");
		assertThat(ImageHeader.of(file.toByteArray()).orElseThrow().orientation()).isEqualTo(ExifOrientation.TOP_LEFT);
	}

	/** @return the JPEG file with a segment of the marker and the data right after its start marker */
	private static byte[] withSegmentAtTheStart(byte[] jpeg, int marker, byte[] data) {
		int length = 2 + data.length;
		ByteArrayOutputStream file = new ByteArrayOutputStream();
		file.write(jpeg, 0, JPEG_START_LENGTH);
		file.writeBytes(new byte[] { (byte) 0xff, (byte) marker, (byte) (length >> 8), (byte) length });
		file.writeBytes(data);
		file.write(jpeg, JPEG_START_LENGTH, jpeg.length - JPEG_START_LENGTH);
		return file.toByteArray();
	}

	/** @return the PNG chunk {@code eXIf} with the TIFF structure of EXIF data as its data */
	private static byte[] exifChunk(byte[] tiff) {
		byte[] type = "eXIf".getBytes(StandardCharsets.US_ASCII);
		CRC32 crc = new CRC32();
		crc.update(type);
		crc.update(tiff);
		return ByteBuffer.allocate(12 + tiff.length).putInt(tiff.length).put(type).put(tiff).putInt((int) crc.getValue())
			.array();
	}

}
