package io.opencelium.core.authz;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

import io.opencelium.core.config.DeploymentMode;

public final class StoredTenantAdmin {

	private final StoredAdmin admin;

	StoredTenantAdmin(DeploymentMode deploymentMode, StoredSenders senders) {
		this.admin = new StoredAdmin(deploymentMode, senders);
	}

	public boolean check(Authentication authentication) {
		return admin.check(authentication);
	}

	/**
	 * Ask directly before a write that stays: the body can arrive a long time after the method security ran. Ask also
	 * after a write that a parallel request of this rule reads: then at most 1 of 2 passes.
	 */
	public void require() {
		if (!check(SecurityContextHolder.getContext().getAuthentication())) {
			throw new AccessDeniedException("The login of the request does not pass the rule tenant admin with the stored"
					+ " sender.");
		}
	}

}
