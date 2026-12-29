package io.opencelium.core.share.move;

import java.util.function.Predicate;
import java.util.function.UnaryOperator;

/**
 * The rule for a resource name that its owner uses already: the name gets {@code _} and a number, for example
 * {@code GitHub_2}.
 */
public final class NumberedNames {

	private static final int FIRST_NUMBER = 2;

	private final int maxLength;

	private final UnaryOperator<String> nameKeyOf;

	/**
	 * @param maxLength in Unicode code points
	 * @param nameKeyOf gives the form in which the names of 1 owner differ
	 */
	public NumberedNames(int maxLength, UnaryOperator<String> nameKeyOf) {
		this.maxLength = maxLength;
		this.nameKeyOf = nameKeyOf;
	}

	/**
	 * The result is free at the time of the lookup only: the unique index of the owner refuses it when another write
	 * takes it first.
	 */
	public String lowestFree(String name, Predicate<String> nameKeyInUse) {
		int number = FIRST_NUMBER;
		String numbered = numbered(name, number);
		while (nameKeyInUse.test(nameKeyOf(numbered))) {
			number++;
			numbered = numbered(name, number);
		}
		return numbered;
	}

	/** A name that is too long is cut, and the number stays whole. */
	String numbered(String name, int number) {
		String suffix = "_" + number;
		int room = maxLength - suffix.length();
		if (name.codePointCount(0, name.length()) <= room) {
			return name + suffix;
		}
		return name.substring(0, name.offsetByCodePoints(0, room)) + suffix;
	}

	String nameKeyOf(String name) {
		return nameKeyOf.apply(name);
	}

}
