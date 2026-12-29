package io.opencelium.core.user;

import io.opencelium.common.tenant.TenantId;

public final class AdminAlreadyExistsException extends RuntimeException {

	public AdminAlreadyExistsException(TenantId tenant) {
		super("Tenant " + tenant + " already has an admin user.");
	}

}
