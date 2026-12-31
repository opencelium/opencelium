package io.opencelium.execution.node;

import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;

import io.opencelium.execution.ocel.MissingReason;
import io.opencelium.execution.path.RunJson;
import io.opencelium.execution.reference.WorkflowReference;
import io.opencelium.execution.request.ItemLimitException;
import io.opencelium.execution.request.ItemValues;
import io.opencelium.execution.request.RequestLimits;

final class NodeTexts {

	private final Placeholders placeholders;

	private final NodeErrors errors;

	/** {@code null} in a preparation and at the send of an {@code operation} node. */
	private final RunFill run;

	/**
	 * {@code null} except at the send of an {@code operation} node, whose fields then have their values of the run
	 * already.
	 */
	private final UnaryOperator<String> valueOf;

	private NodeTexts(Placeholders placeholders, RunFill run, UnaryOperator<String> valueOf, NodeErrors errors) {
		this.placeholders = placeholders;
		this.run = run;
		this.valueOf = valueOf;
		this.errors = errors;
	}

	static NodeTexts ofAPreparation(Placeholders placeholders, NodeErrors errors) {
		return new NodeTexts(placeholders, null, null, errors);
	}

	static NodeTexts ofAFill(Placeholders placeholders, RunFill run, NodeErrors errors) {
		return new NodeTexts(placeholders, run, null, errors);
	}

	static NodeTexts ofASend(Placeholders placeholders, ItemValues values, NodeErrors errors) {
		return new NodeTexts(placeholders, null, values::valueOf, errors);
	}

	/**
	 * For a caller that reads a value before its field has its turn: the field gets the error only then, in the order
	 * of the fields.
	 */
	NodeTexts withoutErrors() {
		return new NodeTexts(placeholders, run, valueOf, errors.ofAnotherExamination());
	}

	Object given(Object value, NodeField field) {
		// No limit for a body here: the fields of a form are counted later, 1 pair after the other, and another body
		// has only the limits of the run.
		long maxCharacters = field.equals(NodeField.BODY) ? Long.MAX_VALUE : RequestLimits.MAX_CHARACTERS;
		return value instanceof OpenValue open ? given(open, maxCharacters, false, () -> field) : value;
	}

	Object givenInJson(Object value) {
		if (!(value instanceof OpenValue open)) {
			return value;
		}
		Object given = given(open, Long.MAX_VALUE, true, open.place()::asField);
		return given == null && !open.canBeNull() ? RunValue.NULL_OF_A_REFERENCE : given;
	}

	/** Gives the error that the expression has when it asks for {@code reference}, which the run cannot give. */
	void unaskedReference(OpenValue.OfExpression open, WorkflowReference reference) {
		OpenValue alone = new OpenValue.OfReference(new OpenValue.Reference(reference), open.secretUse(), open.place());
		if (run.outcomeOf(alone, Long.MAX_VALUE, errors) instanceof RunFill.Outcome.Failed(NodeErrorCode code,
				MissingReason reason, int _, String cause)) {
			int position = open.expression().positionOf(reference::equals).orElseThrow();
			errors.incorrectExpression(textOfTheExpression(open),
					new RunFill.Outcome.Failed(code, reason, position, cause));
		}
	}

	Object givenAtEachDepth(Object value) {
		return valueOf != null ? value
				: JsonCopy.of(value, part -> errors.areComplete() ? part : givenInJson(part));
	}

	private Object given(OpenValue open, long maxCharacters, boolean acceptsNull, Supplier<NodeField> field) {
		if (open.secretUse() instanceof SecretUse.AtAnotherPlace(Integer position)) {
			errors.secretAtAnotherPlace(
					open instanceof OpenValue.OfExpression ? textOfTheExpression(open) : field.get(), position);
			return open;
		}
		if (run == null) {
			examineSecretsInInputsOf(open);
			return open;
		}
		if (errors.areComplete() || open.secretUse() instanceof SecretUse.InAHeader header
				&& !run.canGive(header.addresses().keySet())) {
			return open;
		}
		switch (run.outcomeOf(open, maxCharacters, errors)) {
			case RunFill.Outcome.Given(Object value) when value != null || acceptsNull || open.canBeNull() -> {
				return value;
			}
			case RunFill.Outcome.Given _, RunFill.Outcome.NullOfAReference _ ->
				errors.nullOfAReference(field.get(), canPermitNull(open, acceptsNull, field.get()));
			case RunFill.Outcome.TooManyCharacters _ -> errors.tooManyCharactersOfTheRun(field.get());
			case RunFill.Outcome.IncorrectScript(List<NodeError> ofTheScript) -> errors.addAll(ofTheScript);
			case RunFill.Outcome.Failed failure when open instanceof OpenValue.OfExpression ->
				errors.incorrectExpression(textOfTheExpression(open), failure);
			case RunFill.Outcome.Failed failure ->
				errors.noValueOfTheRun(field.get(), failure, canPermitNull(open, acceptsNull, field.get()));
		}
		return open;
	}

	private void examineSecretsInInputsOf(OpenValue open) {
		if (open instanceof OpenValue.OfScript script) {
			OpenValue.allIn(script.inputs()).forEach(this::givenInJson);
		}
	}

	private static NodeField textOfTheExpression(OpenValue expression) {
		return expression.place().field().expressionAt(expression.place().names());
	}

	private static boolean canPermitNull(OpenValue open, boolean acceptsNull, NodeField field) {
		return acceptsNull || field.acceptsNull() || open instanceof OpenValue.OfText;
	}

	boolean haveNoValueFor(Object given) {
		return given instanceof OpenValue open
				&& (run != null || open.secretUse() instanceof SecretUse.AtAnotherPlace);
	}

	boolean areOpen(Object value) {
		return valueOf == null && (OpenValue.isIn(value) || !placeholders.namesIn(value).isEmpty());
	}

	/**
	 * Only the send knows the full text, but the filled node already keeps the values of the run. The text of the node
	 * does not count, because the value of a placeholder can be shorter than its name.
	 */
	long charactersOfTheRunIn(Object given) {
		return run != null && given instanceof RunText text && areOpen(text)
				? text.textsOfTheRun().stream().mapToLong(String::length).sum() : 0;
	}

	boolean areOpenIn(NodeFields fields) {
		return run == null ? fields.areOpen() : !run.canGive(fields.secretVariables().keySet());
	}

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

	Optional<String> withPlaceholders(Object value, NodeField field) {
		Object given = given(value, field);
		return given instanceof OpenValue ? Optional.empty()
				: ValueText.of(given, placeholders::withoutEscapes, field, errors);
	}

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
