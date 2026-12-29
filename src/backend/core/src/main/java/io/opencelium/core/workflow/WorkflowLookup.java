package io.opencelium.core.workflow;

import java.util.Optional;

import io.opencelium.core.auth.UserPrincipal;

/** Each method must give nothing for an unknown key and for no access: the caller must not tell the 2 cases apart. */
public interface WorkflowLookup {

	Optional<WorkflowRevision> findForStart(UserPrincipal sender, String key);

	Optional<WorkflowRevision> findForStop(UserPrincipal sender, String key);

	/**
	 * The roles of the session JWT are sufficient here, also after their removal, so a start or a stop must not use it.
	 */
	Optional<WorkflowRevision> findForRead(UserPrincipal reader, String key);

}
