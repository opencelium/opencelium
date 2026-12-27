package io.opencelium.core.workflow;

import java.util.Optional;
import java.util.Set;

import org.springframework.modulith.NamedInterface;

/**
 * The workflows of the current tenant at the turn of a run. The reads examine no access level: the start examined the
 * access level of the sender, and nobody is logged in at the turn. The checks at the turn then examine the sender and the
 * owner of the workflow. So these operations must serve no request of an OpenCelium user, and the name
 * {@code workflow::runs} opens only this interface to the feature that gives the turns.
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

	/**
	 * Finds the workflows that permit only 1 open run at a time, from the second start in the settings of their last saved
	 * version. The nodes stay in the database, so a caller can ask before each turn.
	 *
	 * @param keys the workflow keys to examine
	 * @return the keys of these workflows; a part of the given ones. A workflow that does not exist and a workflow whose
	 *         stored choice is unreadable count as workflows without a choice, so their runs get a turn, and
	 *         {@link #findLastVersion} then shows the reason why they cannot start.
	 */
	Set<String> findWithOnlyOneOpenRun(Set<String> keys);

}
