package io.opencelium.core.workflow;

import java.util.Optional;

import org.springframework.modulith.NamedInterface;

import io.opencelium.common.acl.AccessLevel;
import io.opencelium.core.auth.UserPrincipal;

@NamedInterface(name = "triggers", propagate = false)
public interface WorkflowsForTriggers {

	/// Empty for an unknown key and for no access: the caller must not tell the 2 cases apart. An access level below
	/// `needed` throws the refusal of the access control, which the caller must not catch.
	Optional<WorkflowForTrigger> find(UserPrincipal sender, String key, AccessLevel needed);

}
