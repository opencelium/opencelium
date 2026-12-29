package io.opencelium.core.invoker.check;

import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;

import io.opencelium.common.invoker.Invoker;
import io.opencelium.core.invoker.xml.InvokerXmlWriter;

final class XmlFormSize {

	private XmlFormSize() {
	}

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
