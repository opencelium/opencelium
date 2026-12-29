package io.opencelium.core.icon.image;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Optional;

/**
 * The header of an image file, read without a decode. The signature gives the format, whatever the media type says. The
 * size is the size that the frame header declares: a file can hold more pixel data than that.
 * <p>
 * A JPEG file is read as the decoder of the JDK reads it, because a check of a size or of a scan count is worth only
 * what the decoder finds in the file. A walk from one segment to the next by their lengths is not enough: the decoder
 * looks for each marker byte by byte, so it also finds a frame header behind bytes where a walk by the lengths expects
 * a marker.
 * <p>
 * A file with a marker code that no normal encoder writes has no header here. A reserved code below C0 is the case that
 * matters. Between 2 segments the JDK reader skips it with a warning. In the scan data of a scan with a restart
 * interval, the restart recovery of the decoder discards it and searches on byte by byte, and it never reads the 2
 * bytes after it as a length. A walk that jumps over such a code by a length would miss the segments that the decoder
 * finds behind it, and a file could hide scans there. The marker TEM is below C0 too, but it has no length, so the walk
 * searches on byte by byte after it, as the decoder does. With the other codes refused, the walk and the decoder also
 * agree on the resume after a restart marker and on the end of the scan data at a code of C0 or above.
 *
 * @param components  0 for a PNG file, which has no such number in its header
 * @param scans       the scans of a JPEG file, also of a file that ends inside its scan data; 0 for a PNG file
 * @param orientation from the first APP1 segment with EXIF data; {@code TOP_LEFT} for a JPEG file without such a
 *                    segment and for a PNG file: the EXIF chunk of a PNG file does not turn the image
 */
record ImageHeader(Format format, long width, long height, int components, int scans, ExifOrientation orientation) {

