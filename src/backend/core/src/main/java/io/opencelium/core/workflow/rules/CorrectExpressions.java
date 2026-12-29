package io.opencelium.core.workflow.rules;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import io.opencelium.execution.ocel.Expression;
import io.opencelium.execution.ocel.Expression.Matches;
import io.opencelium.execution.ocel.Expression.Placeholder;
import io.opencelium.execution.ocel.Expression.Reference;
import io.opencelium.execution.ocel.Expression.TextValue;
import io.opencelium.execution.ocel.PreparedPattern;

/** Keeps no tree: a workflow of a few MB can have hundreds of thousands of expressions. */
final class CorrectExpressions {

	/**
	 * The key is the text object of the body and not its characters: an HTTP client can choose many long texts with 1
	 * hash code.
	 */
	private final Map<Object, Places> placesByText = new IdentityHashMap<>();

	private final List<JsonPart> withPlaceholder = new ArrayList<>();

	private final List<JsonPart> withQuotedReference = new ArrayList<>();

	void add(JsonPart expression, Expression tree) {
		List<Expression> parts = tree.parts();
		Places places = new Places(partsOf(parts, Reference.class), partsOf(parts, Placeholder.class));
		placesByText.put(expression.value(), places);
		if (!places.placeholders().isEmpty()) {
			withPlaceholder.add(expression);
		}
		if (parts.stream().anyMatch(CorrectExpressions::holdsAQuotedReference)) {
			withQuotedReference.add(expression);
		}
	}

	private static <T extends Expression> List<T> partsOf(List<Expression> parts, Class<T> kind) {
		return parts.stream().filter(kind::isInstance).map(kind::cast).toList();
	}

	String referencesOf(JsonPart expression) {
		Places places = placesByText.get(expression.value());
		if (places == null) {
			return "";
		}
		String text = (String) expression.value();
		return places.references()
			.stream()
			.map(reference -> text.substring(reference.start(), reference.end()))
			.collect(Collectors.joining());
	}

	boolean holdsARunValue(JsonPart expression, boolean placeholders) {
		Places places = placesByText.get(expression.value());
		// Without places, the draft already has an error: the expression is incorrect, or the patterns are above their
		// limit.
		return places == null || !places.references().isEmpty() || placeholders && !places.placeholders().isEmpty();
	}

	List<JsonPart> withPlaceholder() {
		return List.copyOf(withPlaceholder);
	}

	List<Placeholder> placeholdersOf(JsonPart expression) {
		return placesByText.get(expression.value()).placeholders();
	}

	List<JsonPart> withQuotedReference() {
		return List.copyOf(withQuotedReference);
	}

	private static boolean holdsAQuotedReference(Expression part) {
		return part instanceof TextValue(String text) && text.contains(NodeRules.REFERENCE_START)
				|| part instanceof Matches(_, _, PreparedPattern pattern) && pattern.contains(NodeRules.REFERENCE_START);
	}

	private record Places(List<Reference> references, List<Placeholder> placeholders) {

	}

}
