package io.opencelium.core.share.move;

import java.util.function.Predicate;
import java.util.function.UnaryOperator;

public final class NumberedNames {

	private static final int FIRST_NUMBER = 2;

	private final int maxLength;

	private final UnaryOperator<String> nameKeyOf;

	public NumberedNames(int maxLength, UnaryOperator<String> nameKeyOf) {
		this.maxLength = maxLength;
		this.nameKeyOf = nameKeyOf;
	}

	/** The name is free at this moment only: the unique index of the owner decides. */
	public String lowestFree(String name, Predicate<String> nameKeyInUse) {
		int number = FIRST_NUMBER;
		String numbered = numbered(name, number);
		while (nameKeyInUse.test(nameKeyOf(numbered))) {
			number++;
			numbered = numbered(name, number);
		}
		return numbered;
	}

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
