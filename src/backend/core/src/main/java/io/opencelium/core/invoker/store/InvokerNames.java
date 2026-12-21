package io.opencelium.core.invoker.store;

import java.util.Locale;
import java.util.function.Predicate;

import io.opencelium.common.invoker.InvokerFormat;

/**
 * The rules of an invoker name of 1 owner: the name key in which 2 invoker names differ, and the name with a number
 * that a new invoker, or an invoker that moves to a new owner, gets when the owner has an invoker with its name
 * already.
 */
final class InvokerNames {

	/** The first number for a name that the owner uses already. */
	private static final int FIRST_NUMBER = 2;

	private InvokerNames() {
	}

	/**
	 * @param name an invoker name
	 * @return the form in which the invoker names of 1 owner differ: the name in lower case, the same in each locale
	 */
	static String nameKey(String name) {
		return name.toLowerCase(Locale.ROOT);
	}

	/**
	 * @param name   an invoker name that the owner uses already
	 * @param number the number for the name, 2 or more
	 * @return the name with {@code _} and the number, cut to the longest invoker name with the number whole
	 */
	static String numbered(String name, int number) {
		String suffix = "_" + number;
		int room = InvokerFormat.NAME_MAX_LENGTH - suffix.length();
		if (name.codePointCount(0, name.length()) <= room) {
			return name + suffix;
		}
		return name.substring(0, name.offsetByCodePoints(0, room)) + suffix;
	}

	/**
	 * The numbered name with the lowest free number, from 2 up: the first number whose name key no invoker of the owner
	 * has. The caller gives the lookup, so the result is free at the time of the lookup only, and the unique index of
	 * the owner refuses it when another write takes it first.
	 *
	 * @param name         an invoker name that the owner uses already
	 * @param nameKeyInUse tells whether an invoker of the owner has the name key
	 * @return the name with {@code _} and the lowest free number, as {@link #numbered} gives it
	 */
	static String lowestFreeNumbered(String name, Predicate<String> nameKeyInUse) {
		int number = FIRST_NUMBER;
		String numbered = numbered(name, number);
		while (nameKeyInUse.test(nameKey(numbered))) {
			number++;
			numbered = numbered(name, number);
		}
		return numbered;
	}

}
