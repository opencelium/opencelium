package io.opencelium.core.icon.image;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Optional;

record ImageHeader(Format format, long width, long height, int components, int scans, ExifOrientation orientation) {

	private static final byte[] PNG_SIGNATURE = { (byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1a, '\n' };

	private static final byte[] PNG_HEADER_TYPE = { 'I', 'H', 'D', 'R' };

	private static final int PNG_SIZE_END = PNG_SIGNATURE.length + 4 + PNG_HEADER_TYPE.length + 8;

	private static final byte[] JPEG_SIGNATURE = { (byte) 0xff, (byte) 0xd8, (byte) 0xff };

	private static final int CMYK_COMPONENTS = 4;

	private static final int JPEG_START_LENGTH = 2;

	private static final int MARKER_START = 0xff;

	private static final int MARKER_TEM = 0x01;

	private static final int MARKER_START_OF_IMAGE = 0xd8;

	private static final int MARKER_END_OF_IMAGE = 0xd9;

	private static final int MARKER_START_OF_SCAN = 0xda;

	private static final int LAST_TABLE_MARKER = 0xdd;

	private static final int FIRST_FRAME_MARKER = 0xc0;

	private static final int LAST_FRAME_MARKER = 0xc2;

	private static final int MARKER_HUFFMAN_TABLE = 0xc4;

	private static final int MARKER_ARITHMETIC_TABLE = 0xcc;

	private static final int FIRST_APPLICATION_MARKER = 0xe0;

	private static final int LAST_APPLICATION_MARKER = 0xef;

	private static final int MARKER_EXIF = 0xe1;

	private static final int MARKER_COMMENT = 0xfe;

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

	/** Also {@code true} for YCCK. Core cannot convert these colours to sRGB, so it refuses them. */
	boolean hasCmykColours() {
		return format == Format.JPEG && components == CMYK_COMPONENTS;
	}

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
	 * Must read the file as the decoder of the JDK does, byte by byte: a walk by the lengths of the segments would miss
	 * frame headers and scans that the decoder finds, and a file could hide scans there.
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

	/** Several bytes FF in a row are fill bytes, and FF 00 is no marker. */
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

	/** FF 00 is a data byte FF, FF FF is a fill byte, and a restart marker is part of the data. */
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
	 * The decoder skips a reserved code below C0 without a length, so a walk that reads a length there could miss
	 * scans. TEM is below C0 too, but it has no length. A new code here needs the same check.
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
