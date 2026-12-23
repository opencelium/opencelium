package io.opencelium.core.variables.facts;

import java.util.Map;
import java.util.Set;

import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Service;

import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.variables.store.GlobalVariableService;
import io.opencelium.execution.reference.ReferencePath;

/**
 * The facts of the global variables that the nodes of a workflow name, for the check of the workflow. The name
 * {@code variables::workflows} opens only this class and {@link VariableFacts} to the workflow feature.
 */
@NamedInterface(name = "workflows", propagate = false)
@Service
public final class GlobalVariableFacts {

	private final GlobalVariableService variables;

	GlobalVariableFacts(GlobalVariableService variables) {
		this.variables = variables;
	}

	/**
	 * Gives the facts of each name for the sender. A name is case-sensitive. The operation examines only a path that
	 * names 1 place and that has no index of a LOOP, and it decrypts no secret.
	 *
	 * @param sender      the OpenCelium user who sends the request
	 * @param pathsByName the paths of the references to each name
	 * @return the facts of each given name, also of a name that no global variable of the current tenant has
	 */
	public Map<String, VariableFacts> factsOf(UserPrincipal sender, Map<String, Set<ReferencePath>> pathsByName) {
		throw new UnsupportedOperationException();
	}

}
