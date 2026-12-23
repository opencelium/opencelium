package io.opencelium.core.variables.use;

import java.util.Collection;
import java.util.Set;

import org.springframework.modulith.NamedInterface;

import io.opencelium.core.auth.UserPrincipal;

/**
 * The access of an OpenCelium user to the workflows of a new workflow limit. The workflow feature implements this
 * contract, so the feature of the global variables names no access level of a workflow. The name
 * {@code variables::in-use} opens it to the workflow feature only.
 */
@NamedInterface(name = "in-use", propagate = false)
public interface WorkflowKeyAccess {

	/**
	 * @param sender       the OpenCelium user who makes or changes the global variable
	 * @param workflowKeys the workflow keys that the request adds to the workflow limit
	 * @return each key of the list that no workflow of the current tenant has, and each key of a workflow without access
	 *         for the sender, so that the caller cannot tell the 2 cases apart; empty when the sender has access to each
	 */
	Set<String> keysWithoutAccess(UserPrincipal sender, Collection<String> workflowKeys);

}
