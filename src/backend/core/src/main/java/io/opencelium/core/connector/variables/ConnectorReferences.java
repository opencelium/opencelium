package io.opencelium.core.connector.variables;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;

import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.connector.values.TextsAfterRequest;
import io.opencelium.core.connector.values.ValueError;
import io.opencelium.core.invoker.items.InvokerItem;
import io.opencelium.core.variables.connectors.ConnectorGlobalVariable;
import io.opencelium.core.variables.connectors.ConnectorGlobalVariables;

@Service
public final class ConnectorReferences {

	private final ConnectorGlobalVariables variables;

	public ConnectorReferences(ConnectorGlobalVariables variables) {
		this.variables = variables;
	}

	public FillResult fill(UserPrincipal sender, List<InvokerItem> items, TextsAfterRequest request) {
		List<ItemText> itemTexts = items.stream()
			.filter(item -> request.texts().containsKey(item.name()))
			.map(item -> ItemText.read(item, request))
			.toList();
		int count = itemTexts.stream().mapToInt(text -> text.names().size()).sum();
		boolean tooMany = count > FilledConnector.MAX_REFERENCES;
		// Without a query for too many references: a request can have thousands of names.
		Map<String, ConnectorGlobalVariable> found = tooMany ? Map.of()
				: variables.findForSender(sender, namesToFill(itemTexts));
		List<ValueError> errors = itemTexts.stream()
			.flatMap(text -> text.problem(tooMany, found).map(problem -> new ValueError(text.item(), problem))
				.stream())
			.toList();
		return errors.isEmpty() ? filled(itemTexts, found) : new FillResult.Refused(errors);
	}

	/// `names` has the names in the document of the connector. The access level of the connector owner counts: the
	/// sender of the test can have none on a global variable of the connector.
	public FilledForTest fillForTest(String connectorOwner, Set<String> names, List<InvokerItem> items,
			Map<String, String> texts, ConnectionFields connection) {
		Map<String, ConnectorGlobalVariable> found = variables
			.findForOwners(Map.of(connectorOwner, names), _ -> true)
			.get(connectorOwner);
		Map<String, String> valueIds = new HashMap<>();
		found.forEach((name, answer) -> valueIds.put(name, valueIdOf(answer)));
		return new FilledForTest(FilledConnector.of(items, texts, connection, found, Long.MAX_VALUE), valueIds);
	}

	public Map<String, String> valueIdsWithoutAccessLevel(Set<String> names) {
		return variables.valueIdsWithoutAccessLevel(names);
	}

	/// `keeps` counts each text in the limit of the run, because the result holds it until each connector is filled.
	public ReferenceValues readForRun(Map<String, Set<String>> namesByConnectorOwner, Predicate<String> keeps) {
		return new ReferenceValues(variables.findForOwners(namesByConnectorOwner, keeps));
	}

	public FilledConnector fillForRun(ReferenceValues values, String connectorOwner, List<InvokerItem> items,
			Map<String, String> texts, ConnectionFields connection, long maxCharacters) {
		return FilledConnector.of(items, texts, connection, values.of(connectorOwner), maxCharacters);
	}

	private static String valueIdOf(ConnectorGlobalVariable answer) {
		return switch (answer) {
			case ConnectorGlobalVariable.Text(_, String valueId) -> valueId;
			case ConnectorGlobalVariable.Secret(_, _, String valueId) -> valueId;
			case ConnectorGlobalVariable.AboveLimit _, ConnectorGlobalVariable.NotUsable _ -> "";
		};
	}

	private static Set<String> namesToFill(List<ItemText> itemTexts) {
		return itemTexts.stream()
			.filter(text -> !text.isDefaultValue() && !text.hasIncorrectReference())
			.flatMap(text -> text.names().stream())
			.collect(Collectors.toSet());
	}

	private static FillResult filled(List<ItemText> itemTexts, Map<String, ConnectorGlobalVariable> found) {
		Map<String, String> publicValues = new LinkedHashMap<>();
		Map<String, ConnectorGlobalVariable.Secret> secrets = new LinkedHashMap<>();
		for (ItemText text : itemTexts) {
			if (text.isPublic()) {
				publicValues.put(text.item(), text.filledWith(found));
			}
			text.secretIn(found).ifPresent(secret -> secrets.put(text.item(), secret));
		}
		return new FillResult.Filled(publicValues, secrets);
	}

}
