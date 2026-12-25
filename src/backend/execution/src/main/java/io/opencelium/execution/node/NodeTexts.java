package io.opencelium.execution.node;

import java.util.Optional;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;

import io.opencelium.execution.path.RunJson;
import io.opencelium.execution.request.ItemLimitException;
import io.opencelium.execution.request.ItemValues;
import io.opencelium.execution.request.RequestLimits;

/**
 * Gives the values and the texts of the fields of 1 node to the writers of its request. In the preparation of a node, a
 * field with a value of the run or with a placeholder has no text yet, so a writer leaves it out. The fill gives the
 * values of the run, and the send gives each placeholder the value of its item. Thus a filled value takes the same way
 * through the writers and their checks as a value of the workflow.
 */
final class NodeTexts {

	private final Placeholders placeholders;

	private final NodeErrors errors;

	/** Gives the values of the run; {@code null} outside a fill. */
	private final RunFill run;

	/** Gives the value of an item by its name; {@code null} before the send of a node. */
	private final UnaryOperator<String> valueOf;

	private NodeTexts(Placeholders placeholders, RunFill run, UnaryOperator<String> valueOf, NodeErrors errors) {
		this.placeholders = placeholders;
		this.run = run;
		this.valueOf = valueOf;
		this.errors = errors;
	}

	/** The texts in the preparation of a node, before the values of the run and of the items are known. */
	static NodeTexts ofAPreparation(Placeholders placeholders, NodeErrors errors) {
		return new NodeTexts(placeholders, null, null, errors);
	}

	/** @param run gives the values of this execution. The placeholders have no value yet. */
	static NodeTexts ofAFill(Placeholders placeholders, RunFill run, NodeErrors errors) {
		return new NodeTexts(placeholders, run, null, errors);
	}

	/** @param values the values of the items in this send. The fields already have their values of the run. */
	static NodeTexts ofASend(Placeholders placeholders, ItemValues values, NodeErrors errors) {
		return new NodeTexts(placeholders, null, values::valueOf, errors);
	}

	/**
	 * @return the same texts for a caller that only reads a value before the value itself goes into the request. No field
	 *         gets an error there: the field gets it at its place in the order of the fields.
	 */
	NodeTexts withoutErrors() {
		return new NodeTexts(placeholders, run, valueOf, errors.ofAnotherExamination());
	}

	/**
	 * Gives a value of the run to a field that is no part of a JSON body.
	 *
	 * @param value the value of a field, or an element of its list
	 * @param field the field, which gets the error when the run has no value for it
	 * @return the value of the run in place of an {@link OpenValue}. The {@link OpenValue} itself stays with an error and
	 *         outside a fill, and each other value stays as it is.
	 */
	Object given(Object value, NodeField field) {
		// The request has a size limit for all its parts except a body that is no form.
		long maxCharacters = field.equals(NodeField.BODY) ? Long.MAX_VALUE : RequestLimits.MAX_CHARACTERS;
		return value instanceof OpenValue open && run != null ? given(open, maxCharacters, false, () -> field) : value;
	}

	/**
	 * Gives a value of the run to a part of a JSON body, which also accepts {@code null} from a reference.
	 *
	 * @param value the value of the body, or a value in it
	 * @return as {@link #given(Object, NodeField)}. The place of the value in the body gets the error. The value
	 *         {@code null} of a reference that does not permit it is {@link RunValue#NULL_OF_A_REFERENCE}.
	 */
	Object givenInTheBody(Object value) {
		if (!(value instanceof OpenValue open) || run == null) {
			return value;
		}
		Object given = given(open, Long.MAX_VALUE, true, () -> NodeField.bodyField(open.place().names()));
		return given == null && !open.canBeNull() ? RunValue.NULL_OF_A_REFERENCE : given;
	}

	/**
	 * @param value the value of a field
	 * @return a copy of the value, in which {@link #givenInTheBody} gave each value at each depth. After the last error of
	 *         the node, the other values stay open.
	 */
	Object givenAtEachDepth(Object value) {
		return run == null ? value
				: JsonCopy.of(value, part -> errors.areComplete() ? part : givenInTheBody(part));
	}

