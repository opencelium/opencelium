package io.opencelium.core.invoker.store;

import java.util.Locale;

import io.opencelium.common.invoker.InvokerFormat;
import io.opencelium.core.share.move.NumberedNames;

final class InvokerNames {

	static final NumberedNames NUMBERED = new NumberedNames(InvokerFormat.NAME_MAX_LENGTH, InvokerNames::nameKey);

	private InvokerNames() {
	}

	/**
	 * The database keeps the result, and the unique index compares it: another rule here needs a change of each stored
	 * invoker.
	 */
	static String nameKey(String name) {
		return name.toLowerCase(Locale.ROOT);
	}

}
