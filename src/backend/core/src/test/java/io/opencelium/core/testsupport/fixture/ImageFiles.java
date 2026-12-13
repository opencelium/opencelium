package io.opencelium.core.testsupport.fixture;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.zip.CRC32;

import javax.imageio.ImageIO;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.ImageOutputStream;
import javax.imageio.stream.MemoryCacheImageInputStream;
import javax.imageio.stream.MemoryCacheImageOutputStream;

/**
 * Image files for the tests of the icons. The PNG, JPEG and GIF files come from the image I/O of the JDK, in memory:
 * the fixture writes no file and no cache file to a disk. The colour of each pixel comes from its position and from a
 * shade, so that 2 images of 1 size with different shades are different files. The other files are bytes that the
 * fixture writes itself: an SVG text, the start of a WebP file, a PNG with only its header, a JPEG whose header declares
 * another size, damaged files, a JPEG that ends in its scan data and a PNG of an exact file size. The JDK writes no
 * JPEG with CMYK colours, so that file is a small file of the test resources.
 */
public final class ImageFiles {

	/** The 8 bytes at the start of each PNG file. */
	private static final byte[] PNG_SIGNATURE = { (byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1a, '\n' };

	/** The end of the header of a PNG file: the signature and the chunk {@code IHDR} with its 13 bytes of data. */
	private static final int END_OF_PNG_HEADER = 33;

	/** The bytes of a PNG chunk around its data: the length, the type and the CRC. */
	private static final int CHUNK_FRAME = 12;

	/**
	 * The type of a chunk that no PNG reader knows: an ancillary, private chunk that is safe to copy. A reader skips
	 * it, so it only makes the file larger.
	 */
	private static final String PADDING_CHUNK = "prVt";

	/** The marker of the frame header of a baseline JPEG file, which holds the height and the width. */
	private static final int JPEG_FRAME_MARKER = 0xC0;

	/** The marker of the start-of-scan segment of a JPEG file, after which the scan data starts. */
	private static final int JPEG_SCAN_MARKER = 0xDA;

	/**
	 * The length of a damaged file: a PNG file of {@link #damagedPng()} ends in its pixel data, and a JPEG file of
	 * {@link #damagedJpeg()} ends in its header segments, before the frame header.
	 */
	private static final int DAMAGED_LENGTH = 100;

	private ImageFiles() {
	}

	/** @return a PNG file of the size, with the shade 0 */
	public static byte[] png(int width, int height) {
		return png(width, height, 0);
	}

	/** @return a PNG file of the size; another shade gives another file */
	public static byte[] png(int width, int height, int shade) {
		return encode(image(width, height, shade), "png");
	}

	/** @return a JPEG file of the size, with RGB colours */
	public static byte[] jpeg(int width, int height) {
		return encode(image(width, height, 0), "jpeg");
	}

	/** @return a GIF file of the size */
	public static byte[] gif(int width, int height) {
		return encode(image(width, height, 0), "gif");
	}

	/** @return an SVG file of the size, as UTF-8 text */
	public static byte[] svg(int width, int height) {
		String svg = "<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"%d\" height=\"%d\">"
				+ "<rect width=\"%d\" height=\"%d\" fill=\"#4080c0\"/></svg>";
		return svg.formatted(width, height, width, height).getBytes(StandardCharsets.UTF_8);
	}

	/**
	 * @return the start of a WebP file of 1 × 1 pixel: the RIFF header with the form {@code WEBP} and the header of a
	 *         lossless image, without pixel data
	 */
	public static byte[] webp() {
		byte[] lossless = { 0x2f, 0, 0, 0, 0 };
		ByteBuffer webp = ByteBuffer.allocate(20 + lossless.length).order(ByteOrder.LITTLE_ENDIAN);
		webp.put("RIFF".getBytes(StandardCharsets.US_ASCII)).putInt(12 + lossless.length);
		webp.put("WEBP".getBytes(StandardCharsets.US_ASCII));
		webp.put("VP8L".getBytes(StandardCharsets.US_ASCII)).putInt(lossless.length).put(lossless);
		return webp.array();
	}

	/**
	 * @return the header of a PNG file of the size and its end chunk, without pixel data: a reader gets the size, and
	 *         a decode fails
	 */
	public static byte[] pngHeader(int width, int height) {
		ByteBuffer header = ByteBuffer.allocate(13).putInt(width).putInt(height);
		// 8 bits for each of the 3 channels of an RGB image, the standard compression and filter, no interlace.
		header.put((byte) 8).put((byte) 2).put((byte) 0).put((byte) 0).put((byte) 0);
		ByteArrayOutputStream file = new ByteArrayOutputStream();
		file.writeBytes(PNG_SIGNATURE);
		file.writeBytes(chunk("IHDR", header.array()));
		file.writeBytes(chunk("IEND", new byte[0]));
		return file.toByteArray();
	}

	/**
	 * @return a JPEG file with the pixel data of 16 × 16 pixels, whose frame header declares the size: a reader gets
	 *         the declared size
	 */
	public static byte[] jpegHeader(int width, int height) {
		byte[] jpeg = jpeg(16, 16);
		for (int i = 0; i + 8 < jpeg.length; i++) {
			if ((jpeg[i] & 0xff) == 0xff && (jpeg[i + 1] & 0xff) == JPEG_FRAME_MARKER) {
				// The marker, the length of the segment and the precision come before the height and the width.
				ByteBuffer.wrap(jpeg, i + 5, 4).putShort((short) height).putShort((short) width);
				return jpeg;
			}
		}
		throw new IllegalStateException("The JPEG file of the image I/O has no baseline frame header.");
	}

	/** @return a PNG file of 200 × 100 pixels that ends in its pixel data; its header is complete */
	public static byte[] damagedPng() {
		return Arrays.copyOf(png(200, 100), DAMAGED_LENGTH);
	}

	/** @return a JPEG file of 200 × 100 pixels that ends in its header segments, before the frame header */
	public static byte[] damagedJpeg() {
		return Arrays.copyOf(jpeg(200, 100), DAMAGED_LENGTH);
	}

	/**
	 * The file of a broken transfer: the decoder of the JDK reads it with a warning and fills the missing part of the
	 * image, and it throws no exception.
	 *
	 * @return a JPEG file of the size that ends in the middle of its scan data, after the start-of-scan segment and
	 *         without the end marker
	 */
	public static byte[] jpegCutInScanData(int width, int height) {
		byte[] jpeg = jpeg(width, height);
		for (int i = 0; i + 3 < jpeg.length; i++) {
			if ((jpeg[i] & 0xff) == 0xff && (jpeg[i + 1] & 0xff) == JPEG_SCAN_MARKER) {
				int startOfScanData = i + 2 + (((jpeg[i + 2] & 0xff) << 8) | (jpeg[i + 3] & 0xff));
				int endOfScanData = jpeg.length - 2;
				return Arrays.copyOf(jpeg, startOfScanData + (endOfScanData - startOfScanData) / 2);
			}
		}
		throw new IllegalStateException("The JPEG file of the image I/O has no start-of-scan segment.");
	}

	/** @return a JPEG file of 8 × 8 pixels with CMYK colours, from the test resources */
	public static byte[] cmykJpeg() {
		try (InputStream file = ImageFiles.class.getResourceAsStream("cmyk.jpg")) {
			if (file == null) {
				throw new IllegalStateException("The test resource cmyk.jpg is missing.");
			}
			return file.readAllBytes();
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

	/**
	 * @param fileSize the size of the file in bytes
	 * @return a PNG file of the size of the image with exactly {@code fileSize} bytes: a chunk that no reader knows
	 *         fills the file after the header, and the image is the image of {@link #png(int, int)}
	 */
	public static byte[] pngOfFileSize(int width, int height, int fileSize) {
		byte[] png = png(width, height);
		int padding = fileSize - png.length - CHUNK_FRAME;
		if (padding < 0) {
			throw new IllegalArgumentException("The PNG file has more than " + fileSize + " bytes without padding.");
		}
		ByteArrayOutputStream file = new ByteArrayOutputStream(fileSize);
		file.write(png, 0, END_OF_PNG_HEADER);
		file.writeBytes(chunk(PADDING_CHUNK, new byte[padding]));
		file.write(png, END_OF_PNG_HEADER, png.length - END_OF_PNG_HEADER);
		return file.toByteArray();
	}

	/** @return {@code true} when the file starts with the signature of a PNG file */
	public static boolean isPng(byte[] file) {
		return file.length >= PNG_SIGNATURE.length
				&& Arrays.equals(file, 0, PNG_SIGNATURE.length, PNG_SIGNATURE, 0, PNG_SIGNATURE.length);
	}

	/**
	 * @return the image of a file that the image I/O of the JDK reads, decoded in memory
	 * @throws AssertionError when the image I/O reads no image from the file
	 */
	public static BufferedImage read(byte[] file) {
		try {
			// The read closes the stream in memory, and it makes no cache file.
			ImageInputStream in = new MemoryCacheImageInputStream(new ByteArrayInputStream(file));
			BufferedImage image = ImageIO.read(in);
			if (image == null) {
				throw new AssertionError("The image I/O reads no image from the " + file.length + " bytes.");
			}
			return image;
		}
		catch (IOException ex) {
			throw new AssertionError("The image I/O cannot read the " + file.length + " bytes.", ex);
		}
	}

	private static BufferedImage image(int width, int height, int shade) {
		BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
		for (int y = 0; y < height; y++) {
			for (int x = 0; x < width; x++) {
				int red = x * 255 / width;
				int green = y * 255 / height;
				image.setRGB(x, y, (red << 16) | (green << 8) | (shade & 0xff));
			}
		}
		return image;
	}

	private static byte[] encode(BufferedImage image, String format) {
		ByteArrayOutputStream file = new ByteArrayOutputStream();
		try (ImageOutputStream out = new MemoryCacheImageOutputStream(file)) {
			if (!ImageIO.write(image, format, out)) {
				throw new IllegalStateException("The image I/O has no writer for " + format + ".");
			}
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
		return file.toByteArray();
	}

	private static byte[] chunk(String type, byte[] data) {
		byte[] typeBytes = type.getBytes(StandardCharsets.US_ASCII);
		CRC32 crc = new CRC32();
		crc.update(typeBytes);
		crc.update(data);
		return ByteBuffer.allocate(CHUNK_FRAME + data.length).putInt(data.length).put(typeBytes).put(data)
			.putInt((int) crc.getValue()).array();
	}

}
