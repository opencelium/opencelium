package io.opencelium.core.invoker.upload;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Iterator;
import java.util.Locale;
import java.util.NoSuchElementException;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import io.opencelium.core.invoker.model.InvokerConfig;
import io.opencelium.core.invoker.shared.InvokerError;
import io.opencelium.core.invoker.shared.UploadRefusedException;

/**
 * The invoker files of 1 ZIP file, in the order of its entries. The file name of an invoker file is the path of its
 * entry. An entry is an invoker file when its extension is {@code .xml}, not case-sensitive. The reader skips each
 * folder entry, each entry with another extension, which includes a ZIP file in the ZIP file, each entry in a folder
 * {@code __MACOSX}, and each entry whose name or folder starts with a dot.
 * <p>
 * The constructor reads the ZIP file once and examines each limit, so that the invoker service keeps nothing of a ZIP
 * file that breaks one. It counts the bytes that the entries unpack to, also of the skipped entries, and it stops at
 * the first byte above the limit. It never uses the size in a header, because a header can give a small size for an
 * entry that unpacks to a large one. A ZIP file that has no end record, a damaged ZIP file and an encrypted ZIP file
 * are unreadable, and so is a file that is no ZIP file. An empty ZIP file, which has only its end record, is readable
 * and has no invoker file.
 * <p>
 * Each {@link #iterator()} reads the ZIP file again and holds the content of 1 invoker file at a time, so the bytes of
 * the entries are in memory only while the invoker service uses them. Nothing is written to a disk.
 * <p>
 * The content of an invoker file has at most {@value InvokerConfig#MAX_SIZE_MB_UPPER_BOUND} MB and 1 byte: the largest
 * value of the setting {@value InvokerConfig#MAX_SIZE_MB} and 1 byte more. The content of a larger entry is only its
 * first bytes, and the reader reads the rest and drops it without keeping it. This is enough, because the invoker
 * service refuses a file by its length, and these bytes are longer than the limit of the setting for each value of the
 * setting. Thus a small ZIP file cannot make core hold a large entry in memory.
 */
final class ZipInvokerFiles implements Iterable<InvokerFile> {

	private static final int BYTES_PER_MB = 1_048_576;

	private static final long MAX_UNPACKED_BYTES = (long) InvokerConfig.MAX_ZIP_UNPACKED_MB * BYTES_PER_MB;

	/**
	 * The most bytes of 1 entry that the reader gives: the largest value of the setting of the file size, and 1 byte
	 * more, so that the length of the content still shows an entry above it.
	 */
	private static final int MAX_ENTRY_BYTES = InvokerConfig.MAX_SIZE_MB_UPPER_BOUND * BYTES_PER_MB + 1;

	private static final String ZIP_EXTENSION = ".zip";

	private static final String INVOKER_EXTENSION = ".xml";

	private static final String FINDER_FOLDER = "__MACOSX";

	private static final String HIDDEN_PREFIX = ".";

	private static final String PATH_SEPARATOR = "/";

	private static final int END_RECORD_SIGNATURE = 0x06054b50;

	/** The size of the end record without its comment. */
	private static final int END_RECORD_BYTES = 22;

	/** The offset of the length of the comment in the end record. */
	private static final int END_COMMENT_LENGTH_AT = 20;

	/** The comment length has 2 bytes, so the end record starts at most this far before the end of the file. */
	private static final int MAX_END_COMMENT_BYTES = 0xFFFF;

	private static final int DRAIN_BUFFER_BYTES = 8192;

	private final byte[] zip;

	/**
	 * @param zip the bytes of a ZIP file; the array is not copied and nobody changes it
	 * @throws UploadRefusedException when the ZIP file breaks a limit or is unreadable
	 */
	ZipInvokerFiles(byte[] zip) {
		if (!hasEndRecord(zip)) {
			throw new UploadRefusedException(InvokerError.ZIP_UNREADABLE);
		}
		this.zip = zip;
		examine();
	}

	/** @return {@code true} when a part with this file name is a ZIP file, whatever its media type and content */
	static boolean isZipFileName(String fileName) {
		return hasExtension(fileName, ZIP_EXTENSION);
	}

	@Override
	public Iterator<InvokerFile> iterator() {
		return new EntryIterator(zip);
	}

