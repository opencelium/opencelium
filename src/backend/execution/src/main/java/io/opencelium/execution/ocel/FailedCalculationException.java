package io.opencelium.execution.ocel;

import java.util.Optional;

import io.opencelium.execution.ocel.ReadingPlace.Field;
import io.opencelium.execution.ocel.ReadingPlace.OperatorSide;
import io.opencelium.execution.path.ExceededLimit;

/** A value of a run and a text of an expression can be a credential, so no message here has one. */
final class FailedCalculationException extends RuntimeException {

	private static final long serialVersionUID = 1L;

	private final CalculationError error;

	private final int position;

	private final MissingReason reason;

	private FailedCalculationException(CalculationError error, int position, MissingReason reason, String message) {
		// No stack trace, because a run can calculate an expression many times.
		super(message, null, false, false);
		this.error = error;
		this.position = position;
		this.reason = reason;
	}

	private FailedCalculationException(CalculationError error, int position, String message) {
		this(error, position, null, message);
	}

	static FailedCalculationException missingValue(MissingReason reason, int position) {
		return new FailedCalculationException(CalculationError.MISSING_VALUE, position, reason, switch (reason) {
			case NOT_EXECUTED -> "The reference has no value, because its node or its LOOP did not execute, or because"
					+ " the node got no response.";
			case NO_ROUND -> "The reference has no value, because its LOOP does not have the round, or its node"
					+ " does not have the request.";
			case NO_PART -> "The reference has no value, because the request, the response or the start data does not have"
					+ " the part.";
			case NO_VARIABLE -> "The reference has no value, because the run has no global variable with the name.";
			case NO_ITEM -> "The placeholder has no value, because the node has no connector, or because the connector has"
					+ " no public item with the name and with a value.";
			case NOT_READABLE -> "The reference has no value, because its path cannot read a body that is a text.";
			case NO_PLACE -> "The reference has no value, because its path gives no result.";
		});
	}

	static FailedCalculationException wrongType(ReadingPlace place, String accepted, ValueType type) {
		CalculationError error = place instanceof Field ? CalculationError.WRONG_RESULT : CalculationError.WRONG_TYPE;
		return new FailedCalculationException(error, place.position(), place.subject() + " accepts only " + accepted
				+ ", but its " + place.valueName() + " is " + type.description() + ".");
	}

	static FailedCalculationException noNumber(ReadingPlace place, ValueType type) {
		return withoutNumber(CalculationError.WRONG_TYPE, place,
				"its " + place.valueName() + " is " + type.description());
	}

	static FailedCalculationException textWithoutNumber(ReadingPlace place) {
		return withoutNumber(CalculationError.INCORRECT_VALUE, place,
				"its " + place.valueName() + " is a text that is no number");
	}

	static FailedCalculationException exponentTooLarge(ReadingPlace place) {
		return withoutNumber(CalculationError.INCORRECT_VALUE, place,
				"the exponent of its " + place.valueName() + " is too large or too small");
	}

	private static FailedCalculationException withoutNumber(CalculationError error, ReadingPlace place, String cause) {
		String work = place instanceof OperatorSide ? "compares 2 numbers" : "reads a number";
		return new FailedCalculationException(error, place.position(),
				place.subject() + " " + work + ", but " + cause + ".");
	}

	static FailedCalculationException otherContent(ReadingPlace place, String accepted) {
		return new FailedCalculationException(CalculationError.INCORRECT_VALUE, place.position(), place.subject()
				+ " accepts only " + accepted + ", but its " + place.valueName() + " has another content.");
	}

	/**
	 * The numbers in these messages are from {@code NumberReader}, {@code RunJson} and {@code ResponseDocuments}. They
	 * are fixed texts, because the language of the computer can change the form of a number.
	 */
	static FailedCalculationException tooManyDigits(ReadingPlace place) {
		return new FailedCalculationException(CalculationError.ABOVE_LIMIT, place.position(),
				place.subject() + " reads only numbers with 1,000 digits or less, but its " + place.valueName()
						+ " has a number with more digits.");
	}

	static FailedCalculationException tooManyDigitsOfTheResult(ReadingPlace place) {
		return new FailedCalculationException(CalculationError.ABOVE_LIMIT, place.position(),
				place.subject() + " gives only a number with 1,000 digits or less, but its result has more digits.");
	}

	static FailedCalculationException tooManyLevelsOfAText(ReadingPlace place) {
		return new FailedCalculationException(CalculationError.ABOVE_LIMIT, place.position(), place.subject()
				+ " reads only a JSON text with 1,000 levels or less, but its " + place.valueName() + " has more levels.");
	}

	static FailedCalculationException tooManyLevelsOfAValue(ReadingPlace place) {
		return new FailedCalculationException(CalculationError.ABOVE_LIMIT, place.position(), place.subject()
				+ " writes only a value with 1,100 levels or less, but its " + place.valueName() + " has more levels.");
	}

	static FailedCalculationException patternTooLarge(ReadingPlace place) {
		return new FailedCalculationException(CalculationError.ABOVE_LIMIT, place.position(),
				place.subject() + " cannot compare its " + place.valueName()
						+ " with its pattern, because the pattern is too large for the stack of the thread.");
	}

	static FailedCalculationException secretNotPermitted(ReadingPlace place) {
		return new FailedCalculationException(CalculationError.SECRET_NOT_PERMITTED, place.position(),
				place.subject() + " does not accept a secret, but its " + place.valueName()
						+ " comes from a secret global variable.");
	}

	static FailedCalculationException secretInRequest(int position) {
		return new FailedCalculationException(CalculationError.SECRET_IN_REQUEST, position,
				"The reference reads a part of a request that got the value of a secret global variable.");
	}

	static FailedCalculationException aboveLimit(ExceededLimit limit, int position) {
		String name = switch (limit) {
			case RESPONSE_SIZE -> "the size of a body";
			case LEVELS -> "the levels of a body";
			case DIGITS -> "the digits of a number";
			case TIME -> "the time of a path";
			case MEMORY -> "the memory of a path";
			case COMPARISON -> "a value that a filter compares";
		};
		return new FailedCalculationException(CalculationError.ABOVE_LIMIT, position,
				"The reference goes above the limit for " + name + ".");
	}

	static FailedCalculationException aboveMemory(int position) {
		return new FailedCalculationException(CalculationError.ABOVE_LIMIT, position,
				"The calculation goes above the limit for the memory of a calculation.");
	}

	/** A message of its own, because a higher setting does not help here. */
	static FailedCalculationException aboveMemoryOfTheProcess(int position) {
		return new FailedCalculationException(CalculationError.ABOVE_LIMIT, position,
				"The calculation goes above the limit for the memory of all calculations of the process.");
	}

	static FailedCalculationException aboveTime(int position) {
		return new FailedCalculationException(CalculationError.ABOVE_LIMIT, position,
				"The calculation goes above the limit for the time of a calculation.");
	}

	<T> CalculationResult.Failed<T> result() {
		return new CalculationResult.Failed<>(error, position, Optional.ofNullable(reason), getMessage());
	}

}
