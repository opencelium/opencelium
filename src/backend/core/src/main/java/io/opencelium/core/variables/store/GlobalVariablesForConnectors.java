package io.opencelium.core.variables.store;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;

import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.authz.ResourceAccess;
import io.opencelium.core.authz.RunOwner;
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
				action.accept(forConnector(stored));
			}
		});
	}

	/// Gives each global variable 1 time, with the owners in `namesByOwner` that name it and can use it. The stored
	/// roles of an owner count, because another OpenCelium user can test its connector or start a run with it.
	public void forEachUsableByOwners(Map<String, Set<String>> namesByOwner,
			BiConsumer<GlobalVariableForConnector, Set<String>> action) {
		Map<String, RunOwner> owners = new HashMap<>();
		Set<String> allNames = new HashSet<>();
		namesByOwner.forEach((owner, names) -> {
			if (!names.isEmpty()) {
				owners.put(owner, access.readRunOwner(owner));
				allNames.addAll(names);
			}
		});
		variables.forEachSummaryByNames(allNames, true, stored -> {
			Set<String> usableBy = owners.keySet()
				.stream()
				.filter(owner -> namesByOwner.get(owner).contains(stored.name())
						&& GlobalVariableSummary.canUse(owners.get(owner).levelOf(stored.rule())))
				.collect(Collectors.toSet());
			if (!stored.hasWorkflowLimit() && !usableBy.isEmpty()) {
				action.accept(forConnector(stored), usableBy);
			}
		});
	}

	public Map<String, String> valueIdsWithoutAccessLevel(Set<String> names) {
		return variables.findValueIdsByNames(names);
	}

	private static GlobalVariableForConnector forConnector(GlobalVariableSummary stored) {
		return new GlobalVariableForConnector(stored.name(), StoredJson.fromStored(stored.storedValue()),
				stored.secret(), stored.addresses(), stored.valueId());
	}

}
