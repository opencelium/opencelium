package io.opencelium.core.testsupport.fixture;

import java.awt.color.ColorSpace;
import java.awt.color.ICC_Profile;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.OptionalInt;
import java.util.zip.CRC32;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageTypeSpecifier;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.metadata.IIOMetadata;
import javax.imageio.metadata.IIOMetadataNode;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.ImageOutputStream;
import javax.imageio.stream.MemoryCacheImageInputStream;
import javax.imageio.stream.MemoryCacheImageOutputStream;

import org.w3c.dom.Node;

/**
 * Image files for the tests of the icons. The PNG, JPEG and GIF files come from the image I/O of the JDK, in memory:
 * the fixture writes no file and no cache file to a disk. The colour of each pixel comes from its position and from a
 * shade, so that 2 images of 1 size with different shades are different files. The other files are bytes that the
 * fixture writes itself: an SVG text, the start of a WebP file, a PNG with only its header, a JPEG whose header declares
 * another size, a JPEG with a hidden frame header, a progressive JPEG with a number of scans, damaged files, a JPEG that
 * ends in its scan data and a PNG of an exact file size. The JDK writes no JPEG with CMYK colours, so that file is a
 * small file of the test resources.
 * <p>
 * A photo is a JPEG file of 4 quadrants in 4 colours ({@link Quadrant}), so that a test sees where each quadrant of the
 * stored image shows, with EXIF data as a camera writes them: the camera make, the orientation and a GPS position. The
 * fixture also adds metadata to a PNG file, a colour profile to a JPEG file, and a compressed chunk that inflates to a
 * large size to a PNG file. The image I/O writes no animated PNG, so the fixture writes the chunks of the animation
 * itself, around the pixel data that the image I/O writes for each frame.
 */
public final class ImageFiles {

	/** The text in the metadata of the test files: the camera make of the EXIF data and the comment of a PNG file. */
	public static final String METADATA_TEXT = "OpenCelium test camera";

	/** The index of the TIFF structure in EXIF data, after the identifier {@code Exif} and 2 bytes 00. */
	public static final int EXIF_TIFF_START = 6;

	/** The chunk types of a PNG file that hold metadata: EXIF data, texts, a colour profile and a time. */
	public static final List<String> METADATA_CHUNK_TYPES = List.of("eXIf", "tEXt", "zTXt", "iTXt", "iCCP", "tIME");

	/** The chunk types of an animated PNG file that the fixture writes. */
	public static final List<String> ANIMATION_CHUNK_TYPES = List.of("acTL", "fcTL", "fdAT");

	/** The 4 quadrants of a photo, each with its own colour. */
	public enum Quadrant {

		TOP_LEFT(0xE02020), TOP_RIGHT(0x20C020), BOTTOM_LEFT(0x2040E0), BOTTOM_RIGHT(0xE0E020);

		private final int rgb;

		Quadrant(int rgb) {
			this.rgb = rgb;
		}

		/** @return the colour of the quadrant, as RGB without alpha */
		public int rgb() {
			return rgb;
		}

	}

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

	/** The marker of a segment of Huffman tables of a JPEG file. */
	private static final int JPEG_HUFFMAN_MARKER = 0xC4;

	/** The end marker of a JPEG file. */
	private static final int JPEG_END_MARKER = 0xD9;

	/** The first and the last restart marker of a JPEG file, which can stand inside scan data. */
	private static final int JPEG_FIRST_RESTART_MARKER = 0xD0;

	private static final int JPEG_LAST_RESTART_MARKER = 0xD7;

	/** The bytes at the start of a JPEG file: the start marker. */
	private static final int JPEG_START_LENGTH = 2;

	/** The marker of the segment that sets the restart interval of a JPEG file. */
	private static final int JPEG_RESTART_INTERVAL_MARKER = 0xDD;

	/** A reserved marker code of JPEG, which no JPEG writer uses. */
	private static final byte RESERVED_MARKER = 0x05;

	/** A byte that is no marker, to pad hidden segments. */
	private static final int PADDING_BYTE = 0x01;

	/** The largest length of a segment whose 2 bytes are not {@code FF}. */
	private static final int MAX_HIDING_LENGTH = 0xFEFF;

	/** The name of the native metadata format of the JPEG writer of the image I/O. */
	private static final String JPEG_METADATA_FORMAT = "javax_imageio_jpeg_image_1.0";

	/**
	 * The size of the visible frame header of {@link #jpegWithHiddenFrameHeader}, and of the grey image of its hidden
	 * part before the patch of the size.
	 */
	private static final int VISIBLE_SIZE = 100;

	private static final int HIDDEN_IMAGE_SIZE = 16;

	/**
	 * The length of a damaged file: a PNG file of {@link #damagedPng()} ends in its pixel data, and a JPEG file of
	 * {@link #damagedJpeg()} ends in its header segments, before the frame header.
	 */
	private static final int DAMAGED_LENGTH = 100;

