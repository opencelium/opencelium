package io.opencelium.core.invoker.legacy;

import io.opencelium.core.invoker.XmlElement;

/**
 * The converter of an old invoker file of OpenCelium 5: a file whose root element {@code invoker} has no attribute
 * {@code formatVersion}. It makes the element tree of an invoker of format version 1 from the element tree of the old
 * file, in memory, and gives the conversion warnings. It keeps no text of the file.
 */
public final class LegacyInvokerConverter {

	/**
	 * @param root the root element of an old invoker file that is safe and well-formed XML
	 * @return the element tree of the converted invoker and the conversion warnings
	 */
	public Conversion convert(XmlElement root) {
		throw new UnsupportedOperationException("The conversion of an old invoker file is not implemented.");
	}

}
