package io.opencelium.core.workflow;

import java.util.Optional;

import org.springframework.modulith.NamedInterface;

/**
 * The workflows of the current tenant at the turn of a run. The read examines no access level: the start examined the
 * access level of the sender, and nobody is logged in at the turn. The checks at the turn then examine the sender and the
 * owner of the workflow. So this operation must serve no request of an OpenCelium user, and the name {@code workflow::runs}
 * opens only this interface to the feature that gives the turns.
 */
@NamedInterface(name = "runs", propagate = false)
public interface WorkflowsForRuns {

	/**
	 * Reads 1 workflow for a run that got its turn.
	 *
	 * @param key the workflow key
	 * @return the last saved version of the workflow with its owner and the connectors and the global variables of its
	 *         nodes, whether or not the owner can use them, and with the settings that apply at this moment; nothing when no
	 *         workflow of the current tenant has the key
	 * @throws IllegalStateException when a stored value of the workflow, or the value of an admin setting, is unreadable
	 */
	Optional<WorkflowForStart> findLastVersion(String key);

}
