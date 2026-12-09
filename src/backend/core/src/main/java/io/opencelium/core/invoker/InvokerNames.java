package io.opencelium.core.invoker;

/**
 * The rules of an invoker name of 1 owner: the name key in which 2 invoker names differ, and the name with a number
 * that a new invoker gets when the owner has an invoker with its name already.
 */
final class InvokerNames {

	private InvokerNames() {
	}

	/**
	 * @param name an invoker name
	 * @return the form in which the invoker names of 1 owner differ: the name in lower case, the same in each locale
	 */
	static String nameKey(String name) {
		throw new UnsupportedOperationException("not implemented");
	}

	/**
	 * @param name   an invoker name that the owner uses already
	 * @param number the number for the name, 2 or more
	 * @return the name with {@code _} and the number, cut to the longest invoker name with the number whole
	 */
	static String numbered(String name, int number) {
		throw new UnsupportedOperationException("not implemented");
	}

}
