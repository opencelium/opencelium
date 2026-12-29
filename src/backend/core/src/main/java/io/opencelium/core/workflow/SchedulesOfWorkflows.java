package io.opencelium.core.workflow;

import java.util.Collection;

import org.springframework.modulith.NamedInterface;

/// No method examines an access level, so only the move and the delete of a workflow may call them.
@NamedInterface(name = "triggers", propagate = false)
public interface SchedulesOfWorkflows {

	/// Call it before the workflows get their new owner, who can be an admin with access to each connector. A delete
	/// after one that stopped calls it again.
	void switchOff(Collection<String> workflowKeys);

	/// Call it after the delete of the workflow: a refused delete must keep the schedules.
	void deleteOf(String workflowKey);

}
