package io.opencelium.core.tenant;

/** There is no default tenant, on purpose: the data of 1 tenant must not reach another tenant. */
public final class NoCurrentTenantException extends IllegalStateException {

	NoCurrentTenantException() {
		super("No current tenant: this work does not run through the tenant runner. Run it with the tenant of its"
				+ " request or of the record that starts it.");
	}

}
