package io.opencelium.core.variables.use;

import java.util.Collection;

import org.springframework.modulith.NamedInterface;

import io.opencelium.core.auth.UserPrincipal;

/**
 * The use of a global variable by the workflows of the current tenant. The feature of the global variables does not know
 * the workflows, so the workflow feature implements this contract. A delete and a change that can break a workflow ask it
 * before they write. The name {@code variables::in-use} opens it to the workflow feature only.
 */
@NamedInterface(name = "in-use", propagate = false)
public interface GlobalVariableUse {

	/**
	 * Gives the workflows of the current tenant that name the global variable in a node. The workflows of each owner
	 * count.
	 *
	 * @param sender       the OpenCelium user who changes or deletes the global variable
	 * @param name         the name of the global variable; the comparison is case-sensitive
	 * @param workflowKeys the keys of the workflows that do not count: those of a new workflow limit; empty to count each
	 *                     workflow
	 * @return each other workflow that uses the global variable: named when the sender can read it, or only counted
	 */
	UsingWorkflows workflowsUsing(UserPrincipal sender, String name, Collection<String> workflowKeys);

}
