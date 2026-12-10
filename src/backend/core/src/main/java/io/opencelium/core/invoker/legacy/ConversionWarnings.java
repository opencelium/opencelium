package io.opencelium.core.invoker.legacy;

import java.util.ArrayList;
import java.util.List;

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
		if (warnings.size() < Conversion.MAX_WARNINGS) {
			warnings.add(new InvokerWarning(oldPart.line(), oldPath, code));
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
