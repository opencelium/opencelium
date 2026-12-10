package io.opencelium.core.invoker.check;

import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;

import io.opencelium.common.invoker.Invoker;
import io.opencelium.core.invoker.xml.InvokerXmlWriter;

/**
 * The size of the XML form of an invoker model: the size of the file that a download gives. The XML writer of the
 * feature writes the file into an output that counts the bytes and keeps none, so the size costs no memory for the
 * file.
 */
final class XmlFormSize {

	private XmlFormSize() {
	}

	/**
	 * @param invoker the invoker model of a valid file
	 * @return the number of bytes of the XML form of the invoker
	 */
	static long of(Invoker invoker) {
		ByteCount count = new ByteCount();
		try {
			InvokerXmlWriter.write(invoker, count);
		}
		catch (IOException ex) {
			throw new UncheckedIOException("The output that counts the bytes refused a byte.", ex);
		}
		return count.bytes;
	}

	/** An output that counts the bytes that it gets and keeps none. */
	private static final class ByteCount extends OutputStream {

		private long bytes;

		@Override
		public void write(int value) {
			bytes++;
		}

		@Override
		public void write(byte[] buffer, int offset, int length) {
			bytes += length;
		}

	}

}
