package io.opencelium.core.workflow.rules;

import java.math.BigDecimal;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Iterator;
import java.util.Optional;

import org.bson.types.Decimal128;

/**
 * The limits of a draft, which come from the form that the database keeps: the levels, the digits and the exponent of a
 * number, and the character U+0000 in a key.
 */
final class DraftLimits {

	/** The largest number of levels: the draft is the first level, and each object and each list in it is 1 more. */
	static final int MAX_LEVELS = 100;

	/** The largest number of digits of a number. */
	static final int MAX_DIGITS = 34;

	private static final char NUL = '\0';

	private DraftLimits() {
	}

	/**
	 * Finds a part below the last level. The other rules go through a draft with recursion, so this rule runs before
	 * them. It uses no recursion itself, and it keeps 1 open object or list for each level.
	 *
	 * @param draft the draft, a JSON object
	 * @return the first object or list, in the order of the body, that is below the level {@value #MAX_LEVELS}
	 */
	static Optional<JsonPart> firstPartBelowTheLastLevel(JsonPart draft) {
		Deque<Iterator<JsonPart>> open = new ArrayDeque<>();
		open.push(draft.children().iterator());
		while (!open.isEmpty()) {
			if (!open.peek().hasNext()) {
				open.pop();
				continue;
			}
			JsonPart part = open.peek().next();
			if (part.isObject() || part.isList()) {
				if (open.size() == MAX_LEVELS) {
					return Optional.of(part);
				}
				open.push(part.children().iterator());
			}
		}
		return Optional.empty();
	}

	/**
	 * Names each number that the database cannot keep and each key with the character U+0000, in the value and at each
	 * depth in it. The levels of the draft are in their limit, so the recursion has a limit too.
	 *
	 * @param value any JSON value of a draft
	 */
	static void examine(JsonPart value, Findings errors) {
		if (value.value() instanceof Number number && !isInLimits(number)) {
			errors.add(value, CheckCode.OUTSIDE_LIMITS);
		}
		value.children().forEach(child -> {
			if (child.step() instanceof String key && key.indexOf(NUL) >= 0) {
				errors.add(child, CheckCode.CONTROL_CHARACTER);
			}
			examine(child, errors);
		});
	}

	/**
	 * A number has {@value #MAX_DIGITS} digits or less, and an exponent that the decimal type of the database has. The
	 * conversion to that type throws an exception for each other exponent. It accepts more digits when the last ones
	 * are zeros, but it drops these zeros, so the digits have their own limit.
	 */
	private static boolean isInLimits(Number number) {
		if (number instanceof Integer || number instanceof Long) {
			return true;
		}
		try {
			BigDecimal decimal = number instanceof BigDecimal exact ? exact : new BigDecimal(number.toString());
			if (decimal.precision() > MAX_DIGITS) {
				return false;
			}
			new Decimal128(decimal);
			return true;
		}
		catch (NumberFormatException refused) {
			return false;
		}
	}

}
