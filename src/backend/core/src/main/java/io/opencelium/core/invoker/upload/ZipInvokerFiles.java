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

final class ZipInvokerFiles implements Iterable<InvokerFile> {

	private static final int BYTES_PER_MB = 1_048_576;

	private static final long MAX_UNPACKED_BYTES = (long) InvokerConfig.MAX_ZIP_UNPACKED_MB * BYTES_PER_MB;

	/**
	 * 1 byte more than the largest value of the setting: the service refuses a file by its length, so the start of a
	 * larger entry must be too large too. The rest of the entry never stays in memory.
	 */
	private static final int MAX_ENTRY_BYTES = InvokerConfig.MAX_SIZE_MB_UPPER_BOUND * BYTES_PER_MB + 1;

	private static final String ZIP_EXTENSION = ".zip";

	private static final String INVOKER_EXTENSION = ".xml";

	private static final String FINDER_FOLDER = "__MACOSX";

	private static final String HIDDEN_PREFIX = ".";

	private static final String PATH_SEPARATOR = "/";

	private static final int END_RECORD_SIGNATURE = 0x06054b50;

	private static final int END_RECORD_BYTES = 22;

	private static final int END_COMMENT_LENGTH_AT = 20;

	private static final int MAX_END_COMMENT_BYTES = 0xFFFF;

	private static final int DRAIN_BUFFER_BYTES = 8192;

	private final byte[] zip;

	ZipInvokerFiles(byte[] zip) {
		if (!hasEndRecord(zip)) {
			throw new UploadRefusedException(InvokerError.ZIP_UNREADABLE);
		}
		this.zip = zip;
		examine();
	}

	static boolean isZipFileName(String fileName) {
		return hasExtension(fileName, ZIP_EXTENSION);
	}

	@Override
	public Iterator<InvokerFile> iterator() {
		return new EntryIterator(zip);
	}

	/**
	 * The reader of the JDK finds no entry and no error in bytes that are no ZIP file, and no error in a ZIP file that
	 * was cut after an entry.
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
					// Not the size in the header: a header can give a small size for an entry that unpacks to a large
					// one. A skipped entry counts too.
					unpacked += read;
					if (unpacked > MAX_UNPACKED_BYTES) {
						throw new UploadRefusedException(InvokerError.ZIP_TOO_LARGE);
					}
				}
			}
		}
		catch (IOException | IllegalArgumentException damaged) {
			// The reader of the JDK gives an IllegalArgumentException for a header whose name and extra field together
			// are too long.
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
