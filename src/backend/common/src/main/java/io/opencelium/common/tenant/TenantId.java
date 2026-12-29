package io.opencelium.common.tenant;

import java.util.Objects;
import java.util.regex.Pattern;

public record TenantId(String value) {

	/** Must stay before the reserved IDs, because their construction uses it. */
	private static final Pattern FORM = Pattern.compile("[a-z0-9](?:[a-z0-9-]{0,62}[a-z0-9])?");

	/**
	 * Core stores this value, so it must not change. It is not the text {@code self-host} of the deployment mode, so
	 * that a document or a log line shows which of the 2 it names.
	 */
	public static final TenantId SELF_HOST = new TenantId("self-host-tenant");

	/**
	 * Core stores this value, so it must not change. In both deployment modes, it owns the secrets of the installation.
	 */
	public static final TenantId SYSTEM = new TenantId("system");

	public TenantId {
		Objects.requireNonNull(value, "value");
		if (!FORM.matcher(value).matches()) {
			// Without the value: a value from outside can have any character, also a line break in a log line.
			throw new IllegalArgumentException("Not a tenant ID: a tenant ID has 1 to 64 characters, each a letter a"
					+ " to z, a digit or a hyphen, and no hyphen first or last.");
		}
	}

	public static TenantId of(String value) {
		return new TenantId(value);
	}

	/**
	 * For each value from outside core, for example from the Service Portal: a reserved ID there would reach the data
	 * of the self-hosted installation or of the installation itself.
	 */
	public static TenantId fromOutside(String value) {
		TenantId tenant = of(value);
		if (tenant.isReserved()) {
			throw new IllegalArgumentException("The tenant ID '" + tenant + "' is reserved: only core gives it.");
		}
		return tenant;
	}

	public boolean isReserved() {
		return equals(SELF_HOST) || equals(SYSTEM);
	}

	@Override
	public String toString() {
		return value;
	}

}