	/** @param field gives the field, whose name can be long, only for an error */
	private Object given(OpenValue open, long maxCharacters, boolean acceptsNull, Supplier<NodeField> field) {
		switch (run.outcomeOf(open, maxCharacters)) {
			case RunFill.Outcome.Given(Object value) when value != null || acceptsNull || open.canBeNull() -> {
				return value;
			}
			case RunFill.Outcome.Given _, RunFill.Outcome.NullOfAReference _ ->
				errors.nullOfAReference(field.get(), canPermitNull(open, acceptsNull, field.get()));
			case RunFill.Outcome.TooManyCharacters _ -> errors.tooManyCharactersOfTheRun(field.get());
			case RunFill.Outcome.Failed failure when open instanceof OpenValue.OfExpression ->
				errors.incorrectExpression(open.place().field().expressionAt(open.place().names()), failure);
			case RunFill.Outcome.Failed failure ->
				errors.noValueOfTheRun(field.get(), failure, canPermitNull(open, acceptsNull, field.get()));
		}
		return open;
	}

	/** @return {@code true} when a reference that permits a missing value would give the field a correct value */
	private static boolean canPermitNull(OpenValue open, boolean acceptsNull, NodeField field) {
		return acceptsNull || field.acceptsNull() || open instanceof OpenValue.OfText;
	}

	/** @return {@code true} when the run could not give this value of {@link #given(Object, NodeField)}, and not only yet */
	boolean haveNoValueFor(Object given) {
		return run != null && given instanceof OpenValue;
	}

	/**
	 * @param value the value of a field
	 * @return {@code true} when only a fill or a send can give the text of the field; the caller then does not examine the
	 *         field
	 */
	boolean areOpen(Object value) {
		return valueOf == null && (OpenValue.isIn(value) || !placeholders.namesIn(value).isEmpty());
	}

	/**
	 * Gives the size of a text with a placeholder and with values of the run. Only a send can complete it, but the fill
	 * already keeps the values. The text of the node does not count, because the value of a placeholder can be shorter than
	 * its name.
	 *
	 * @param given a value that {@link #given(Object, NodeField)} gave
	 * @return the characters of the values of the run in the text; 0 for each other value and outside a fill
	 */
	long charactersOfTheRunIn(Object given) {
		return run != null && given instanceof RunText text && areOpen(text)
				? text.textsOfTheRun().stream().mapToLong(String::length).sum() : 0;
	}

	/** @return {@code true} when only a fill can give the values of these fields, so that the node has no request yet */
	boolean areOpenIn(NodeFields fields) {
		return run == null && fields.areOpen();
	}

	/**
	 * @param value the value of a field, or an element of its list
	 * @param field the field, which gets the error of the value
	 * @return the text of the value, as {@link ValueText} describes it, with the values of its placeholders; empty for a
	 *         value with an error and for an open value
	 */
	Optional<String> of(Object value, NodeField field) {
		Object given = given(value, field);
		if (!RunValue.isObjectOrList(given) && areOpen(given)) {
			return Optional.empty();
		}
		try {
			return ValueText.of(given, this::filled, field, errors);
		}
		catch (ItemLimitException limit) {
			errors.aboveAnItemLimit(field, limit.limit());
			return Optional.empty();
		}
	}

	/**
	 * @param value the value of a field of a filled node, or of a field that does not go out
	 * @param field the field, which gets the error of the value
	 * @return the text of the value, in which each placeholder is still its text and an escaped one has no backslash; empty
	 *         for a value with an error and for a value that the run did not give
	 */
	Optional<String> withPlaceholders(Object value, NodeField field) {
		Object given = given(value, field);
		return given instanceof OpenValue ? Optional.empty()
				: ValueText.of(given, placeholders::withoutEscapes, field, errors);
	}

	/**
	 * @param value the value of a body
	 * @return the JSON text of the value, in which each text has the values of its placeholders and stays a text; empty
	 *         when the body has an error or is open
	 */
	Optional<String> ofJson(Object value) {
		Object given = givenAtEachDepth(value);
		if (areOpen(given)) {
			return Optional.empty();
		}
		try {
			Optional<String> text = RunJson.textOf(RunValue.jsonOf(given, this::filled));
			if (text.isEmpty()) {
				errors.tooManyLevels();
			}
			return text;
		}
		catch (ItemLimitException limit) {
			errors.aboveAnItemLimit(NodeField.BODY, limit.limit());
			return Optional.empty();
		}
	}

	/**
	 * Fills a value that stays a JSON value, before a writer gives it a text.
	 *
	 * @param value the value of a field that is not open
	 * @param field the field, which gets the error of an item above a limit
	 * @return the JSON value, in which each text has the values of its placeholders; {@code null} with an error
	 */
	Object filledIn(Object value, NodeField field) {
		try {
			return RunValue.jsonOf(value, this::filled);
		}
		catch (ItemLimitException limit) {
			errors.aboveAnItemLimit(field, limit.limit());
			return null;
		}
	}

	private String filled(String text) {
		return valueOf == null ? text : placeholders.fill(text, valueOf);
	}

}