	/**
	 * A ZIP file is complete only with its end record, which is in the last bytes of the file: the end record is the
	 * only way to tell an empty ZIP file from bytes that are no ZIP file, and a ZIP file that a download cut after an
	 * entry has all its entries and no end record.
	 */
	private static boolean hasEndRecord(byte[] zip) {
		ByteBuffer bytes = ByteBuffer.wrap(zip).order(ByteOrder.LITTLE_ENDIAN);
		int last = zip.length - END_RECORD_BYTES;
		for (int at = last; at >= 0 && at >= last - MAX_END_COMMENT_BYTES; at--) {
			if (bytes.getInt(at) == END_RECORD_SIGNATURE) {
				int comment = Short.toUnsignedInt(bytes.getShort(at + END_COMMENT_LENGTH_AT));
				if (at + END_RECORD_BYTES + comment <= zip.length) {
					return true;
				}
			}
		}
		return false;
	}

	private void examine() {
		long unpacked = 0;
		int files = 0;
		byte[] buffer = new byte[DRAIN_BUFFER_BYTES];
		try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(zip))) {
			for (ZipEntry entry = in.getNextEntry(); entry != null; entry = in.getNextEntry()) {
				if (isInvokerFile(entry)) {
					files++;
					if (files > InvokerConfig.MAX_UPLOAD_FILES) {
						throw new UploadRefusedException(InvokerError.INVOKER_FILE_COUNT);
					}
				}
				for (int read = in.read(buffer); read != -1; read = in.read(buffer)) {
					unpacked += read;
					if (unpacked > MAX_UNPACKED_BYTES) {
						throw new UploadRefusedException(InvokerError.ZIP_TOO_LARGE);
					}
				}
			}
		}
		catch (IOException | IllegalArgumentException damaged) {
			// The JDK reader gives a ZipException for an encrypted entry, for a name that is not UTF-8 and for wrong
			// sizes or checksums, and an EOFException for an entry that ends early. It gives an
			// IllegalArgumentException for a header whose name and extra field together are too long.
			throw new UploadRefusedException(InvokerError.ZIP_UNREADABLE);
		}
		if (files == 0) {
			throw new UploadRefusedException(InvokerError.INVOKER_FILE_COUNT);
		}
	}

	private static boolean isInvokerFile(ZipEntry entry) {
		if (entry.isDirectory() || !hasExtension(entry.getName(), INVOKER_EXTENSION)) {
			return false;
		}
		for (String segment : entry.getName().split(PATH_SEPARATOR)) {
			if (segment.startsWith(HIDDEN_PREFIX) || segment.equals(FINDER_FOLDER)) {
				return false;
			}
		}
		return true;
	}

	private static boolean hasExtension(String fileName, String extension) {
		return fileName.toLowerCase(Locale.ROOT).endsWith(extension);
	}

	/**
	 * Reads the entries 1 at a time. The constructor of the ZIP file has already read the same bytes, so a failure here
	 * is no limit of an upload.
	 */
	private static final class EntryIterator implements Iterator<InvokerFile> {

		private final ZipInputStream in;

		private InvokerFile next;

		private boolean exhausted;

		EntryIterator(byte[] zip) {
			this.in = new ZipInputStream(new ByteArrayInputStream(zip));
		}

		@Override
		public boolean hasNext() {
			if (next == null && !exhausted) {
				next = readNext();
				exhausted = next == null;
			}
			return next != null;
		}

		@Override
		public InvokerFile next() {
			if (!hasNext()) {
				throw new NoSuchElementException();
			}
			InvokerFile file = next;
			next = null;
			return file;
		}

		/**
		 * The skipped entries, and the rest of an entry above the size of {@link #MAX_ENTRY_BYTES}, are read and dropped
		 * by the next call of {@code getNextEntry}.
		 */
		private InvokerFile readNext() {
			try {
				for (ZipEntry entry = in.getNextEntry(); entry != null; entry = in.getNextEntry()) {
					if (isInvokerFile(entry)) {
						return new InvokerFile(entry.getName(), in.readNBytes(MAX_ENTRY_BYTES));
					}
				}
				in.close();
				return null;
			}
			catch (IOException failure) {
				closeAfter(failure);
				throw new UncheckedIOException(failure);
			}
		}

		private void closeAfter(IOException failure) {
			try {
				in.close();
			}
			catch (IOException closeFailure) {
				failure.addSuppressed(closeFailure);
			}
		}

	}

}
