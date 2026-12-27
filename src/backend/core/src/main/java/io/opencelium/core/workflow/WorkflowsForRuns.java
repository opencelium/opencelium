package io.opencelium.core.workflow;

import java.util.Optional;
import java.util.Set;

import org.springframework.modulith.NamedInterface;

/**
 * The workflows of the current tenant at the start and at the turn of a run. The reads examine no access level: a start
 * examines the access level of the sender first, with {@link WorkflowLookup#findForStart}, and nobody is logged in at the
 * turn. The checks at the turn then examine the sender and the owner of the workflow. So these operations must serve no other
 * request of an OpenCelium user, and the name {@code workflow::runs} opens only this interface to the feature that starts the
 * runs and gives the turns.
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

	/**
	 * Tells if the workflow permits only 1 run that waits or is open, from the second start in the settings of its last saved
	 * version. A start of such a workflow gives no run during another one. The nodes stay in the database.
	 *
	 * @param key the workflow key
	 * @return {@code false} also for a workflow that does not exist and for a workflow whose stored choice is unreadable, as in
	 *         {@link #findWithOnlyOneOpenRun}
	 */
	boolean permitsOnlyOneRun(String key);

}
