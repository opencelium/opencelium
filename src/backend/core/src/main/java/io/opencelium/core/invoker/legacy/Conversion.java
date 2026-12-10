package io.opencelium.core.invoker.legacy;

import java.util.List;

import io.opencelium.core.invoker.InvokerWarning;
import io.opencelium.core.invoker.XmlElement;

/**
 * The result of the conversion of an old invoker file: the element tree of the converted invoker and the conversion
 * warnings, or the result of a conversion that stopped at its size limit. A conversion that stopped has no invoker and
 * no warning: the warnings before the stop would depend on the order of the file.
 *
 * @param invoker  the root element of the converted invoker, an invoker of format version 1; each element has the line
 *                 number of its old part; {@code null} when the conversion is too large
 * @param warnings the conversion warnings, each with the line number and the element path of its old part; at most
 *                 {@value #MAX_WARNINGS}, the first ones in the order of the file; none when the conversion is too
 *                 large
 * @param tooLarge {@code true} when the bytes that the converter adds to the XML form passed the size limit of the
 *                 conversion: the converter stopped, and the XML form of the converted invoker is larger than the limit
 */
public record Conversion(XmlElement invoker, List<InvokerWarning> warnings, boolean tooLarge) {

	/** The largest number of conversion warnings of 1 file. */
	public static final int MAX_WARNINGS = 100;

	public Conversion {
		warnings = List.copyOf(warnings);
		if (warnings.size() > MAX_WARNINGS) {
			throw new IllegalArgumentException("A conversion has " + MAX_WARNINGS + " warnings or less.");
		}
		if (tooLarge == (invoker != null)) {
			throw new IllegalArgumentException("A conversion that is too large has no invoker; another one has it.");
		}
	}

	/** @return the conversion that made the converted invoker */
	static Conversion of(XmlElement invoker, List<InvokerWarning> warnings) {
		return new Conversion(invoker, warnings, false);
	}

	/** @return the conversion that stopped at its size limit, without an invoker and without a warning */
	static Conversion stoppedAtLimit() {
		return new Conversion(null, List.of(), true);
	}

}
