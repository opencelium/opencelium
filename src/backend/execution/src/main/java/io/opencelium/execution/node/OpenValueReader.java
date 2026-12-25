package io.opencelium.execution.node;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

import io.opencelium.execution.ocel.PreparationResult.Prepared;
import io.opencelium.execution.ocel.PreparedExpression;
import io.opencelium.execution.reference.WorkflowReference;
import io.opencelium.execution.reference.WorkflowReference.GlobalParam;

/**
 * Reads the references and the expressions in the JSON values of 1 node. After this, no other code reads one, so a text
 * of a value or of an escape never becomes a reference.
 */
final class OpenValueReader {

	/** The key of an expression. An expression is an object with only this key and a text. */
	static final String EXPRESSION = "$oc_expr";

	/** The start of each key that has a meaning for OpenCelium. */
	private static final String MARKER_START = "$oc_";

	/** The start of each reference, and also of the escape for a text with these 2 characters. */
	private static final String REFERENCE_START = "{#";

	private final Set<String> secretVariables;

	/** @param secretVariables the name of each secret global variable, which no value of a node can have */
	OpenValueReader(Set<String> secretVariables) {
		this.secretVariables = secretVariables;
	}

	/** @return {@code true} for an object with a key that has a meaning for OpenCelium, for example an expression */
	static boolean hasMarker(Map<?, ?> object) {
		return object.keySet().stream().anyMatch(name -> ((String) name).startsWith(MARKER_START));
	}

	/**
	 * @param value   the JSON value of a field. A name in an object is no value, so a reference in it is only a text.
	 * @param field   the field
	 * @param refusal gives the exception for a value that the engine cannot send: a reference or an expression with an
	 *                incorrect form, an unknown marker, and a reference to a secret global variable
	 * @return a copy of the value, with an {@link OpenValue} in place of each text with a reference and of each expression.
	 *         The escape of a reference is the text that it gives.
	 */
	Object read(Object value, NodeField field, Supplier<IllegalArgumentException> refusal) {
		return JsonCopy.of(value, JsonPlace.ofFull(field), (part, place) -> switch (part) {
			case String text when text.contains(REFERENCE_START) -> textWith(text, place).orElseThrow(refusal);
			case Map<?, ?> object when hasMarker(object) -> expressionOf(object, place).orElseThrow(refusal);
			case null, default -> part;
		});
	}

	private Optional<Object> textWith(String text, JsonPlace place) {
		List<OpenValue.Part> parts = new ArrayList<>();
		for (WorkflowReference.Part part : WorkflowReference.readText(text)) {
			switch (part) {
				case WorkflowReference.Text(String characters) -> parts.add(new OpenValue.Text(characters));
				case WorkflowReference.Found(WorkflowReference reference) when !isSecret(reference) ->
					parts.add(new OpenValue.Reference(reference));
				case WorkflowReference.Found _, WorkflowReference.Incorrect _ -> {
					return Optional.empty();
				}
			}
		}
		if (parts.size() > 1) {
			return Optional.of(new OpenValue.OfText(List.copyOf(parts), place));
		}
		return Optional.of(switch (parts.getFirst()) {
			// The text has only escapes, and the part has the text that they give.
			case OpenValue.Text(String characters) -> characters;
			case OpenValue.Reference reference -> new OpenValue.OfReference(reference, place);
		});
	}

	private Optional<Object> expressionOf(Map<?, ?> object, JsonPlace place) {
		return object.size() == 1 && object.get(EXPRESSION) instanceof String text
				&& PreparedExpression.prepare(text) instanceof Prepared(PreparedExpression expression)
				&& expression.references().stream().noneMatch(this::isSecret)
						? Optional.of(new OpenValue.OfExpression(expression, place)) : Optional.empty();
	}

	private boolean isSecret(WorkflowReference reference) {
		return reference instanceof GlobalParam param && secretVariables.contains(param.name());
	}

}
