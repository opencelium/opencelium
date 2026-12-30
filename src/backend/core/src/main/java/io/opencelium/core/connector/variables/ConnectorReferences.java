package io.opencelium.core.connector.variables;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.connector.values.AddressTexts;
import io.opencelium.core.connector.values.TextsAfterRequest;
import io.opencelium.core.connector.values.ValueError;
import io.opencelium.core.invoker.items.InvokerItem;
import io.opencelium.core.invoker.items.ItemAccess;
import io.opencelium.core.variables.connectors.ConnectorGlobalVariable;
import io.opencelium.core.variables.connectors.ConnectorGlobalVariables;
import io.opencelium.core.variables.use.NewValue;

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
		boolean tooMany = hasTooManyReferences(itemTexts);
		// Without a query for too many references: a request can have thousands of names.
		Map<String, ConnectorGlobalVariable> found = tooMany ? Map.of()
				: variables.findForSender(sender, namesToFill(itemTexts));
		// Each global variable can get the next new value, so an acceptance marks all of them as the one that changes.
		return examineAndFill(itemTexts, tooMany, found, _ -> true);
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

	/// Empty when the connector owner cannot use a global variable of the connector. The new text comes from the change
	/// and not from the read: a later change can have replaced it already, and its sender decides about its address.
	public Optional<FilledForNewValue> fillForNewValue(String connectorOwner, Set<String> names,
			List<InvokerItem> items, Map<String, String> texts, NewValue newValue) {
		Map<String, ConnectorGlobalVariable> found = variables
			.findForOwners(Map.of(connectorOwner, names), _ -> true)
			.get(connectorOwner);
		String changed = newValue.globalVariable();
		List<ItemText> itemTexts = items.stream()
			.filter(item -> item.access() != ItemAccess.PRIVATE && texts.containsKey(item.name()))
			.map(item -> ItemText.readStored(item, texts.get(item.name())))
			.filter(text -> newValue.after() != null || !text.names().contains(changed))
			.toList();
		Map<String, ConnectorGlobalVariable> foundAfter = withText(found, changed, newValue.after());
		if (!(examineAndFill(itemTexts, hasTooManyReferences(itemTexts),
				foundAfter, changed::equals) instanceof FillResult.Filled after)) {
			return Optional.empty();
		}
		// Without an old or a new text, no request gets another address in place of an old one.
		if (newValue.before() == null || newValue.after() == null) {
			return Optional.of(new FilledForNewValue(after.publicTexts(), after));
		}
		return Optional.of(new FilledForNewValue(
				publicTexts(itemTexts, withText(found, changed, newValue.before()), changed::equals), after));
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

	/// Each other answer stays: the owner cannot use the global variable, or it is a secret.
	private static Map<String, ConnectorGlobalVariable> withText(Map<String, ConnectorGlobalVariable> found,
			String name, @Nullable String text) {
		if (text == null || !(found.get(name) instanceof ConnectorGlobalVariable.Text(_, String valueId))) {
			return found;
		}
		Map<String, ConnectorGlobalVariable> changed = new HashMap<>(found);
		changed.put(name, new ConnectorGlobalVariable.Text(text, valueId));
		return changed;
	}

	private static AddressTexts publicTexts(List<ItemText> itemTexts, Map<String, ConnectorGlobalVariable> found,
			Predicate<String> changes) {
		Map<String, ConnectorGlobalVariable> marked = new HashMap<>(found);
		marked.replaceAll((name, answer) -> {
			if (!(answer instanceof ConnectorGlobalVariable.Text(String text, String valueId))) {
				return answer;
			}
			String marks = changes.test(name) ? marksOfTheNewValue(text.length())
					: String.valueOf(AddressTexts.OTHER_VALUE).repeat(text.length());
			return new ConnectorGlobalVariable.Text(marks, valueId);
		});
		return new AddressTexts(publicValues(itemTexts, found), publicValues(itemTexts, marked));
	}

	private static String marksOfTheNewValue(int length) {
		return length == 0 ? ""
				: AddressTexts.START_OF_THE_NEW_VALUE + String.valueOf(AddressTexts.NEW_VALUE).repeat(length - 1);
	}

	private static boolean hasTooManyReferences(List<ItemText> itemTexts) {
		return itemTexts.stream().mapToInt(text -> text.names().size()).sum() > FilledConnector.MAX_REFERENCES;
	}

	private static FillResult examineAndFill(List<ItemText> itemTexts, boolean tooMany,
			Map<String, ConnectorGlobalVariable> found, Predicate<String> changes) {
		List<ValueError> errors = itemTexts.stream()
			.flatMap(text -> text.problem(tooMany, found).map(problem -> new ValueError(text.item(), problem))
				.stream())
			.toList();
		if (!errors.isEmpty()) {
			return new FillResult.Refused(errors);
		}
		Map<String, ConnectorGlobalVariable.Secret> secrets = new LinkedHashMap<>();
		itemTexts.forEach(text -> text.secretIn(found).ifPresent(secret -> secrets.put(text.item(), secret)));
		return new FillResult.Filled(publicTexts(itemTexts, found, changes), secrets);
	}

	private static Map<String, String> publicValues(List<ItemText> itemTexts,
			Map<String, ConnectorGlobalVariable> found) {
		Map<String, String> publicValues = new LinkedHashMap<>();
		itemTexts.stream()
			.filter(ItemText::isPublic)
			.forEach(text -> publicValues.put(text.item(), text.filledWith(found)));
		return publicValues;
	}

}
