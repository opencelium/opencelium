package io.opencelium.core.invoker.legacy;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

import io.opencelium.core.invoker.InvokerWarning;
import io.opencelium.core.invoker.WarningCode;
import io.opencelium.core.invoker.XmlElement;

/**
 * The conversion warnings of 1 conversion. It keeps the first {@value Conversion#MAX_WARNINGS} warnings in the order in
 * which the converter gives them, which is the order of the file, and it drops the others.
 */
final class ConversionWarnings {

	private final List<InvokerWarning> warnings = new ArrayList<>();

	/**
	 * @param oldPart the element of the old file that the warning is about
	 * @param oldPath the element path of the old part, in the XPath form
	 * @param code    the warning code
	 */
	void add(XmlElement oldPart, String oldPath, WarningCode code) {
		add(oldPart, () -> oldPath, code);
	}

	/**
	 * Adds a warning with a path that costs work to build, for example the path of a field in a deep body. The path is
	 * built only when the warning is kept, so a file with many warnings builds {@value Conversion#MAX_WARNINGS} paths at
	 * most.
	 *
	 * @param oldPart the element of the old file that the warning is about
	 * @param oldPath gives the element path of the old part, in the XPath form
	 * @param code    the warning code
	 */
	void add(XmlElement oldPart, Supplier<String> oldPath, WarningCode code) {
		if (warnings.size() < Conversion.MAX_WARNINGS) {
			warnings.add(new InvokerWarning(oldPart.line(), oldPath.get(), code));
		}
	}

	/** @return the number of warnings kept so far: the position that the next warning of the file gets */
	int count() {
		return warnings.size();
	}

	/** @return a copy of the warnings in the order in which the converter gave them */
	List<InvokerWarning> all() {
		return List.copyOf(warnings);
	}

}
