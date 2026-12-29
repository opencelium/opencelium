package io.opencelium.core.tenant;

import java.security.Principal;
import java.util.Optional;

import org.springframework.security.core.Authentication;

import io.opencelium.common.tenant.TenantId;

public interface TenantPrincipal {

	TenantId tenantId();

	/**
	 * In the cloud mode, the tenant comes from the login only: a client could name each tenant in a header, a parameter
	 * or a body.
	 */
	static Optional<TenantId> tenantOf(Principal userPrincipal) {
		if (userPrincipal instanceof Authentication login && login.isAuthenticated()
				&& login.getPrincipal() instanceof TenantPrincipal principal) {
			return Optional.of(principal.tenantId());
		}
		return Optional.empty();
	}

}
