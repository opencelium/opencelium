package io.opencelium.core.testsupport.fixture;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * ZIP files for the tests of an upload, made in memory with the ZIP writer of the JDK: entries with a text or bytes,
 * folder entries, and large entries of zero bytes that compress to a few kilobytes, so that a ZIP file that unpacks to
 * more than 50 MB stays small. 3 changes make a ZIP file that the JDK cannot write: an encrypted entry, an entry whose
 * headers give a false unpacked size, and a ZIP file that ends in the compressed data of an entry. No change needs a
 * password or a key: an encrypted entry is a plain entry with the encryption flag set.
 */
public final class ZipFiles {

	private static final int LOCAL_HEADER = 0x04034b50;

	private static final int CENTRAL_HEADER = 0x02014b50;

	private static final int END_RECORD = 0x06054b50;

	private static final int DATA_DESCRIPTOR = 0x08074b50;

	private static final int END_RECORD_SIZE = 22;

	/** Bit 0 of the general purpose flag: the entry is encrypted. */
	private static final int ENCRYPTED = 0x1;

	/** Bit 3 of the general purpose flag: the sizes and the CRC are in a data descriptor after the data. */
	private static final int SIZES_AFTER_DATA = 0x8;

	private static final int ZERO_CHUNK = 64 * 1024;

	private ZipFiles() {
	}

	/** A new ZIP file without entries. */
	public static Builder zip() {
		return new Builder();
	}

	/**
	 * The ZIP file with the encryption flag set in the local header and in the central directory of the entry. The
	 * data of the entry stays plain, and each other entry stays as it is.
	 *
	 * @param zip  a ZIP file of {@link #zip()}
	 * @param name the name of the entry
	 */
	public static byte[] withEncryptedEntry(byte[] zip, String name) {
		byte[] changed = zip.clone();
		ByteBuffer buffer = littleEndian(changed);
		Entry entry = entry(buffer, changed, name);
		buffer.putShort(entry.central() + 8, (short) (buffer.getShort(entry.central() + 8) | ENCRYPTED));
		buffer.putShort(entry.local() + 6, (short) (buffer.getShort(entry.local() + 6) | ENCRYPTED));
		return changed;
	}

	/**
	 * The ZIP file in which each header of the entry gives the unpacked size {@code size}: the local header, the
	 * central directory and the data descriptor. The local header gets the CRC and the compressed size of the central
	 * directory and loses the flag of the data descriptor, so a reader takes its sizes from the local header. The
	 * compressed data stays as it is, so the entry still unpacks to its real size.
	 *
	 * @param zip  a ZIP file of {@link #zip()}
	 * @param name the name of the last entry of the ZIP file
	 * @param size the false unpacked size
	 */
	public static byte[] withFalseSize(byte[] zip, String name, int size) {
		byte[] changed = zip.clone();
		ByteBuffer buffer = littleEndian(changed);
		Entry entry = entry(buffer, changed, name);
		int crc = buffer.getInt(entry.central() + 16);
		int compressedSize = buffer.getInt(entry.central() + 20);
		buffer.putInt(entry.central() + 24, size);
		buffer.putShort(entry.central() + 8, (short) (buffer.getShort(entry.central() + 8) & ~SIZES_AFTER_DATA));
		buffer.putShort(entry.local() + 6, (short) (buffer.getShort(entry.local() + 6) & ~SIZES_AFTER_DATA));
		buffer.putInt(entry.local() + 14, crc);
		buffer.putInt(entry.local() + 18, compressedSize);
		buffer.putInt(entry.local() + 22, size);
		int descriptor = dataStart(buffer, entry) + compressedSize;
		if (buffer.getInt(descriptor) != DATA_DESCRIPTOR || descriptor + 16 != centralDirectory(buffer)) {
			throw new IllegalArgumentException("The entry is not the last entry with a data descriptor.");
		}
		buffer.putInt(descriptor + 12, size);
		return changed;
	}

