package io.opencelium.core.connector.store;

/**
 * The rule of a connector name that the owner uses already: the name with a number that a connector gets when it moves
 * to a new owner who has a connector with its name.
 */
final class ConnectorNames {

	private ConnectorNames() {
	}

	/**
	 * @param name   a connector name that the owner uses already
	 * @param number the number for the name, 2 or more
	 * @return the name with {@code _} and the number, cut to the longest connector name with the number whole
	 */
	static String numbered(String name, int number) {
		throw new UnsupportedOperationException();
	}

}
