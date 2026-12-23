package io.opencelium.core.share.move;

import java.util.function.Predicate;
import java.util.function.UnaryOperator;

/**
 * The rule for a resource name that its owner uses already: the name gets {@code _} and a number, for example
 * {@code GitHub_2}. The feature of the resource gives its longest name and the form in which its names differ.
 */
public final class NumberedNames {

	private final int maxLength;

	private final UnaryOperator<String> nameKeyOf;

	/**
	 * @param maxLength the longest name of the feature, in Unicode code points
	 * @param nameKeyOf gives the name key of a name: the form in which the names of 1 owner differ
	 */
	public NumberedNames(int maxLength, UnaryOperator<String> nameKeyOf) {
		this.maxLength = maxLength;
		this.nameKeyOf = nameKeyOf;
	}

	/**
	 * The numbered name with the lowest free number, from 2 up: the first number whose name key no resource of the owner
	 * has. The caller gives the lookup, so the result is free at the time of the lookup only, and the unique index of
	 * the owner refuses it when another write takes it first.
	 *
	 * @param name         a name that the owner uses already
	 * @param nameKeyInUse tells whether a resource of the owner has the name key
	 * @return the name with {@code _} and the lowest free number, as {@link #numbered} gives it
	 */
	public String lowestFree(String name, Predicate<String> nameKeyInUse) {
		throw new UnsupportedOperationException("not implemented");
	}

	/**
	 * @param name   a name that the owner uses already
	 * @param number the number for the name, 2 or more
	 * @return the name with {@code _} and the number, cut to the longest name with the number whole
	 */
	String numbered(String name, int number) {
		throw new UnsupportedOperationException("not implemented");
	}

	/** @return the name key of the name, as the feature of the resource gives it */
	String nameKeyOf(String name) {
		throw new UnsupportedOperationException("not implemented");
	}

}
