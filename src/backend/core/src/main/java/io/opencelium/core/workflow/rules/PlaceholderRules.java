package io.opencelium.core.workflow.rules;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.UnaryOperator;

import io.opencelium.execution.ocel.Expression.Placeholder;

final class PlaceholderRules {

	private final CorrectExpressions expressions;

	private final Map<String, Set<String>> publicItemsByConnector;

	private PlaceholderRules(CorrectExpressions expressions, Map<String, Set<String>> publicItemsByConnector) {
		this.expressions = expressions;
		this.publicItemsByConnector = publicItemsByConnector;
	}

	static void examine(CorrectExpressions expressions, UnaryOperator<Map<String, Set<String>>> publicItems,
			Findings findings) {
		List<JsonPart> withPlaceholder = expressions.withPlaceholder();
		Map<String, Set<String>> namesByConnector = new HashMap<>();
		for (JsonPart expression : withPlaceholder) {
			ConnectorRules.connectorKeyOf(Findings.nodeOf(expression)).ifPresent(key -> {
				// No immutable set: an HTTP client can choose many names with 1 hash code, and only a HashSet stays
				// fast then.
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
	 * Empty for a connector that the OpenCelium user cannot use: a second finding at its node would show which items
	 * the connector has.
	 */
	private Optional<Set<String>> usableNames(JsonPart node) {
		return ConnectorRules.hasConnector(node) ? ConnectorRules.connectorKeyOf(node).map(publicItemsByConnector::get)
				: Optional.of(Set.of());
	}

	private static String itemNameAt(Placeholder place, JsonPart expression) {
		return ((String) expression.value()).substring(place.start() + 1, place.end() - 1);
	}

}
