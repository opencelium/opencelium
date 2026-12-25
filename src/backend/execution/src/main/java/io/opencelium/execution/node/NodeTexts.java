package io.opencelium.execution.node;

import java.util.Optional;
import java.util.function.UnaryOperator;

import io.opencelium.execution.path.RunJson;
import io.opencelium.execution.request.ItemLimitException;
import io.opencelium.execution.request.ItemValues;

/**
 * Gives the texts of the fields of 1 node to the writers of its request. In the preparation of a node, a field with a
 * placeholder has no text yet, so a writer leaves it out. At a send, each placeholder gets the value of its item. Thus a
 * filled value takes the same way through the writers and their checks as a value of the workflow.
 */
final class NodeTexts {

	private final Placeholders placeholders;

	private final NodeErrors errors;

	/** Gives the value of an item by its name; {@code null} in the preparation of a node. */
	private final UnaryOperator<String> valueOf;

	private NodeTexts(Placeholders placeholders, UnaryOperator<String> valueOf, NodeErrors errors) {
		this.placeholders = placeholders;
		this.valueOf = valueOf;
		this.errors = errors;
	}

	/** The texts in the preparation of a node, before the values of the items are known. */
	static NodeTexts ofAPreparation(Placeholders placeholders, NodeErrors errors) {
		return new NodeTexts(placeholders, null, errors);
	}

	/** @param values the values of the items in this send */
	static NodeTexts ofASend(Placeholders placeholders, ItemValues values, NodeErrors errors) {
		return new NodeTexts(placeholders, values::valueOf, errors);
	}

	/**
	 * @param value the JSON value of a field
	 * @return {@code true} when only a send can give the text of the field; the caller then does not examine the field
	 */
	boolean areOpen(Object value) {
		return valueOf == null && haveAPlaceholder(value);
	}

	/** @return {@code true} when a text of the JSON value names an item */
	boolean haveAPlaceholder(Object value) {
		return !placeholders.namesIn(value).isEmpty();
	}

	/**
	 * @param value the JSON value of a field that is not open, or an element of it
	 * @param field the field, which gets the error of the value
	 * @return the text of the value, as {@link ValueText} describes it, with the values of its placeholders; empty for a
	 *         value with an error
	 */
	Optional<String> of(Object value, NodeField field) {
		try {
			return ValueText.of(value, field, errors).map(this::filled);
		}
		catch (ItemLimitException limit) {
			errors.aboveAnItemLimit(field, limit.limit());
			return Optional.empty();
		}
	}

	/**
	 * Gives a text that is only read, before the text itself goes into the request.
	 *
	 * @param text the text of a field that is not open
	 * @return the text with the values of its placeholders. It is empty for an item above a limit, and no field gets an
	 *         error for it: {@link #of} gives the error to the field at its place in the order of the fields.
	 */
	Optional<String> ofTheReader(String text) {
		try {
			return Optional.of(filled(text));
		}
		catch (ItemLimitException limit) {
			return Optional.empty();
		}
	}

	/**
	 * @param value the JSON value of a body that is not open
	 * @return the JSON text of the value, in which each text has the values of its placeholders and stays a text; empty
	 *         when the body has an error
	 */
	Optional<String> ofJson(Object value) {
		try {
			Optional<String> text = RunJson.textOf(value, this::filled);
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
	 * @param value the JSON value of a field that is not open
	 * @param field the field, which gets the error of an item above a limit
	 * @return a copy of the value, in which each text has the values of its placeholders; {@code null} with an error
	 */
	Object filledIn(Object value, NodeField field) {
		try {
			return JsonCopy.of(value, this::filled);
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
