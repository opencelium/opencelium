package io.opencelium.core.icon.image;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Optional;

/**
 * The format, the size, the number of colour components, the number of scans and the EXIF orientation of an image file,
 * read from the file without a decode. The signature gives the format, so a file that is no PNG and no JPEG has no
 * header here, whatever its media type says. The size is the size that the frame header declares: a decoder reads the
 * pixel data afterwards, and a file with a small size in its header and more pixel data is the decoder's problem.
 * <p>
 * A JPEG file is read as the decoder of the JDK reads it, because a check of a size or of a scan count is worth only
 * what the decoder finds in the file. A walk from one segment to the next by their lengths is not enough: the decoder
 * looks for each marker byte by byte, so it also finds a frame header behind bytes where a walk by the lengths expects
 * a marker. The walk here searches in the same way.
 * <p>
 * The walk also accepts only the marker codes that a normal encoder writes and that the decoder reads: the list in
 * {@code isAcceptedMarker}. A reserved code below C0 is the case that matters. Between 2 segments the JDK reader skips
 * it with a warning. In the scan data of a scan with a restart interval, the restart recovery of the decoder discards
 * it and searches on byte by byte, and it never reads the 2 bytes after it as a length. A walk that jumps over such a
 * code by a length would miss the segments that the decoder finds behind it, and a file could hide scans there. So a
 * file with such a code is no valid file here, and with these codes refused, the walk and the decoder agree on each
 * recovery of the decoder: the search after the marker TEM, the resume after a restart marker, and the end of the scan
 * data at a code of C0 or above.
 *
 * @param format     the format that the signature gives
 * @param width      the declared width in pixels, as an unsigned number
 * @param height     the declared height in pixels, as an unsigned number
 * @param components the number of colour components of a JPEG file: 1 for grey, 3 for colours of light, 4 for CMYK or
 *                   YCCK; 0 for a PNG file, which has no such number in its header
 * @param scans      the number of scans of a JPEG file up to its end marker, also of a file that ends inside its scan
 *                   data; 0 for a PNG file. Each scan is 1 more pass of the decoder over the image.
 * @param orientation the EXIF orientation of a JPEG file, from the first APP1 segment with EXIF data; {@code TOP_LEFT},
 *                   which turns nothing, for a JPEG file without such a segment and for a PNG file: the EXIF chunk of a
 *                   PNG file does not turn the image
 */
record ImageHeader(Format format, long width, long height, int components, int scans, ExifOrientation orientation) {

	private static final byte[] PNG_SIGNATURE = { (byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1a, '\n' };

	private static final byte[] PNG_HEADER_TYPE = { 'I', 'H', 'D', 'R' };

	/** The signature of a PNG file, the length of its first chunk, the type {@code IHDR}, the width and the height. */
	private static final int PNG_SIZE_END = PNG_SIGNATURE.length + 4 + PNG_HEADER_TYPE.length + 8;

	private static final byte[] JPEG_SIGNATURE = { (byte) 0xff, (byte) 0xd8, (byte) 0xff };

	private static final int CMYK_COMPONENTS = 4;

	/** The length of the start marker of a JPEG file, where the search for the next marker starts. */
	private static final int JPEG_START_LENGTH = 2;

	private static final int MARKER_START = 0xff;

	/** The marker {@code TEM}, which has no length and no data. */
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

	/** The application segments, for example the JFIF header, the EXIF data and the colour profile. */
	private static final int FIRST_APPLICATION_MARKER = 0xe0;

	private static final int LAST_APPLICATION_MARKER = 0xef;

	/** The application segment that holds the EXIF data of a photo. */
	private static final int MARKER_EXIF = 0xe1;

	private static final int MARKER_COMMENT = 0xfe;

	/**
	 * The smallest length of a frame header segment: the 2 bytes of the length, the precision, the height, the width and
	 * the number of components.
	 */
	private static final int FRAME_HEADER_LENGTH = 8;

	/** The first and the last restart marker, which stand inside scan data and have no length. */
	private static final int FIRST_RESTART_MARKER = 0xd0;

	private static final int LAST_RESTART_MARKER = 0xd7;

	/** The formats of the images that core reads, each with the name of its image reader. */
	enum Format {

		PNG("png"), JPEG("jpeg");

		private final String readerName;

		Format(String readerName) {
			this.readerName = readerName;
		}

		/** @return the name that the image I/O of the JDK uses for the readers of the format */
		String readerName() {
			return readerName;
		}

	}

	/**
	 * @return {@code true} for a JPEG file with 4 colour components, CMYK or YCCK, which core refuses: it makes no
	 *         conversion of such colours to sRGB
	 */
	boolean hasCmykColours() {
		return format == Format.JPEG && components == CMYK_COMPONENTS;
	}

	/**
	 * @param file the bytes of the upload
	 * @return the header; nothing when the file has the signature of no PNG and no JPEG, or it has no complete header
	 *         that the decoder accepts
	 */
	static Optional<ImageHeader> of(byte[] file) {
		if (startsWith(file, PNG_SIGNATURE)) {
			return png(file);
		}
		if (startsWith(file, JPEG_SIGNATURE)) {
			return jpeg(file);
		}
		return Optional.empty();
	}

	/** The first chunk of a PNG file is the header chunk, and its first 8 bytes of data are the width and the height. */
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
	 * Walks a JPEG file from its start marker to its end marker, takes the first frame header, counts the scans and reads
	 * the orientation from the first APP1 segment with EXIF data.
	 * <p>
	 * Where a marker must come, the walk searches as the decoder does: it skips each byte that is not FF, skips the fill
	 * bytes FF, and discards the bytes FF 00, which are no marker. A segment with a length is skipped by its length.
	 * After the header of a scan the walk skips the entropy-coded data up to the next marker, so that a scan counts 1
	 * time, and a marker inside the data does not count.
	 * <p>
	 * Each marker that the walk finds, between 2 segments and at the end of scan data, must have an accepted code. A
	 * scan before a frame header, a frame header that the file ends inside, a file without a frame header, and a file
	 * with another marker code have no header, because the decoder refuses them or reads them in another way than the
	 * walk.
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
	 * The search for the next marker of the decoder: it skips each byte that is not FF, then the fill bytes FF, and it
	 * discards a byte 00 after them, because FF 00 is no marker, and searches on.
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
	 * @param start the index of the first byte of the scan data
	 * @return the index of the first marker after the scan data: a byte FF followed by a byte that is not 00, not FF and
	 *         not a restart marker, because FF 00 is a data byte FF, FF FF is a fill byte, and a restart marker is part
	 *         of the data; the length of the file when the file ends inside the scan data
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

	/** The markers without a length: the marker {@code TEM} and the restart markers. */
	private static boolean hasNoLength(int marker) {
		return marker == MARKER_TEM || marker >= FIRST_RESTART_MARKER && marker <= LAST_RESTART_MARKER;
	}

	/**
	 * The marker codes that a normal JPEG file holds and that the decoder reads: {@code TEM}, the frame headers of the
	 * baseline, the extended sequential and the progressive form, the tables of Huffman codes and of arithmetic
	 * conditioning, the restart markers, the end marker, the quantization tables, the start of a scan, the number of
	 * lines, the restart interval, the application segments and the comment. The other codes are reserved, or they are
	 * the start marker again, the lossless, hierarchical and arithmetic forms, or extensions that no encoder writes.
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
