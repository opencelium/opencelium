package io.opencelium.core.workflow;

import java.util.Optional;
import java.util.Set;

import org.springframework.modulith.NamedInterface;

/**
 * No method examines an access level, because nobody is logged in at the turn of a run, at the time of a schedule and at
 * the call of a webhook. A start by an OpenCelium user must examine the sender first, with
 * {@link WorkflowLookup#findForStart}. No other request of an OpenCelium user may use these methods.
 */
@NamedInterface(name = "runs", propagate = false)
public interface WorkflowsForRuns {

	Optional<WorkflowForStart> findLastVersion(String key);

	/** Without the nodes, because a workflow can have many megabytes. */
	Optional<WorkflowRevision> findRevision(String key);

	Set<String> findWithOnlyOneOpenRun(Set<String> keys);

	/** Here a waiting run counts too. For {@link #findWithOnlyOneOpenRun}, only an open run counts. */
	boolean permitsOnlyOneRun(String key);

}
