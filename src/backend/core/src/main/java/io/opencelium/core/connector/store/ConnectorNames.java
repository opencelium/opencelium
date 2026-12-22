package io.opencelium.core.connector.store;

import java.util.function.Predicate;

import io.opencelium.core.connector.shared.FieldRules;

/**
 * The rule of a connector name that the owner uses already: the name with a number that a connector gets when it moves
 * to a new owner who has a connector with its name.
 */
final class ConnectorNames {

	/** The first number for a name that the owner uses already. */
	private static final int FIRST_NUMBER = 2;

	private ConnectorNames() {
	}

	/**
	 * @param name   a connector name that the owner uses already
	 * @param number the number for the name, 2 or more
	 * @return the name with {@code _} and the number, cut to the longest connector name with the number whole
	 */
	static String numbered(String name, int number) {
		String suffix = "_" + number;
		int room = FieldRules.NAME_MAX_LENGTH - suffix.length();
		if (name.codePointCount(0, name.length()) <= room) {
			return name + suffix;
		}
		return name.substring(0, name.offsetByCodePoints(0, room)) + suffix;
	}

	/**
	 * The numbered name with the lowest free number, from 2 up: the first number whose name key no connector of the
	 * owner has. The caller gives the lookup, so the result is free at the time of the lookup only, and the unique
	 * index of the owner refuses it when another write takes it first.
	 *
	 * @param name         a connector name that the owner uses already
	 * @param nameKeyInUse tells whether a connector of the owner has the name key
	 * @return the name with {@code _} and the lowest free number, as {@link #numbered} gives it
	 */
	static String lowestFreeNumbered(String name, Predicate<String> nameKeyInUse) {
		int number = FIRST_NUMBER;
		String numbered = numbered(name, number);
		while (nameKeyInUse.test(ConnectorDocument.nameKeyOf(numbered))) {
			number++;
			numbered = numbered(name, number);
		}
		return numbered;
	}

}
