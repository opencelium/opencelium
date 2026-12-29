package io.opencelium.core.tenant;

import java.security.Principal;
import java.util.Optional;

import org.springframework.security.core.Authentication;

import io.opencelium.common.tenant.TenantId;

/**
 * The principal of a login names the tenant of its user. A login strategy puts a principal with this contract into
 * the authentication that it gives Spring Security. The request filter, and the gateway of the WebSocket sessions,
 * read the current tenant through {@link #tenantOf} and from nothing else: no header, no parameter and no body.
 */
public interface TenantPrincipal {

	TenantId tenantId();

	/**
	 * A WebSocket session keeps the user principal of the request of its handshake.
	 *
	 * @param userPrincipal {@code null} when nobody is logged in
	 * @return empty when nobody is logged in, when the authentication is not complete, or when its principal names no
	 *         tenant
	 */
	static Optional<TenantId> tenantOf(Principal userPrincipal) {
		if (userPrincipal instanceof Authentication login && login.isAuthenticated()
				&& login.getPrincipal() instanceof TenantPrincipal principal) {
			return Optional.of(principal.tenantId());
		}
		return Optional.empty();
	}

}
