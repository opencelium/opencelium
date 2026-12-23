package io.opencelium.core.invoker.store;

import java.util.Locale;

import io.opencelium.common.invoker.InvokerFormat;
import io.opencelium.core.share.move.NumberedNames;

/**
 * The rules of an invoker name of 1 owner: the name key in which 2 invoker names differ, and the name with a number
 * that a new invoker, or an invoker that moves to a new owner, gets when the owner has an invoker with its name
 * already.
 */
final class InvokerNames {

	/** The rule for an invoker name that the owner uses already. */
	static final NumberedNames NUMBERED = new NumberedNames(InvokerFormat.NAME_MAX_LENGTH, InvokerNames::nameKey);

	private InvokerNames() {
	}

	/**
	 * @param name an invoker name
	 * @return the form in which the invoker names of 1 owner differ: the name in lower case, the same in each locale
	 */
	static String nameKey(String name) {
		return name.toLowerCase(Locale.ROOT);
	}

}
