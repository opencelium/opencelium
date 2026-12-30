package io.opencelium.core.variables.connectors;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Service;

import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.variables.store.GlobalVariableForConnector;
import io.opencelium.core.variables.store.GlobalVariablesForConnectors;
import io.opencelium.execution.node.ValueText;

@NamedInterface(name = "connectors", propagate = false)
@Service
public final class ConnectorGlobalVariables {

	private final GlobalVariablesForConnectors variables;

	ConnectorGlobalVariables(GlobalVariablesForConnectors variables) {
		this.variables = variables;
	}

	/// Each of the names has an answer, also an unknown one.
	public Map<String, ConnectorGlobalVariable> findForSender(UserPrincipal sender, Set<String> names) {
		Map<String, ConnectorGlobalVariable> answers = notUsable(names);
		variables.forEachUsable(sender, names, variable -> answers.put(variable.name(), answerOf(variable)));
		return answers;
	}

	/// The access level of each connector owner counts, by its user ID. The texts of many global variables together can
	/// be too large for the memory, so `keeps` gets each text 1 time and refuses it above the limit of the caller.
	public Map<String, Map<String, ConnectorGlobalVariable>> findForOwners(Map<String, Set<String>> namesByOwner,
			Predicate<String> keeps) {
		Map<String, Map<String, ConnectorGlobalVariable>> answers = new HashMap<>();
		namesByOwner.forEach((owner, names) -> answers.put(owner, notUsable(names)));
		variables.forEachUsableByOwners(namesByOwner, (variable, owners) -> {
			ConnectorGlobalVariable found = answerOf(variable);
			ConnectorGlobalVariable answer = found instanceof ConnectorGlobalVariable.Text(String text)
					&& !keeps.test(text) ? new ConnectorGlobalVariable.AboveLimit() : found;
			owners.forEach(owner -> answers.get(owner).put(variable.name(), answer));
		});
		return answers;
	}

	private static Map<String, ConnectorGlobalVariable> notUsable(Set<String> names) {
		Map<String, ConnectorGlobalVariable> answers = new HashMap<>();
		names.forEach(name -> answers.put(name, new ConnectorGlobalVariable.NotUsable()));
		return answers;
	}

	private static ConnectorGlobalVariable answerOf(GlobalVariableForConnector variable) {
		if (variable.secret()) {
			return new ConnectorGlobalVariable.Secret();
		}
		return ValueText.ofSingleValue(variable.value())
			.filter(text -> !text.isEmpty())
			.<ConnectorGlobalVariable>map(ConnectorGlobalVariable.Text::new)
			.orElseGet(ConnectorGlobalVariable.NotUsable::new);
	}

}