	/** The marker of the JFIF header, the first segment of a JPEG file of the image I/O. */
	private static final int JPEG_APP0_MARKER = 0xE0;

	/** The marker of an APP1 segment of a JPEG file, which holds the EXIF data of a photo. */
	private static final int JPEG_APP1_MARKER = 0xE1;

	/** The marker of an APP2 segment of a JPEG file, which holds a colour profile. */
	private static final int JPEG_APP2_MARKER = 0xE2;

	/** The largest number of data bytes of a JPEG segment: its 2 bytes of length count in the length too. */
	private static final int MAX_SEGMENT_DATA = 0xFFFF - 2;

	/** The identifier of EXIF data at the start of an APP1 segment. */
	private static final byte[] EXIF_IDENTIFIER = { 'E', 'x', 'i', 'f', 0, 0 };

	/** The identifier of a colour profile at the start of an APP2 segment. */
	private static final byte[] ICC_IDENTIFIER = "ICC_PROFILE\0".getBytes(StandardCharsets.US_ASCII);

	/** The byte order, the number 42 and the place of the first directory. */
	private static final int TIFF_HEADER_LENGTH = 8;

	/** The tag, the type, the number of values and the value or its place. */
	private static final int TIFF_FIELD_LENGTH = 12;

	private static final int TAG_MAKE = 271;

	private static final int TAG_ORIENTATION = 274;

	private static final int TAG_GPS_DIRECTORY = 34853;

	private static final int TAG_GPS_LATITUDE_REF = 1;

	private static final int TAG_GPS_LATITUDE = 2;

	private static final int TAG_GPS_LONGITUDE_REF = 3;

	private static final int TAG_GPS_LONGITUDE = 4;

	private static final int GPS_FIELDS = 4;

	private static final int TYPE_ASCII = 2;

	private static final int TYPE_SHORT = 3;

	private static final int TYPE_LONG = 4;

	private static final int TYPE_RATIONAL = 5;

	/** 2 numbers of 4 bytes: the numerator and the denominator. */
	private static final int RATIONAL_LENGTH = 8;

	/** The colour of the second frame of an animated PNG file: white, the colour of no quadrant. */
	private static final int SECOND_FRAME_RGB = 0xFFFFFF;

	/** The colour of the opaque half of a PNG file with an alpha channel, as ARGB. */
	private static final int OPAQUE_RED = 0xFFE02020;

