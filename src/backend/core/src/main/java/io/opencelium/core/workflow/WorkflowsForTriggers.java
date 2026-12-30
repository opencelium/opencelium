package io.opencelium.core.workflow;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.modulith.NamedInterface;

import io.opencelium.common.acl.AccessLevel;
import io.opencelium.core.auth.UserPrincipal;

@NamedInterface(name = "triggers", propagate = false)
public interface WorkflowsForTriggers {

	/// Empty for an unknown key and for no access: the caller must not tell the 2 cases apart. An access level below
	/// `needed` throws the refusal of the access control, which the caller must not catch. Above `VIEW`, a deleted and
	/// a locked sender also get an exception in the self-host mode. Ask again directly before a write.
	Optional<WorkflowForTrigger> find(UserPrincipal sender, String key, AccessLevel needed);

	/// Only above `VIEW`, this examines the sender before it gives `Permitted`, with the same exceptions as [#find] for
	/// a deleted and a locked sender. Ask again directly before a write.
	WorkflowsByKey findByKeys(UserPrincipal sender, Collection<String> keys, AccessLevel needed);

	/// Only for a read: each access level counts, also `VIEW`, and nothing examines if the sender still exists. The rule
	/// "tenant admin" adds no workflow here, the same as in the list of the workflows.
	List<WorkflowForTrigger> findListed(UserPrincipal reader);

	/// Only for a read, the same as [#findListed]. For the tenant admin, each workflow of the tenant.
	List<WorkflowForTrigger> findAll(UserPrincipal reader);

	/// The applied time zone of each workflow, by the workflow key. A key without a workflow is not in the result. This
	/// examines no access level, so only the timer of the schedules may call it.
	Map<String, String> findTimeZones(Collection<String> keys);

}
