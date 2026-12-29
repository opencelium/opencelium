package io.opencelium.core.invoker.legacy;

import io.opencelium.common.invoker.InvokerFormat;
import io.opencelium.core.invoker.model.LocatedInvoker;
import io.opencelium.core.invoker.model.XmlElement;
import io.opencelium.core.invoker.rules.InvokerRules;

/**
 * A part that the converter has no rule for stays in the converted tree as it is, so that the check names it in an
 * error.
 */
public final class LegacyInvokerConverter {

	private static final String ROOT_ELEMENT = "invoker";

	public boolean isOldFile(XmlElement root) {
		return root.name().equals(ROOT_ELEMENT) && root.attribute(InvokerFormat.VERSION_ATTRIBUTE) == null;
	}

	public Conversion convert(XmlElement root, long maxXmlBytes) {
		ConversionWarnings warnings = new ConversionWarnings();
		SizeLimit limit = new SizeLimit(maxXmlBytes);
		InvokerPartConversion conversion = new InvokerPartConversion(warnings, limit);
		XmlElement converted = conversion.convert(root);
		return limit.passed() ? Conversion.stoppedAtLimit()
				: Conversion.of(DocumentOrder.of(converted), warnings.all(), conversion.changes());
	}

	/**
	 * The caller must examine the invoker of the result again: it can differ from the invoker that gave {@code model}.
	 */
	public Conversion secondPass(Conversion conversion, LocatedInvoker model, InvokerRules rules) {
		return SecondPass.apply(conversion, model, rules);
	}

}
