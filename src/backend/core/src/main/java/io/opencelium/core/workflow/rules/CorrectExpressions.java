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

/**
 * The correct expressions of a draft, with the places that the rules of a node need. {@link ExpressionRules} reads each
 * expression 1 time and adds it here, so all rules agree about the end of a quoted text: the characters of a reference or
 * of a placeholder in a quoted text are only a text.
 * <p>
 * An expression that is not here has an error of its own, or it comes after the expression above a limit of all patterns.
 * The workflow then has an error in any case, so the other rules find nothing in that expression.
 * <p>
 * A workflow of a few MB can have hundreds of thousands of expressions, so this class keeps no tree.
 */
final class CorrectExpressions {

	/**
	 * The key is the text itself, as the body holds it, and not its characters: all rules go through the same body, and an
	 * HTTP client can choose many long texts with 1 hash code.
	 */
	private final Map<Object, Places> placesByText = new IdentityHashMap<>();

	private final List<JsonPart> withPlaceholder = new ArrayList<>();

	private final List<JsonPart> withQuotedReference = new ArrayList<>();

	/**
	 * @param expression the text of a correct expression
	 * @param tree       the tree of the expression
	 */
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

	/**
	 * Gives an expression without its other parts, so that the reader of the references of a text finds only those that
	 * count.
	 *
	 * @param expression the text of an expression, or another JSON value at its place
	 * @return the references outside a quoted text, each with its 2 braces and directly after the one before it; an empty
	 *         text when there is none, also for an expression that is not correct
	 */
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

	/**
	 * Tells if a run gives a value to a part of the expression.
	 *
	 * @param expression   the text of an expression, or another JSON value at its place
	 * @param placeholders {@code true} in a connector operation, in which a placeholder has a value
	 * @return {@code true} when a reference, or a placeholder that has a value, is outside a quoted text; also for an
	 *         expression that is not correct, because its own error is sufficient
	 */
	boolean holdsARunValue(JsonPart expression, boolean placeholders) {
		Places places = placesByText.get(expression.value());
		return places == null || !places.references().isEmpty() || placeholders && !places.placeholders().isEmpty();
	}

	/**
	 * @return the text of each expression with a placeholder outside a quoted text, first those outside the scripts,
	 *         then those of the script nodes, and then those of the scripts in the fields
	 */
	List<JsonPart> withPlaceholder() {
		return List.copyOf(withPlaceholder);
	}

	/**
	 * @param expression an expression that {@link #withPlaceholder()} gives
	 * @return the place of each placeholder outside a quoted text, in the order of the expression
	 */
	List<Placeholder> placeholdersOf(JsonPart expression) {
		return placesByText.get(expression.value()).placeholders();
	}

	/**
	 * @return the text of each expression with the start of a reference in a quoted text, first those outside the scripts,
	 *         then those of the script nodes, and then those of the scripts in the fields
	 */
	List<JsonPart> withQuotedReference() {
		return List.copyOf(withQuotedReference);
	}

	/** A pattern is a quoted text too. */
	private static boolean holdsAQuotedReference(Expression part) {
		return part instanceof TextValue(String text) && text.contains(NodeRules.REFERENCE_START)
				|| part instanceof Matches(_, _, PreparedPattern pattern) && pattern.contains(NodeRules.REFERENCE_START);
	}

	/**
	 * The places in 1 expression outside its quoted texts.
	 *
	 * @param references   the place of each reference, in the order of the expression
	 * @param placeholders the place of each placeholder, in the order of the expression
	 */
	private record Places(List<Reference> references, List<Placeholder> placeholders) {

	}

}
