package io.opencelium.core.variables.facts;

import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Service;

import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.variables.store.GlobalVariableForCheck;
import io.opencelium.core.variables.store.GlobalVariableService;
import io.opencelium.execution.path.InvokerPath;
import io.opencelium.execution.path.PathSource;
import io.opencelium.execution.reference.ReferencePath;

@NamedInterface(name = "workflows", propagate = false)
@Service
public final class GlobalVariableFacts {

	private static final String FULL_VALUE = "$";

	private static final VariableFacts UNKNOWN_NAME = new VariableFacts(false, false, false, Set.of());

	private final GlobalVariableService variables;

	GlobalVariableFacts(GlobalVariableService variables) {
		this.variables = variables;
	}

	/**
	 * Keeps no value and no stored address, because a workflow can name more of them than the memory can hold: the
	 * facts hold only addresses and paths that the caller gave. {@code workflowKey} is {@code null} for a workflow that
	 * has no key yet.
	 */
	public Map<String, VariableFacts> factsOf(UserPrincipal sender, String workflowKey,
			Map<String, Set<ReferencePath>> pathsByName, Set<String> addresses) {
		boolean withValues = pathsByName.values()
			.stream()
			.flatMap(Set::stream)
			.anyMatch(path -> !path.text().equals(FULL_VALUE));
		// Not Map.copyOf: an HTTP client can choose many names with 1 hash code, and only a HashMap stays fast then.
		Map<String, VariableFacts> facts = new HashMap<>();
		pathsByName.keySet().forEach(name -> facts.put(name, UNKNOWN_NAME));
		Map<String, String> givenAddresses = new HashMap<>();
		addresses.forEach(address -> givenAddresses.put(address, address));
		variables.forEachForCheck(sender, workflowKey, pathsByName.keySet(), withValues, variable -> facts
			.put(variable.name(), factsOf(variable, pathsByName.get(variable.name()), givenAddresses)));
		return Collections.unmodifiableMap(facts);
	}

	private static VariableFacts factsOf(GlobalVariableForCheck variable, Set<ReferencePath> paths,
			Map<String, String> givenAddresses) {
		if (!variable.usable()) {
			return new VariableFacts(false, false, variable.secret(), Set.of());
		}
		// A HashSet and no immutable set, for the same reason as the HashMap of the names.
		Set<ReferencePath> pathsWithoutValue = paths.stream()
			.filter(path -> findsNothing(path, variable.value()))
			.collect(Collectors.toCollection(HashSet::new));
		Set<String> addresses = variable.addresses()
			.stream()
			.map(givenAddresses::get)
			.filter(Objects::nonNull)
			.collect(Collectors.toSet());
		return new VariableFacts(true, variable.insideLimit(), variable.secret(), addresses, pathsWithoutValue);
	}

	/**
	 * Only a round of a LOOP gives the number of an index, so a path with an index is not examined. A secret has the
	 * value {@code null} here. It gives the same result as its text: only the path of the full value finds something.
	 */
	private static boolean findsNothing(ReferencePath path, Object value) {
		return path.indexLoops().isEmpty() && new InvokerPath(PathSource.BODY, path.text()).findsNothingIn(value);
	}

}
