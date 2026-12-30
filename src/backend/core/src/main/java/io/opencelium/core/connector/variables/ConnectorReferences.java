package io.opencelium.core.connector.variables;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;

import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.connector.values.TextsAfterRequest;
import io.opencelium.core.connector.values.ValueError;
import io.opencelium.core.connector.values.ValueProblem;
import io.opencelium.core.invoker.items.InvokerItem;
import io.opencelium.core.variables.connectors.ConnectorGlobalVariable;
import io.opencelium.core.variables.connectors.ConnectorGlobalVariables;

@Service
public final class ConnectorReferences {

	public static final int MAX_REFERENCES = 100;

	private final ConnectorGlobalVariables variables;

	public ConnectorReferences(ConnectorGlobalVariables variables) {
		this.variables = variables;
	}

	public FillResult fill(UserPrincipal sender, List<InvokerItem> items, TextsAfterRequest request) {
		List<ItemText> itemTexts = items.stream()
			.filter(item -> request.texts().containsKey(item.name()))
			.map(item -> ItemText.read(item, request))
			.toList();
		boolean tooMany = itemTexts.stream().mapToInt(text -> text.names().size()).sum() > MAX_REFERENCES;
		// Without a query for too many references: a request can have thousands of names.
		Map<String, ConnectorGlobalVariable> found = tooMany ? Map.of()
				: variables.findForSender(sender, namesToFill(itemTexts));
		List<ValueError> errors = itemTexts.stream()
			.flatMap(text -> problemOf(text, tooMany, found).map(problem -> new ValueError(text.item(), problem))
				.stream())
			.toList();
		return errors.isEmpty() ? filled(itemTexts, found) : new FillResult.Refused(errors);
	}

	private static Set<String> namesToFill(List<ItemText> itemTexts) {
		return itemTexts.stream()
			.filter(text -> text.isPublic() && !text.isDefaultValue() && !text.hasIncorrectReference())
			.flatMap(text -> text.names().stream())
			.collect(Collectors.toSet());
	}

	private static Optional<ValueProblem> problemOf(ItemText text, boolean tooMany,
			Map<String, ConnectorGlobalVariable> found) {
		if (text.hasIncorrectReference()) {
			return Optional.of(ValueProblem.INVALID_REFERENCE);
		}
		if (text.names().isEmpty()) {
			return Optional.empty();
		}
		// An editor of the invoker chooses its default values and its hosts. Without the confirmation, that editor
		// could send the value of a global variable of the sender to an own host.
		if (text.isDefaultValue()) {
			return Optional.of(ValueProblem.UNCONFIRMED_REFERENCE);
		}
		if (tooMany) {
			return Optional.of(ValueProblem.TOO_MANY_REFERENCES);
		}
		// Core keeps the text of a protected item as a secret, and it never reads a reference in a secret.
		boolean usable = text.isPublic()
				&& text.names().stream().allMatch(name -> found.get(name) instanceof ConnectorGlobalVariable.Text);
		return usable ? Optional.empty() : Optional.of(ValueProblem.GLOBAL_VARIABLE_NOT_USABLE);
	}

	private static FillResult filled(List<ItemText> itemTexts, Map<String, ConnectorGlobalVariable> found) {
		Map<String, String> publicValues = new LinkedHashMap<>();
		for (ItemText text : itemTexts) {
			if (text.isPublic()) {
				publicValues.put(text.item(), text.filledWith(found));
			}
		}
		return new FillResult.Filled(publicValues);
	}

}
