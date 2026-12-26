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

/**
 * The facts of the global variables that the nodes of a workflow name, for the check of the workflow. The name
 * {@code variables::workflows} opens only this class and {@link VariableFacts} to the workflow feature.
 */
@NamedInterface(name = "workflows", propagate = false)
@Service
public final class GlobalVariableFacts {

	/** The path of a reference to the full value, which each global variable has. */
	private static final String FULL_VALUE = "$";

	private static final VariableFacts UNKNOWN_NAME = new VariableFacts(false, false, false, Set.of());

	private final GlobalVariableService variables;

	GlobalVariableFacts(GlobalVariableService variables) {
		this.variables = variables;
	}

	/**
	 * Gives the facts of each name for the sender and the workflow of the check. A name is case-sensitive. The operation
	 * examines only a path that names 1 place and that has no index of a LOOP, and it decrypts no secret. The read is 1
	 * query for all names, and it leaves the values in the database when no path goes into a value. It examines 1 value at
	 * a time and keeps none, because a workflow can name so many large values that they do not fit into the memory. For the
	 * same reason, it keeps no stored address: the facts of all secrets hold the texts of the given addresses.
	 *
	 * @param sender      the OpenCelium user who sends the request
	 * @param workflowKey the key of the workflow; {@code null} for the make of a workflow, which has no workflow key yet,
	 *                    so each workflow limit refuses it
	 * @param pathsByName the paths of the references to each name
	 * @param addresses   the addresses to look for in each secret global variable, each as {@code scheme://host:port}
	 * @return the facts of each given name, also of a name that no global variable of the current tenant has
	 * @throws IllegalStateException when a stored ACL entry or a stored value of a named global variable is unreadable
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

	/** @param givenAddresses each given address by an equal text, for the change of a stored address into the given one */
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
	 * Only a round of a LOOP gives the number of an index, so a path with an index is not examined. The value of a secret
	 * global variable is a text, in which only the path of the full value finds something. This is the same for the
	 * {@code null} that stands for it here.
	 */
	private static boolean findsNothing(ReferencePath path, Object value) {
		return path.indexLoops().isEmpty() && new InvokerPath(PathSource.BODY, path.text()).findsNothingIn(value);
	}

}
