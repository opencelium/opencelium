package io.opencelium.core.invoker.legacy;

import io.opencelium.common.invoker.InvokerFormat;
import io.opencelium.core.invoker.XmlElement;

/**
 * The converter of an old invoker file of OpenCelium 5: a file whose root element {@code invoker} has no attribute
 * {@code formatVersion}. It makes the element tree of an invoker of format version 1 from the element tree of the old
 * file, in memory, and gives the conversion warnings. It keeps no text of the file and no state between 2 conversions,
 * so 1 converter serves all callers.
 * <p>
 * A part that no rule names keeps its name, its attributes, its text and its child elements. Each converted element has
 * the line of its old part, and the converted tree has the numbers of the start tags in the order of the converted
 * invoker, so a path writer finds each element by them.
 */
public final class LegacyInvokerConverter {

	private static final String ROOT_ELEMENT = "invoker";

	/**
	 * @param root the root element of a file that is safe and well-formed XML
	 * @return {@code true} when the file is an old invoker file: the root element is {@code invoker}, and it has no
	 *         attribute {@code formatVersion}
	 */
	public boolean isOldFile(XmlElement root) {
		return root.name().equals(ROOT_ELEMENT) && root.attribute(InvokerFormat.VERSION_ATTRIBUTE) == null;
	}

	/**
	 * The conversion with a limit of the size of the XML form of the converted invoker. The converter counts the bytes
	 * that it adds to the XML form: for each pair <code>{a:b}</code> of the file, the bytes in UTF-8 of the name of the
	 * computed item, of its text <code>{a}:{b}</code>, and of the placeholder <code>{name}</code> that replaces the pair
	 * in the old item. The XML form holds each of these parts, so it is at least as large as the count. When the count
	 * passes the limit, the converter stops, and the conversion is too large: it has no converted invoker and no
	 * warning, because the warnings before the stop would depend on the order of the file. The count passes the limit
	 * only when it is larger than the limit.
	 *
	 * @param root        the root element of an old invoker file that is safe and well-formed XML
	 * @param maxXmlBytes the largest size of the XML form of the converted invoker in bytes
	 * @return the element tree of the converted invoker and the conversion warnings, or a conversion that is too large
	 */
	public Conversion convert(XmlElement root, long maxXmlBytes) {
		ConversionWarnings warnings = new ConversionWarnings();
		SizeLimit limit = new SizeLimit(maxXmlBytes);
		XmlElement converted = new InvokerPartConversion(warnings, limit).convert(root);
		return limit.passed() ? Conversion.stoppedAtLimit()
				: Conversion.of(DocumentOrder.of(converted), warnings.all());
	}

}
