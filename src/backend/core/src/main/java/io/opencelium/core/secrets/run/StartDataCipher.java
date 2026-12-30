package io.opencelium.core.secrets.run;

import org.springframework.modulith.NamedInterface;

import io.opencelium.core.secrets.keys.DekAccess;
import io.opencelium.core.tenant.CurrentTenant;

@NamedInterface(name = "start-data", propagate = false)
public final class StartDataCipher {

	private final DekAccess deks;

	private final CurrentTenant currentTenant;

	StartDataCipher(DekAccess deks, CurrentTenant currentTenant) {
		this.deks = deks;
		this.currentTenant = currentTenant;
	}

	public EncryptedStartData encrypt(String run, byte[] startData) {
		throw new UnsupportedOperationException();
	}

	public byte[] decrypt(String run, EncryptedStartData encrypted) {
		throw new UnsupportedOperationException();
	}

}