	private static final byte[] PNG_SIGNATURE = { (byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1a, '\n' };

	private static final byte[] PNG_HEADER_TYPE = { 'I', 'H', 'D', 'R' };

	/** The signature, the length of the first chunk, the type {@code IHDR}, the width and the height. */
	private static final int PNG_SIZE_END = PNG_SIGNATURE.length + 4 + PNG_HEADER_TYPE.length + 8;

	private static final byte[] JPEG_SIGNATURE = { (byte) 0xff, (byte) 0xd8, (byte) 0xff };

	private static final int CMYK_COMPONENTS = 4;

	private static final int JPEG_START_LENGTH = 2;

	private static final int MARKER_START = 0xff;

	private static final int MARKER_TEM = 0x01;

	private static final int MARKER_START_OF_IMAGE = 0xd8;

	private static final int MARKER_END_OF_IMAGE = 0xd9;

	private static final int MARKER_START_OF_SCAN = 0xda;

	/** The last code of the range from the restart markers to the restart interval, which has the start marker too. */
	private static final int LAST_TABLE_MARKER = 0xdd;

	/** The frame headers that the decoder reads: baseline, extended sequential and progressive. */
	private static final int FIRST_FRAME_MARKER = 0xc0;

	private static final int LAST_FRAME_MARKER = 0xc2;

	private static final int MARKER_HUFFMAN_TABLE = 0xc4;

	private static final int MARKER_ARITHMETIC_TABLE = 0xcc;

	private static final int FIRST_APPLICATION_MARKER = 0xe0;

	private static final int LAST_APPLICATION_MARKER = 0xef;

	private static final int MARKER_EXIF = 0xe1;

	private static final int MARKER_COMMENT = 0xfe;

	/** The smallest length: the length itself, the precision, the height, the width and the number of components. */
	private static final int FRAME_HEADER_LENGTH = 8;

	private static final int FIRST_RESTART_MARKER = 0xd0;

	private static final int LAST_RESTART_MARKER = 0xd7;

	enum Format {

		PNG("png"), JPEG("jpeg");

		private final String readerName;

		Format(String readerName) {
			this.readerName = readerName;
		}

		String readerName() {
			return readerName;
		}

	}

	/** Also true for YCCK. Core refuses these colours, because it makes no conversion of them to sRGB. */
	boolean hasCmykColours() {
		return format == Format.JPEG && components == CMYK_COMPONENTS;
	}

	/** @return empty for a file without a complete PNG or JPEG header that the decoder accepts */
	static Optional<ImageHeader> of(byte[] file) {
		if (startsWith(file, PNG_SIGNATURE)) {
			return png(file);
		}
		if (startsWith(file, JPEG_SIGNATURE)) {
			return jpeg(file);
		}
		return Optional.empty();
	}

	private static Optional<ImageHeader> png(byte[] file) {
		int typeStart = PNG_SIGNATURE.length + 4;
		if (file.length < PNG_SIZE_END
				|| !Arrays.equals(file, typeStart, typeStart + PNG_HEADER_TYPE.length, PNG_HEADER_TYPE, 0,
						PNG_HEADER_TYPE.length)) {
			return Optional.empty();
		}
		ByteBuffer size = ByteBuffer.wrap(file, typeStart + PNG_HEADER_TYPE.length, 8);
		return Optional.of(new ImageHeader(Format.PNG, Integer.toUnsignedLong(size.getInt()),
				Integer.toUnsignedLong(size.getInt()), 0, 0, ExifOrientation.TOP_LEFT));
	}

	/**
	 * A scan counts 1 time: the walk skips the entropy-coded data after its header, and a marker inside the data does
	 * not count.
	 * <p>
	 * A scan before a frame header, a frame header that the file ends inside, a file without a frame header, and a
	 * marker code that is not accepted give no header, because the decoder refuses them or reads them in another way
	 * than the walk.
	 */
	private static Optional<ImageHeader> jpeg(byte[] file) {
		boolean frame = false;
		long width = 0;
		long height = 0;
		int components = 0;
		int scans = 0;
		boolean exif = false;
		ExifOrientation orientation = ExifOrientation.TOP_LEFT;
		int marker = nextMarker(file, JPEG_START_LENGTH);
		while (marker >= 0) {
			int code = file[marker] & 0xff;
			int position = marker + 1;
			if (!isAcceptedMarker(code)) {
				return Optional.empty();
			}
			if (code == MARKER_END_OF_IMAGE) {
				break;
			}
			if (!hasNoLength(code)) {
				if (code == MARKER_START_OF_SCAN) {
					if (!frame) {
						return Optional.empty();
					}
					scans++;
				}
				if (position + 2 > file.length) {
					break;
				}
				int length = Math.max(unsignedShort(file, position), 2);
				int segmentEnd = Math.min(position + length, file.length);
				if (code == MARKER_EXIF && !exif && ExifOrientation.startsExifData(file, position + 2, segmentEnd)) {
					exif = true;
					orientation = ExifOrientation.of(Arrays.copyOfRange(file, position + 2, segmentEnd));
				}
				if (isFrameHeader(code) && !frame) {
					int componentsAt = marker + 8;
					if (length < FRAME_HEADER_LENGTH || componentsAt >= file.length) {
						return Optional.empty();
					}
					frame = true;
					height = unsignedShort(file, marker + 4);
					width = unsignedShort(file, marker + 6);
					components = file[componentsAt] & 0xff;
				}
				position += length;
				if (code == MARKER_START_OF_SCAN) {
					position = endOfScanData(file, position);
				}
			}
			marker = nextMarker(file, position);
		}
		return frame ? Optional.of(new ImageHeader(Format.JPEG, width, height, components, scans, orientation))
				: Optional.empty();
	}

	/**
	 * Searches as the decoder does: several bytes FF in a row are fill bytes, and FF 00 is no marker.
	 *
	 * @return the index of the second byte of the marker; -1 when the file has no other marker
	 */
	private static int nextMarker(byte[] file, int from) {
		int i = from;
		while (true) {
			while (i < file.length && (file[i] & 0xff) != MARKER_START) {
				i++;
			}
			while (i < file.length && (file[i] & 0xff) == MARKER_START) {
				i++;
			}
			if (i >= file.length) {
				return -1;
			}
			if (file[i] != 0) {
				return i;
			}
			i++;
		}
	}

	/**
	 * In scan data, FF 00 is a data byte FF, FF FF is a fill byte, and a restart marker is part of the data.
	 *
	 * @return the index of the first marker after the scan data; the length of the file when the file ends inside the
	 *         data
	 */
	private static int endOfScanData(byte[] file, int start) {
		for (int i = start; i + 1 < file.length; i++) {
			int next = file[i + 1] & 0xff;
			boolean restart = next >= FIRST_RESTART_MARKER && next <= LAST_RESTART_MARKER;
			if ((file[i] & 0xff) == MARKER_START && next != 0 && next != MARKER_START && !restart) {
				return i;
			}
		}
		return file.length;
	}

	private static boolean hasNoLength(int marker) {
		return marker == MARKER_TEM || marker >= FIRST_RESTART_MARKER && marker <= LAST_RESTART_MARKER;
	}

	/**
	 * The codes that a normal JPEG file holds and that the decoder reads. The other codes are reserved, or they are the
	 * start marker again, the lossless, hierarchical and arithmetic forms, or extensions that no encoder writes.
	 */
	private static boolean isAcceptedMarker(int marker) {
		return marker == MARKER_TEM || isFrameHeader(marker) || marker == MARKER_HUFFMAN_TABLE
				|| marker == MARKER_ARITHMETIC_TABLE
				|| marker >= FIRST_RESTART_MARKER && marker <= LAST_TABLE_MARKER && marker != MARKER_START_OF_IMAGE
				|| marker >= FIRST_APPLICATION_MARKER && marker <= LAST_APPLICATION_MARKER
				|| marker == MARKER_COMMENT;
	}

	private static boolean isFrameHeader(int marker) {
		return marker >= FIRST_FRAME_MARKER && marker <= LAST_FRAME_MARKER;
	}

	private static int unsignedShort(byte[] file, int at) {
		return (file[at] & 0xff) << 8 | file[at + 1] & 0xff;
	}

	private static boolean startsWith(byte[] file, byte[] start) {
		return file.length >= start.length && Arrays.equals(file, 0, start.length, start, 0, start.length);
	}

}
