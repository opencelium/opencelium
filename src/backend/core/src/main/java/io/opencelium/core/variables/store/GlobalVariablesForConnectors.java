package io.opencelium.core.variables.store;

import java.util.Set;
import java.util.function.Consumer;

import org.springframework.stereotype.Service;

import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.authz.ResourceAccess;
import io.opencelium.core.tenant.json.StoredJson;

/// Must ask no contract that a feature above implements, as `GlobalVariableService` does: the connectors use this
/// service, so the beans of the 2 features would make a cycle.
@Service
public final class GlobalVariablesForConnectors {

	private final GlobalVariableRepository variables;

	private final ResourceAccess access;

	GlobalVariablesForConnectors(GlobalVariableRepository variables, ResourceAccess access) {
		this.variables = variables;
		this.access = access;
	}

	/// Gives nothing for a name that the sender cannot use, so that no caller can tell the reasons apart.
	public void forEachUsable(UserPrincipal sender, Set<String> names, Consumer<GlobalVariableForConnector> action) {
		variables.forEachSummaryByNames(names, true, stored -> {
			if (!stored.hasWorkflowLimit()
					&& GlobalVariableSummary.canUse(access.levelOf(sender.userId(), stored.rule()))) {
				action.accept(new GlobalVariableForConnector(stored.name(), stored.secret() != null,
						StoredJson.fromStored(stored.storedValue())));
			}
		});
	}

}
