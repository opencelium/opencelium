package io.opencelium.core.workflow.rules;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.UnaryOperator;

import io.opencelium.execution.ocel.Expression.Placeholder;

/**
 * The rule of the placeholders in the expressions of the nodes: each of them names a public item of the connector of its
 * node. A run gives an expression no value of a protected or a private item, because the expression could show it. A node
 * of another type than a connector operation has no connector, so each placeholder in its expressions breaks the rule.
 * <p>
 * An expression has 1 finding, at the first placeholder that breaks the rule. A protected item, a private item and a name
 * that no item has give the same finding. An item can lose its public access after a save, so the finding is only a
 * warning at a node without a change.
 * <p>
 * These rules only find the names, and the caller knows which of them are public items. A node whose connector the
 * OpenCelium user cannot use gets no finding here: it has the finding of its connector, and a second one would show which
 * items the connector has. The same applies to a node with an incorrect value in the field of its connector.
 * <p>
 * An HTTP client can choose many names with 1 hash code. So each set of names here is a {@link HashSet}, which stays fast
 * with such texts, because they have an order.
 */
final class PlaceholderRules {

	private final CorrectExpressions expressions;

	/** The public items among the names in the expressions, by connector key, for each connector that is usable. */
	private final Map<String, Set<String>> publicItemsByConnector;

	private PlaceholderRules(CorrectExpressions expressions, Map<String, Set<String>> publicItemsByConnector) {
		this.expressions = expressions;
		this.publicItemsByConnector = publicItemsByConnector;
	}

	/**
	 * @param expressions the correct expressions of the draft
	 * @param publicItems gives the names of the public items among the item names in the expressions of the nodes of each
	 *                    connector, both by connector key, and leaves out a connector that the OpenCelium user cannot use;
	 *                    called 1 time with all connectors, and not without a connector, because a call can be a query of
	 *                    the database
	 */
	static void examine(CorrectExpressions expressions, UnaryOperator<Map<String, Set<String>>> publicItems,
			Findings findings) {
		List<JsonPart> withPlaceholder = expressions.withPlaceholder();
		Map<String, Set<String>> namesByConnector = new HashMap<>();
		for (JsonPart expression : withPlaceholder) {
			ConnectorRules.connectorKeyOf(Findings.nodeOf(expression)).ifPresent(key -> {
				Set<String> names = namesByConnector.computeIfAbsent(key, _ -> new HashSet<>());
				expressions.placeholdersOf(expression).forEach(place -> names.add(itemNameAt(place, expression)));
			});
		}
		PlaceholderRules rules = new PlaceholderRules(expressions,
				namesByConnector.isEmpty() ? Map.of() : publicItems.apply(namesByConnector));
		withPlaceholder.forEach(expression -> rules.firstIncorrect(expression)
			.ifPresent(place -> findings.addByChange(expression, CheckCode.PLACEHOLDER_NOT_USABLE, place.start())));
	}

	private Optional<Placeholder> firstIncorrect(JsonPart expression) {
		return usableNames(Findings.nodeOf(expression)).flatMap(names -> expressions.placeholdersOf(expression)
			.stream()
			.filter(place -> !names.contains(itemNameAt(place, expression)))
			.findFirst());
	}

	/**
	 * @return the names that an expression of the node can use, none for a node without a connector; empty when the node
	 *         has the finding of its connector
	 */
	private Optional<Set<String>> usableNames(JsonPart node) {
		return ConnectorRules.hasConnector(node) ? ConnectorRules.connectorKeyOf(node).map(publicItemsByConnector::get)
				: Optional.of(Set.of());
	}

	/** The text between the 2 braces. */
	private static String itemNameAt(Placeholder place, JsonPart expression) {
		return ((String) expression.value()).substring(place.start() + 1, place.end() - 1);
	}

}
