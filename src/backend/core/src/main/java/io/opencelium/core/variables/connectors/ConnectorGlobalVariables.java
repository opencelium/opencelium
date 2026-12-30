package io.opencelium.core.variables.connectors;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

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
		Map<String, ConnectorGlobalVariable> answers = new HashMap<>();
		names.forEach(name -> answers.put(name, new ConnectorGlobalVariable.NotUsable()));
		variables.forEachUsable(sender, names, variable -> answers.put(variable.name(), answerOf(variable)));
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
