package io.opencelium.core.invoker.xml;

import java.io.IOException;
import java.io.OutputStream;

import io.opencelium.common.invoker.Invoker;

/**
 * The XML form of an invoker model: the invoker file that a download gives. The file has equal content with the file
 * that gave the model, and the check reads it back to an equal model.
 */
public final class InvokerXmlWriter {

	private InvokerXmlWriter() {
	}

	/**
	 * @param invoker the invoker model of a valid file
	 * @param out     the stream that gets the invoker file; the writer does not close it
	 * @throws IOException when the stream refuses the bytes
	 */
	public static void write(Invoker invoker, OutputStream out) throws IOException {
		throw new UnsupportedOperationException("The invoker writer is not implemented yet.");
	}

}
