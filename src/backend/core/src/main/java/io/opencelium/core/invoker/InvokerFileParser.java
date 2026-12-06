package io.opencelium.core.invoker;

import java.util.List;

/**
 * The XML reader of an invoker file. It refuses a document type definition, reads no external entity or resource,
 * and stops at an element deeper than 64 levels.
 */
class InvokerFileParser {

	/**
	 * @param file the bytes of 1 invoker file
	 * @return the errors of the file; empty when the file is safe and well-formed XML
	 */
	List<CheckError> parse(byte[] file) {
		throw new UnsupportedOperationException();
	}

}