	/**
	 * The first part of the ZIP file, up to the middle of the compressed data of the entry: the entries before it stay
	 * whole, and the rest of the entry, each later entry and the central directory are lost.
	 *
	 * @param zip  a ZIP file of {@link #zip()}
	 * @param name the name of an entry with at least 2 bytes of compressed data
	 */
	public static byte[] cutInEntry(byte[] zip, String name) {
		ByteBuffer buffer = littleEndian(zip.clone());
		Entry entry = entry(buffer, zip, name);
		int compressedSize = buffer.getInt(entry.central() + 20);
		if (compressedSize < 2) {
			throw new IllegalArgumentException("The entry has less than 2 bytes of compressed data.");
		}
		return Arrays.copyOf(zip, dataStart(buffer, entry) + compressedSize / 2);
	}

	private static ByteBuffer littleEndian(byte[] bytes) {
		return ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
	}

	private static int centralDirectory(ByteBuffer buffer) {
		int end = buffer.capacity() - END_RECORD_SIZE;
		if (buffer.getInt(end) != END_RECORD) {
			throw new IllegalArgumentException("The ZIP file has a comment or no end record.");
		}
		return buffer.getInt(end + 16);
	}

	private static Entry entry(ByteBuffer buffer, byte[] bytes, String name) {
		int count = Short.toUnsignedInt(buffer.getShort(buffer.capacity() - END_RECORD_SIZE + 10));
		int at = centralDirectory(buffer);
		for (int index = 0; index < count; index++) {
			if (buffer.getInt(at) != CENTRAL_HEADER) {
				throw new IllegalArgumentException("The central directory is damaged.");
			}
			int nameLength = Short.toUnsignedInt(buffer.getShort(at + 28));
			int extraLength = Short.toUnsignedInt(buffer.getShort(at + 30));
			int commentLength = Short.toUnsignedInt(buffer.getShort(at + 32));
			if (new String(bytes, at + 46, nameLength, StandardCharsets.UTF_8).equals(name)) {
				int local = buffer.getInt(at + 42);
				if (buffer.getInt(local) != LOCAL_HEADER) {
					throw new IllegalArgumentException("The local header of the entry is damaged.");
				}
				return new Entry(at, local);
			}
			at += 46 + nameLength + extraLength + commentLength;
		}
		throw new IllegalArgumentException("The ZIP file has no entry with the name.");
	}

	private static int dataStart(ByteBuffer buffer, Entry entry) {
		int nameLength = Short.toUnsignedInt(buffer.getShort(entry.local() + 26));
		int extraLength = Short.toUnsignedInt(buffer.getShort(entry.local() + 28));
		return entry.local() + 30 + nameLength + extraLength;
	}

	/**
	 * @param central the position of the header of the entry in the central directory
	 * @param local   the position of the local header of the entry
	 */
	private record Entry(int central, int local) {

	}

	/** The entries of a ZIP file in their order. Each entry is compressed with the method DEFLATED. */
	public static final class Builder {

		private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();

		private final ZipOutputStream out = new ZipOutputStream(bytes);

		private Builder() {
		}

		/** Adds an entry with the text in UTF-8. */
		public Builder entry(String name, String text) {
			return entry(name, text.getBytes(StandardCharsets.UTF_8));
		}

		/** Adds an entry with the bytes. */
		public Builder entry(String name, byte[] content) {
			try {
				out.putNextEntry(new ZipEntry(name));
				out.write(content);
				out.closeEntry();
			}
			catch (IOException failure) {
				throw new UncheckedIOException(failure);
			}
			return this;
		}

		/** Adds a folder entry. */
		public Builder folder(String name) {
			if (!name.endsWith("/")) {
				throw new IllegalArgumentException("The name of a folder entry ends with a slash.");
			}
			return entry(name, new byte[0]);
		}

		/**
		 * Adds an entry of zero bytes. The bytes are written in small chunks, so a large entry needs no large array.
		 *
		 * @param count the unpacked size of the entry
		 */
		public Builder zeros(String name, long count) {
			byte[] chunk = new byte[ZERO_CHUNK];
			try {
				out.putNextEntry(new ZipEntry(name));
				for (long left = count; left > 0; left -= chunk.length) {
					out.write(chunk, 0, (int) Math.min(left, chunk.length));
				}
				out.closeEntry();
			}
			catch (IOException failure) {
				throw new UncheckedIOException(failure);
			}
			return this;
		}

		/** Ends the ZIP file and gives its bytes. */
		public byte[] bytes() {
			try {
				out.close();
			}
			catch (IOException failure) {
				throw new UncheckedIOException(failure);
			}
			return bytes.toByteArray();
		}

	}

}
