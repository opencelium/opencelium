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
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.zip.CRC32;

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
