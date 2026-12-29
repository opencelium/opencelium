package io.opencelium.common.secret;

import io.opencelium.common.tenant.TenantId;

public interface SecretProvider {

	/** Must not keep the array, because the caller zeroes it. */
	SecretReference store(TenantId owner, byte[] plaintext);

	/** Must give a new array at each call, because the caller zeroes it. */
	byte[] read(SecretReference reference);

	void delete(SecretReference reference);

}
