package io.opencelium.core.variables.facts;

import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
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
	 * Gives the facts of each name for the sender. A name is case-sensitive. The operation examines only a path that
	 * names 1 place and that has no index of a LOOP, and it decrypts no secret. The read is 1 query for all names, and it
	 * leaves the values in the database when no path goes into a value.
	 *
	 * @param sender      the OpenCelium user who sends the request
	 * @param pathsByName the paths of the references to each name
	 * @return the facts of each given name, also of a name that no global variable of the current tenant has
	 * @throws IllegalStateException when a stored ACL entry or a stored value of a named global variable is unreadable
	 */
	public Map<String, VariableFacts> factsOf(UserPrincipal sender, Map<String, Set<ReferencePath>> pathsByName) {
		boolean withValues = pathsByName.values()
			.stream()
			.flatMap(Set::stream)
			.anyMatch(path -> !path.text().equals(FULL_VALUE));
		Map<String, GlobalVariableForCheck> found = variables.findForCheck(sender, pathsByName.keySet(), withValues)
			.stream()
			.collect(Collectors.toMap(GlobalVariableForCheck::name, Function.identity()));
		// Not Map.copyOf: an HTTP client can choose many names with 1 hash code, and only a HashMap stays fast then.
		Map<String, VariableFacts> facts = new HashMap<>();
		pathsByName.forEach((name, paths) -> facts.put(name, factsOf(found.get(name), paths)));
		return Collections.unmodifiableMap(facts);
	}

	/**
	 * Gives the facts of each name for the sender and the workflow of the check. A name is case-sensitive. The operation
	 * examines only a path that names 1 place and that has no index of a LOOP, and it decrypts no secret.
	 *
	 * @param sender      the OpenCelium user who sends the request
	 * @param workflowKey the key of the workflow; {@code null} for the make of a workflow, which has no workflow key yet,
	 *                    so each workflow limit refuses it
	 * @param pathsByName the paths of the references to each name
	 * @return the facts of each given name, also of a name that no global variable of the current tenant has
	 * @throws IllegalStateException when a stored ACL entry or a stored value of a named global variable is unreadable
	 */
	public Map<String, VariableFacts> factsOf(UserPrincipal sender, String workflowKey,
			Map<String, Set<ReferencePath>> pathsByName) {
		throw new UnsupportedOperationException("The facts for a workflow key are not implemented.");
	}

	/** @param variable the global variable; {@code null} for a name that no global variable has */
	private static VariableFacts factsOf(GlobalVariableForCheck variable, Set<ReferencePath> paths) {
		if (variable == null) {
			return UNKNOWN_NAME;
		}
		if (!variable.usable()) {
			return new VariableFacts(false, false, variable.secret(), Set.of());
		}
		// A HashSet and no immutable set, for the same reason as the HashMap of the names.
		Set<ReferencePath> pathsWithoutValue = paths.stream()
			.filter(path -> findsNothing(path, variable.value()))
			.collect(Collectors.toCollection(HashSet::new));
		return new VariableFacts(true, true, variable.secret(), pathsWithoutValue);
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
