package io.opencelium.execution.node;

import java.util.ArrayList;
import java.util.HashMap;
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

	private final Map<String, Set<String>> secretVariables;

	private final boolean headersCanHaveASecret;

	/**
	 * @param secretVariables       the accepted addresses of each secret global variable of the run, by its name
	 * @param headersCanHaveASecret {@code true} for a {@code request} node. Each other place of this node, and each place of
	 *                              another node, permits no secret global variable.
	 */
	OpenValueReader(Map<String, Set<String>> secretVariables, boolean headersCanHaveASecret) {
		this.secretVariables = secretVariables;
		this.headersCanHaveASecret = headersCanHaveASecret;
	}

	/** @return {@code true} for an object with a key that has a meaning for OpenCelium, for example an expression */
	static boolean hasMarker(Map<?, ?> object) {
		return object.keySet().stream().anyMatch(name -> ((String) name).startsWith(MARKER_START));
	}

	/**
	 * @param value   the JSON value of a field. A name in an object is no value, so a reference in it is only a text.
	 * @param field   the field
	 * @param refusal gives the exception for a value that the engine cannot send: a reference or an expression with an
	 *                incorrect form, and an unknown marker
	 * @return a copy of the value, with an {@link OpenValue} in place of each text with a reference and of each expression.
	 *         A value that names a secret global variable tells if its place permits this. The escape of a reference is the
	 *         text that it gives.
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
		List<WorkflowReference> references = new ArrayList<>();
		for (WorkflowReference.Part part : WorkflowReference.readText(text)) {
			switch (part) {
				case WorkflowReference.Text(String characters) -> parts.add(new OpenValue.Text(characters));
				case WorkflowReference.Found(WorkflowReference reference) -> {
					parts.add(new OpenValue.Reference(reference));
					references.add(reference);
				}
				case WorkflowReference.Incorrect _ -> {
					return Optional.empty();
				}
			}
		}
		SecretUse secretUse = secretUseOf(references, null, place);
		if (parts.size() > 1) {
			return Optional.of(new OpenValue.OfText(List.copyOf(parts), secretUse, place));
		}
		return Optional.of(switch (parts.getFirst()) {
			// The text has only escapes, and the part has the text that they give.
			case OpenValue.Text(String characters) -> characters;
			case OpenValue.Reference reference -> new OpenValue.OfReference(reference, secretUse, place);
		});
	}

	private Optional<Object> expressionOf(Map<?, ?> object, JsonPlace place) {
		if (object.size() == 1 && object.get(EXPRESSION) instanceof String text
				&& PreparedExpression.prepare(text) instanceof Prepared(PreparedExpression expression)) {
			SecretUse secretUse = secretUseOf(expression.references(),
					expression.positionOf(this::isSecret).orElse(null), place);
			return Optional.of(new OpenValue.OfExpression(expression, secretUse, place));
		}
		return Optional.empty();
	}

	/**
	 * @param references each reference of the value, also one that a calculation does not read
	 * @param position   the index of the first reference to a secret in the text of the expression; {@code null} for a value
	 *                   that is no expression, and for none
	 */
	private SecretUse secretUseOf(List<WorkflowReference> references, Integer position, JsonPlace place) {
		Map<String, Set<String>> addresses = new HashMap<>();
		for (WorkflowReference reference : references) {
			if (reference instanceof GlobalParam param && isSecret(param)) {
				addresses.computeIfAbsent(param.name(), name -> Set.copyOf(secretVariables.get(name)));
			}
		}
		if (addresses.isEmpty()) {
			return new SecretUse.None();
		}
		return headersCanHaveASecret && place.field().isHeader() ? new SecretUse.InAHeader(addresses)
				: new SecretUse.AtAnotherPlace(position);
	}

	private boolean isSecret(WorkflowReference reference) {
		return reference instanceof GlobalParam param && secretVariables.containsKey(param.name());
	}

}
