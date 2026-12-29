package io.opencelium.core.variables.use;

import java.util.Collection;
import java.util.Set;

import org.springframework.modulith.NamedInterface;

import io.opencelium.core.auth.UserPrincipal;

@NamedInterface(name = "in-use", propagate = false)
public interface WorkflowKeyAccess {

	/**
	 * Must give an unknown key and a key without access in the same way: the sender must not tell the 2 cases apart.
	 */
	Set<String> keysWithoutAccess(UserPrincipal sender, Collection<String> workflowKeys);

}