	private static final int MEGABYTE = 1_048_576;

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
		return withFrameSize(jpeg(16, 16), width, height);
	}

	/**
	 * A JPEG file with 2 frame headers. Its first segment after the start marker has the bytes {@code FF 00} in the
	 * place of a marker, and a length: a walk over the segments by their lengths skips it. The JPEG decoder of the JDK
	 * reads {@code FF 00} as no marker and finds the segments inside it: a grey JPEG file of 16 × 16 pixels whose
	 * frame header declares the hidden size. After that segment comes a whole RGB JPEG file of 100 × 100 pixels, whose
	 * frame header a walk over the segments finds.
	 *
	 * @return a file whose frame header for a walk over the segments declares 100 × 100 pixels, and whose frame header
	 *         for the decoder declares the hidden size
	 */
	public static byte[] jpegWithHiddenFrameHeader(int hiddenWidth, int hiddenHeight) {
		byte[] hidden = withFrameSize(encode(greyImage(HIDDEN_IMAGE_SIZE, HIDDEN_IMAGE_SIZE), "jpeg"), hiddenWidth,
				hiddenHeight);
		byte[] visible = jpeg(VISIBLE_SIZE, VISIBLE_SIZE);
		int hiddenLength = hidden.length - JPEG_START_LENGTH;
		int segmentLength = 2 + hiddenLength;
		ByteArrayOutputStream file = new ByteArrayOutputStream();
		file.write(visible, 0, JPEG_START_LENGTH);
		file.writeBytes(new byte[] { (byte) 0xff, 0, (byte) (segmentLength >> 8), (byte) segmentLength });
		file.write(hidden, JPEG_START_LENGTH, hiddenLength);
		file.write(visible, JPEG_START_LENGTH, visible.length - JPEG_START_LENGTH);
		return file.toByteArray();
	}

	/**
	 * A progressive JPEG file of the image I/O, with its last scan repeated: the JPEG decoder of the JDK reads a
	 * repeated scan with a warning. A copy of the last scan also holds the segment of Huffman tables right before it,
	 * when the file has one there.
	 *
	 * @param scans the number of scans of the file, each 1 start-of-scan segment; at least the number of scans of the
	 *              progressive file of the image I/O
	 * @return a JPEG file of the size with exactly that number of scans
	 */
	public static byte[] jpegWithScans(int width, int height, int scans) {
		byte[] jpeg = progressiveJpeg(width, height);
		List<JpegSegment> segments = segmentsOf(jpeg);
		int lastScan = lastScanIndex(segments);
		int ownScans = scanCount(segments);
		if (scans < ownScans) {
			throw new IllegalArgumentException("The progressive JPEG file has " + ownScans + " scans, more than " + scans
					+ ".");
		}
		JpegSegment scan = segments.get(lastScan);
		int copyStart = startWithHuffmanTables(segments, lastScan);
		ByteArrayOutputStream file = new ByteArrayOutputStream();
		file.write(jpeg, 0, scan.end());
		for (int copy = ownScans; copy < scans; copy++) {
			file.write(jpeg, copyStart, scan.end() - copyStart);
		}
		file.write(jpeg, scan.end(), jpeg.length - scan.end());
		byte[] result = file.toByteArray();
		if (scanCount(segmentsOf(result)) != scans) {
			throw new IllegalStateException("The JPEG file does not have " + scans + " scans.");
		}
		return result;
	}

	/**
	 * A progressive JPEG file of the image I/O with scans that a walk over the segments by their lengths does not see.
	 * Before the end marker, the file has 1 more scan with a restart interval: a segment that sets the restart interval
	 * to 1, the Huffman tables and the header of the last scan, and as its scan data the reserved marker code
	 * {@code 05} with a length. A walk over the segments jumps over that length. In the scan data of a scan with a
	 * restart interval, the JPEG decoder of the JDK discards a reserved marker code and searches on byte by byte, so it
	 * finds the segments behind it: a segment that sets the restart interval to 0, and the copies of the last scan,
	 * each with the Huffman tables before it. Padding bytes {@code 01} keep each byte of the length from {@code FF}.
	 *
	 * @param hiddenScans the number of copies of the last scan behind the reserved marker code
	 * @return a JPEG file of the size whose decoder runs more scans than a walk over its segments finds
	 * @throws IllegalArgumentException when the copies do not fit in the length of 1 segment
	 * @throws IllegalStateException    when a walk over the segments by their lengths finds a hidden scan
	 */
	public static byte[] jpegWithScansBehindAReservedMarker(int width, int height, int hiddenScans) {
		byte[] jpeg = progressiveJpeg(width, height);
		List<JpegSegment> segments = segmentsOf(jpeg);
		int lastScan = lastScanIndex(segments);
		JpegSegment scan = segments.get(lastScan);
		int copyStart = startWithHuffmanTables(segments, lastScan);
		int scanHeaderEnd = scan.start() + 2 + lengthOf(jpeg, scan.start());
		ByteArrayOutputStream behindTheMarker = new ByteArrayOutputStream();
		behindTheMarker.writeBytes(restartInterval(0));
		for (int copy = 0; copy < hiddenScans; copy++) {
			behindTheMarker.write(jpeg, copyStart, scan.end() - copyStart);
		}
		int length = 2 + behindTheMarker.size();
		if ((length & 0xff) == 0xff) {
			behindTheMarker.write(PADDING_BYTE);
			length++;
		}
		if (length > MAX_HIDING_LENGTH) {
			throw new IllegalArgumentException("The " + hiddenScans + " copies of the last scan need the length "
					+ length + ", more than " + MAX_HIDING_LENGTH + ".");
		}
		int end = endMarkerStart(segments);
		ByteArrayOutputStream file = new ByteArrayOutputStream();
		file.write(jpeg, 0, end);
		file.writeBytes(restartInterval(1));
		file.write(jpeg, copyStart, scanHeaderEnd - copyStart);
		file.writeBytes(new byte[] { (byte) 0xff, RESERVED_MARKER, (byte) (length >> 8), (byte) length });
		file.writeBytes(behindTheMarker.toByteArray());
		file.write(jpeg, end, jpeg.length - end);
		byte[] result = file.toByteArray();
		int visibleScans = scanCount(segments) + 1;
		if (scanCount(segmentsOf(result)) != visibleScans) {
			throw new IllegalStateException("A walk over the segments of the JPEG file does not find " + visibleScans
					+ " scans.");
		}
		return result;
	}

	/**
	 * @return a baseline JPEG file of the size of the image I/O with the segment {@code FF 05 00 02} before its end
	 *         marker: the reserved marker code {@code 05} with a length and no data
	 */
	public static byte[] jpegWithReservedMarker(int width, int height) {
		byte[] jpeg = jpeg(width, height);
		int end = endMarkerStart(segmentsOf(jpeg));
		ByteArrayOutputStream file = new ByteArrayOutputStream();
		file.write(jpeg, 0, end);
		file.writeBytes(new byte[] { (byte) 0xff, RESERVED_MARKER, 0, 2 });
		file.write(jpeg, end, jpeg.length - end);
		return file.toByteArray();
	}

	/**
	 * A baseline JPEG file of the image I/O with the restart interval 1: a restart marker {@code FF D0} to
	 * {@code FF D7} follows each unit of the scan data.
	 *
	 * @return a JPEG file of the size whose scan data holds restart markers
	 * @throws IllegalStateException when the scan data of the image I/O holds no restart marker
	 */
	public static byte[] jpegWithRestartMarkers(int width, int height) {
		BufferedImage image = image(width, height, 0);
		ImageWriter writer = ImageIO.getImageWritersByFormatName("jpeg").next();
		ByteArrayOutputStream file = new ByteArrayOutputStream();
		try (ImageOutputStream out = new MemoryCacheImageOutputStream(file)) {
			ImageWriteParam param = writer.getDefaultWriteParam();
			IIOMetadata metadata = writer.getDefaultImageMetadata(new ImageTypeSpecifier(image), param);
			IIOMetadataNode root = (IIOMetadataNode) metadata.getAsTree(JPEG_METADATA_FORMAT);
			Node markerSequence = root.getElementsByTagName("markerSequence").item(0);
			IIOMetadataNode restartInterval = new IIOMetadataNode("dri");
			restartInterval.setAttribute("interval", "1");
			markerSequence.insertBefore(restartInterval, root.getElementsByTagName("sof").item(0));
			metadata.setFromTree(JPEG_METADATA_FORMAT, root);
			writer.setOutput(out);
			writer.write(null, new IIOImage(image, null, metadata), param);
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
		finally {
			writer.dispose();
		}
		byte[] jpeg = file.toByteArray();
		if (!hasRestartMarker(jpeg, segmentsOf(jpeg))) {
			throw new IllegalStateException("The scan data of the JPEG file holds no restart marker.");
		}
		return jpeg;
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

	/**
	 * A JPEG file as a camera writes it: the 4 quadrants of the size, and the EXIF data of
	 * {@link #exif(ByteOrder, int)} in big-endian order, with the camera make, the orientation and a GPS position.
	 *
	 * @param orientation the value of the EXIF orientation of the stored image
	 */
	public static byte[] photo(int width, int height, int orientation) {
		return photo(width, height, exif(ByteOrder.BIG_ENDIAN, orientation));
	}

	/**
	 * @param exif the data of the APP1 segment, after its marker and its length
	 * @return a JPEG file of the 4 quadrants of the size, with the APP1 segment right after the JFIF header
	 */
	public static byte[] photo(int width, int height, byte[] exif) {
		return withSegmentAfterTheJfifHeader(encode(quadrants(width, height), "jpeg"), JPEG_APP1_MARKER, exif);
	}

	/**
	 * The EXIF data of a photo, as the data of an APP1 segment of a JPEG file: the identifier {@code Exif} with 2 bytes
	 * 00, and a TIFF structure in the byte order from {@link #EXIF_TIFF_START} on. The first directory starts right
	 * after the TIFF header and holds 3 fields in the order of their tags: the camera make {@link #METADATA_TEXT} (tag
	 * 271), the orientation as 1 SHORT (tag 274), and the place of the GPS directory (tag 34853). The GPS directory
	 * holds a latitude and a longitude.
	 *
	 * @param orientation the value of the orientation field; a value outside 1 to 8 goes into the field as it is
	 */
	public static byte[] exif(ByteOrder byteOrder, int orientation) {
		return exif(byteOrder, OptionalInt.of(orientation));
	}

	/** @return the EXIF data of {@link #exif(ByteOrder, int)} without the orientation field */
	public static byte[] exifWithoutOrientation(ByteOrder byteOrder) {
		return exif(byteOrder, OptionalInt.empty());
	}

	/**
	 * @param grey the value of each of the 3 channels of each stored pixel, 0 to 255
	 * @return a JPEG file of the size in 1 grey, with the colour profile of linear RGB of the JDK in an APP2 segment
	 *         after the JFIF header: the stored values are linear light, not sRGB
	 */
	public static byte[] jpegWithLinearRgbProfile(int width, int height, int grey) {
		ByteArrayOutputStream segment = new ByteArrayOutputStream();
		segment.writeBytes(ICC_IDENTIFIER);
		// The profile is the first of 1 segment.
		segment.write(1);
		segment.write(1);
		segment.writeBytes(ICC_Profile.getInstance(ColorSpace.CS_LINEAR_RGB).getData());
		BufferedImage image = plainImage(width, height, grey << 16 | grey << 8 | grey);
		return withSegmentAfterTheJfifHeader(encode(image, "jpeg"), JPEG_APP2_MARKER, segment.toByteArray());
	}

	/**
	 * An animated PNG file of 2 frames of the size. The default image is the first frame and shows the 4 quadrants; the
	 * second frame is white. The file has the chunks of {@link #ANIMATION_CHUNK_TYPES}.
	 */
	public static byte[] animatedPng(int width, int height) {
		byte[] first = encode(quadrants(width, height), "png");
		byte[] secondData = imageDataOf(encode(plainImage(width, height, SECOND_FRAME_RGB), "png"));
		ByteArrayOutputStream file = new ByteArrayOutputStream();
		file.write(first, 0, END_OF_PNG_HEADER);
		// 2 frames, played without an end.
		file.writeBytes(chunk("acTL", ByteBuffer.allocate(8).putInt(2).putInt(0).array()));
		file.writeBytes(chunk("fcTL", frameControl(0, width, height)));
		file.writeBytes(chunk("IDAT", imageDataOf(first)));
		file.writeBytes(chunk("fcTL", frameControl(1, width, height)));
		file.writeBytes(chunk("fdAT", ByteBuffer.allocate(4 + secondData.length).putInt(2).put(secondData).array()));
		file.writeBytes(chunk("IEND", new byte[0]));
		return file.toByteArray();
	}

	/** @return a PNG file of the size with an alpha channel: the left half is transparent, the right half opaque red */
	public static byte[] transparentPng(int width, int height) {
		BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
		for (int y = 0; y < height; y++) {
			for (int x = width / 2; x < width; x++) {
				image.setRGB(x, y, OPAQUE_RED);
			}
		}
		return encode(image, "png");
	}

	/**
	 * A PNG file of the size with the metadata that a photo can carry, each in a chunk after the header chunk: a text
	 * {@code tEXt} with the comment {@link #METADATA_TEXT}, a colour profile {@code iCCP} of linear RGB, and EXIF data
	 * {@code eXIf} with the camera make and the GPS position of {@link #exif(ByteOrder, int)}.
	 */
	public static byte[] pngWithMetadata(int width, int height) {
		ByteArrayOutputStream text = new ByteArrayOutputStream();
		text.writeBytes("Comment\0".getBytes(StandardCharsets.ISO_8859_1));
		text.writeBytes(METADATA_TEXT.getBytes(StandardCharsets.ISO_8859_1));
		byte[] exif = exif(ByteOrder.BIG_ENDIAN, 1);
		byte[] profile = compressedChunkData("linear", deflated(ICC_Profile.getInstance(ColorSpace.CS_LINEAR_RGB)
			.getData(), 1));
		return withChunksAfterTheHeader(png(width, height), chunk("tEXt", text.toByteArray()),
				chunk("iCCP", profile), chunk("eXIf", Arrays.copyOfRange(exif, EXIF_TIFF_START, exif.length)));
	}

	/**
	 * @param chunkType         {@code zTXt} for a compressed text, or {@code iCCP} for a colour profile
	 * @param inflatedMegabytes the size of the compressed data after an inflate: zeros, which compress to about 1 byte of
	 *                          1000
	 * @return a PNG file of the size with the compressed chunk right after the header chunk
	 */
	public static byte[] pngWithCompressedChunk(int width, int height, String chunkType, int inflatedMegabytes) {
		if (!chunkType.equals("zTXt") && !chunkType.equals("iCCP")) {
			throw new IllegalArgumentException("The chunk type " + chunkType + " is not zTXt or iCCP.");
		}
		byte[] data = compressedChunkData("large", deflated(new byte[MEGABYTE], inflatedMegabytes));
		return withChunksAfterTheHeader(png(width, height), chunk(chunkType, data));
	}

	/** @return the types of the chunks of a PNG file, in their order */
	public static List<String> chunkTypesOf(byte[] png) {
		return chunksOf(png).stream().map(PngChunk::type).toList();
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

	private static BufferedImage greyImage(int width, int height) {
		BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_BYTE_GRAY);
		for (int y = 0; y < height; y++) {
			for (int x = 0; x < width; x++) {
				int grey = (x + y) * 255 / (width + height);
				image.setRGB(x, y, (grey << 16) | (grey << 8) | grey);
			}
		}
		return image;
	}

	/** @return an image of the size whose 4 quadrants have the colours of {@link Quadrant} */
	private static BufferedImage quadrants(int width, int height) {
		BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
		for (int y = 0; y < height; y++) {
			boolean top = y < height / 2;
			for (int x = 0; x < width; x++) {
				boolean left = x < width / 2;
				Quadrant quadrant = top ? (left ? Quadrant.TOP_LEFT : Quadrant.TOP_RIGHT)
						: (left ? Quadrant.BOTTOM_LEFT : Quadrant.BOTTOM_RIGHT);
				image.setRGB(x, y, quadrant.rgb());
			}
		}
		return image;
	}

	/** @return an image of the size in 1 colour, given as RGB */
	private static BufferedImage plainImage(int width, int height, int rgb) {
		BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
		for (int y = 0; y < height; y++) {
			for (int x = 0; x < width; x++) {
				image.setRGB(x, y, rgb);
			}
		}
		return image;
	}

	/**
	 * The EXIF data of {@link #exif(ByteOrder, int)}: the first directory, the camera make, the GPS directory and the 6
	 * numbers of the GPS position, in this order. Each place in the structure counts from the start of the TIFF header.
	 */
	private static byte[] exif(ByteOrder byteOrder, OptionalInt orientation) {
		byte[] make = (METADATA_TEXT + "\0").getBytes(StandardCharsets.US_ASCII);
		int fields = orientation.isPresent() ? 3 : 2;
		int makeAt = TIFF_HEADER_LENGTH + directoryLength(fields);
		// A value of the structure starts at an even place.
		int gpsAt = makeAt + make.length + make.length % 2;
		int latitudeAt = gpsAt + directoryLength(GPS_FIELDS);
		int longitudeAt = latitudeAt + 3 * RATIONAL_LENGTH;
		ByteBuffer tiff = ByteBuffer.allocate(longitudeAt + 3 * RATIONAL_LENGTH).order(byteOrder);
		tiff.put((byteOrder == ByteOrder.BIG_ENDIAN ? "MM" : "II").getBytes(StandardCharsets.US_ASCII));
		tiff.putShort((short) 42).putInt(TIFF_HEADER_LENGTH);
		tiff.putShort((short) fields);
		field(tiff, TAG_MAKE, TYPE_ASCII, make.length, makeAt);
		if (orientation.isPresent()) {
			// A SHORT value fills the first 2 of the 4 bytes of the value.
			tiff.putShort((short) TAG_ORIENTATION).putShort((short) TYPE_SHORT).putInt(1)
				.putShort((short) orientation.getAsInt()).putShort((short) 0);
		}
		field(tiff, TAG_GPS_DIRECTORY, TYPE_LONG, 1, gpsAt);
		tiff.putInt(0);
		tiff.put(make);
		tiff.position(gpsAt);
		tiff.putShort((short) GPS_FIELDS);
		field(tiff, TAG_GPS_LATITUDE_REF, TYPE_ASCII, 2, 'N' << 24);
		field(tiff, TAG_GPS_LATITUDE, TYPE_RATIONAL, 3, latitudeAt);
		field(tiff, TAG_GPS_LONGITUDE_REF, TYPE_ASCII, 2, 'E' << 24);
		field(tiff, TAG_GPS_LONGITUDE, TYPE_RATIONAL, 3, longitudeAt);
		tiff.putInt(0);
		// The degrees, the minutes and the seconds of 50° 6' 43.21" N and 8° 41' 12.34" E.
		tiff.putInt(50).putInt(1).putInt(6).putInt(1).putInt(4321).putInt(100);
		tiff.putInt(8).putInt(1).putInt(41).putInt(1).putInt(1234).putInt(100);
		ByteArrayOutputStream segment = new ByteArrayOutputStream();
		segment.writeBytes(EXIF_IDENTIFIER);
		segment.writeBytes(tiff.array());
		return segment.toByteArray();
	}

	/**
	 * Writes 1 field of a TIFF directory. An ASCII value of 2 characters fills the first 2 bytes of the 4 bytes of the
	 * value, so it is given here as a number whose first byte in big-endian order is the character.
	 */
	private static void field(ByteBuffer tiff, int tag, int type, int count, int valueOrPlace) {
		tiff.putShort((short) tag).putShort((short) type).putInt(count);
		if (type == TYPE_ASCII && count <= 4) {
			tiff.put(ByteBuffer.allocate(4).putInt(valueOrPlace).array());
		}
		else {
			tiff.putInt(valueOrPlace);
		}
	}

	/** @return the bytes of a TIFF directory with the number of fields: the count, the fields and the next place */
	private static int directoryLength(int fields) {
		return 2 + fields * TIFF_FIELD_LENGTH + 4;
	}

	/** @return the JPEG file with a new segment of the marker and the data right after its JFIF header */
	private static byte[] withSegmentAfterTheJfifHeader(byte[] jpeg, int marker, byte[] data) {
		if ((jpeg[JPEG_START_LENGTH + 1] & 0xff) != JPEG_APP0_MARKER) {
			throw new IllegalStateException("The JPEG file of the image I/O has no JFIF header.");
		}
		if (data.length > MAX_SEGMENT_DATA) {
			throw new IllegalArgumentException("The " + data.length + " bytes do not fit in 1 segment.");
		}
		int end = JPEG_START_LENGTH + 2 + lengthOf(jpeg, JPEG_START_LENGTH);
		int length = 2 + data.length;
		ByteArrayOutputStream file = new ByteArrayOutputStream();
		file.write(jpeg, 0, end);
		file.writeBytes(new byte[] { (byte) 0xff, (byte) marker, (byte) (length >> 8), (byte) length });
		file.writeBytes(data);
		file.write(jpeg, end, jpeg.length - end);
		return file.toByteArray();
	}

	/**
	 * @return the data of a chunk {@code fcTL} of an animated PNG file: the frame fills the image, shows for 1/10 s, and
	 *         replaces the frame before it
	 */
	private static byte[] frameControl(int sequenceNumber, int width, int height) {
		return ByteBuffer.allocate(26).putInt(sequenceNumber).putInt(width).putInt(height).putInt(0).putInt(0)
			.putShort((short) 1).putShort((short) 10).put((byte) 0).put((byte) 0).array();
	}

	/** @return the compressed pixel data of a PNG file: the data of its chunks {@code IDAT}, in their order */
	private static byte[] imageDataOf(byte[] png) {
		ByteArrayOutputStream data = new ByteArrayOutputStream();
		for (PngChunk chunk : chunksOf(png)) {
			if (chunk.type().equals("IDAT")) {
				data.write(png, chunk.dataStart(), chunk.length());
			}
		}
		return data.toByteArray();
	}

	/**
	 * A chunk of a PNG file.
	 *
	 * @param type      the 4 letters of the type
	 * @param dataStart the index of the first byte of the data
	 * @param length    the number of bytes of the data
	 */
	private record PngChunk(String type, int dataStart, int length) {

	}

	/** @return the chunks of a PNG file after its signature, in their order */
	private static List<PngChunk> chunksOf(byte[] png) {
		if (!isPng(png)) {
			throw new IllegalArgumentException("The file has no PNG signature.");
		}
		List<PngChunk> chunks = new ArrayList<>();
		int start = PNG_SIGNATURE.length;
		while (start + 8 <= png.length) {
			int length = ByteBuffer.wrap(png, start, 4).getInt();
			if (length < 0 || start + CHUNK_FRAME + length > png.length) {
				throw new IllegalArgumentException("The PNG file ends inside the chunk at the index " + start + ".");
			}
			chunks.add(new PngChunk(new String(png, start + 4, 4, StandardCharsets.US_ASCII), start + 8, length));
			start += CHUNK_FRAME + length;
		}
		return chunks;
	}

	/** @return the PNG file with the chunks right after its header chunk */
	private static byte[] withChunksAfterTheHeader(byte[] png, byte[]... chunks) {
		ByteArrayOutputStream file = new ByteArrayOutputStream();
		file.write(png, 0, END_OF_PNG_HEADER);
		for (byte[] chunk : chunks) {
			file.writeBytes(chunk);
		}
		file.write(png, END_OF_PNG_HEADER, png.length - END_OF_PNG_HEADER);
		return file.toByteArray();
	}

	/**
	 * @return the data of a chunk {@code zTXt} or {@code iCCP}: the name, a byte 0, the compression method 0 and the
	 *         compressed data
	 */
	private static byte[] compressedChunkData(String name, byte[] compressed) {
		ByteArrayOutputStream data = new ByteArrayOutputStream();
		data.writeBytes(name.getBytes(StandardCharsets.ISO_8859_1));
		data.write(0);
		data.write(0);
		data.writeBytes(compressed);
		return data.toByteArray();
	}

	/** @return the data, repeated the number of times, in the zlib form of PNG at the best compression */
	private static byte[] deflated(byte[] data, int repeats) {
		Deflater deflater = new Deflater(Deflater.BEST_COMPRESSION);
		ByteArrayOutputStream compressed = new ByteArrayOutputStream();
		try (DeflaterOutputStream zlib = new DeflaterOutputStream(compressed, deflater)) {
			for (int i = 0; i < repeats; i++) {
				zlib.write(data);
			}
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
		finally {
			deflater.end();
		}
		return compressed.toByteArray();
	}

	/** @return a progressive JPEG file of the image I/O, with the scans of its default script */
	private static byte[] progressiveJpeg(int width, int height) {
		ImageWriter writer = ImageIO.getImageWritersByFormatName("jpeg").next();
		ImageWriteParam param = writer.getDefaultWriteParam();
		param.setProgressiveMode(ImageWriteParam.MODE_DEFAULT);
		ByteArrayOutputStream file = new ByteArrayOutputStream();
		try (ImageOutputStream out = new MemoryCacheImageOutputStream(file)) {
			writer.setOutput(out);
			writer.write(null, new IIOImage(image(width, height, 0), null, null), param);
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
		finally {
			writer.dispose();
		}
		return file.toByteArray();
	}

	/**
	 * Patches the first baseline frame header of the JPEG file.
	 *
	 * @return the same array, whose frame header declares the size
	 */
	private static byte[] withFrameSize(byte[] jpeg, int width, int height) {
		for (int i = 0; i + 8 < jpeg.length; i++) {
			if ((jpeg[i] & 0xff) == 0xff && (jpeg[i + 1] & 0xff) == JPEG_FRAME_MARKER) {
				// The marker, the length of the segment and the precision come before the height and the width.
				ByteBuffer.wrap(jpeg, i + 5, 4).putShort((short) height).putShort((short) width);
				return jpeg;
			}
		}
		throw new IllegalStateException("The JPEG file of the image I/O has no baseline frame header.");
	}

	/**
	 * A segment of a JPEG file, from its marker to the next marker: the segment of a scan holds its scan data.
	 *
	 * @param marker the second byte of the marker
	 * @param start  the index of the marker
	 * @param end    the index after the segment
	 */
	private record JpegSegment(int marker, int start, int end) {

	}

	/** @return the segments of a JPEG file of the image I/O after its start marker, up to its end marker */
	private static List<JpegSegment> segmentsOf(byte[] jpeg) {
		List<JpegSegment> segments = new ArrayList<>();
		int i = JPEG_START_LENGTH;
		while (i + 1 < jpeg.length) {
			if ((jpeg[i] & 0xff) != 0xff) {
				throw new IllegalStateException("The JPEG file has no marker at the index " + i + ".");
			}
			int marker = jpeg[i + 1] & 0xff;
			if (marker == 0xff) {
				// A fill byte before a marker.
				i++;
				continue;
			}
			if (marker == JPEG_END_MARKER) {
				segments.add(new JpegSegment(marker, i, i + 2));
				break;
			}
			int end = i + 2 + lengthOf(jpeg, i);
			if (marker == JPEG_SCAN_MARKER) {
				end = endOfScanData(jpeg, end);
			}
			segments.add(new JpegSegment(marker, i, end));
			i = end;
		}
		return segments;
	}

	/** @return the length of the segment whose marker is at the index, with its 2 bytes of length */
	private static int lengthOf(byte[] jpeg, int markerStart) {
		return ((jpeg[markerStart + 2] & 0xff) << 8) | (jpeg[markerStart + 3] & 0xff);
	}

	/** @return the index of the first marker after the scan data that starts at the index */
	private static int endOfScanData(byte[] jpeg, int start) {
		for (int i = start; i + 1 < jpeg.length; i++) {
			int next = jpeg[i + 1] & 0xff;
			boolean restart = next >= JPEG_FIRST_RESTART_MARKER && next <= JPEG_LAST_RESTART_MARKER;
			if ((jpeg[i] & 0xff) == 0xff && next != 0 && !restart) {
				return i;
			}
		}
		return jpeg.length;
	}

	private static int scanCount(List<JpegSegment> segments) {
		return (int) segments.stream().filter(segment -> segment.marker() == JPEG_SCAN_MARKER).count();
	}

	/** @return the start of the scan at the index, or of the segment of Huffman tables right before it */
	private static int startWithHuffmanTables(List<JpegSegment> segments, int scanIndex) {
		JpegSegment scan = segments.get(scanIndex);
		JpegSegment before = scanIndex > 0 ? segments.get(scanIndex - 1) : null;
		return before != null && before.marker() == JPEG_HUFFMAN_MARKER ? before.start() : scan.start();
	}

	/** @return the index of the end marker of the JPEG file */
	private static int endMarkerStart(List<JpegSegment> segments) {
		JpegSegment last = segments.get(segments.size() - 1);
		if (last.marker() != JPEG_END_MARKER) {
			throw new IllegalStateException("The JPEG file has no end marker.");
		}
		return last.start();
	}

	/** @return the segment that sets the restart interval of a JPEG file to the number of units */
	private static byte[] restartInterval(int units) {
		return new byte[] { (byte) 0xff, (byte) JPEG_RESTART_INTERVAL_MARKER, 0, 4, (byte) (units >> 8),
				(byte) units };
	}

	/** @return {@code true} when the scan data of a scan of the JPEG file holds a restart marker */
	private static boolean hasRestartMarker(byte[] jpeg, List<JpegSegment> segments) {
		for (JpegSegment segment : segments) {
			if (segment.marker() != JPEG_SCAN_MARKER) {
				continue;
			}
			for (int i = segment.start() + 2; i + 1 < segment.end(); i++) {
				int next = jpeg[i + 1] & 0xff;
				if ((jpeg[i] & 0xff) == 0xff && next >= JPEG_FIRST_RESTART_MARKER && next <= JPEG_LAST_RESTART_MARKER) {
					return true;
				}
			}
		}
		return false;
	}

	private static int lastScanIndex(List<JpegSegment> segments) {
		for (int i = segments.size() - 1; i >= 0; i--) {
			if (segments.get(i).marker() == JPEG_SCAN_MARKER) {
				return i;
			}
		}
		throw new IllegalStateException("The JPEG file has no scan.");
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
