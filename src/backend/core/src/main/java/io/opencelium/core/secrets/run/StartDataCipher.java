package io.opencelium.core.secrets.run;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;

import javax.crypto.Cipher;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.data.mapping.MappingException;
import org.springframework.modulith.NamedInterface;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.common.transport.JobMessageParts;
import io.opencelium.core.secrets.keys.DekAccess;
import io.opencelium.core.secrets.keys.WrongKeyException;
import io.opencelium.core.tenant.CurrentTenant;
import io.opencelium.execution.secrets.AesGcm;

@NamedInterface(name = "start-data", propagate = false)
public final class StartDataCipher {

	private static final String KEY_ALGORITHM = "AES";

	private final SecureRandom random = new SecureRandom();

	private final DekAccess deks;

	private final CurrentTenant currentTenant;

	StartDataCipher(DekAccess deks, CurrentTenant currentTenant) {
		this.deks = deks;
		this.currentTenant = currentTenant;
	}

	public EncryptedStartData encrypt(String run, byte[] startData) {
		TenantId tenant = currentTenant.get();
		byte[] iv = new byte[JobMessageParts.IV_LENGTH];
		random.nextBytes(iv);
		return deks.use(tenant, (version, dek) -> {
			try {
				return new EncryptedStartData(version, iv,
						cipher(Cipher.ENCRYPT_MODE, dek, iv, tenant, run, version).doFinal(startData));
			}
			catch (GeneralSecurityException ex) {
				throw new IllegalStateException("AES-GCM is not available in this JVM.", ex);
			}
		});
	}

	/// A database that does not answer keeps its own exception, because it says nothing about the start data.
	public byte[] decrypt(String run, EncryptedStartData encrypted) {
		TenantId tenant = currentTenant.get();
		try {
			return deks.use(tenant, encrypted.dekVersion(), (version, dek) -> {
				try {
					return cipher(Cipher.DECRYPT_MODE, dek, encrypted.iv(), tenant, run, version)
						.doFinal(encrypted.ciphertext());
				}
				catch (GeneralSecurityException notReadable) {
					throw new SecretNotReadableException(notReadable.getClass());
				}
			});
		}
		catch (IllegalStateException | IllegalArgumentException | MappingException | WrongKeyException notReadable) {
			throw new SecretNotReadableException(notReadable.getClass());
		}
	}

	private static Cipher cipher(int mode, byte[] dek, byte[] iv, TenantId tenant, String run, int version)
			throws GeneralSecurityException {
		// With a purpose: the same DEK encrypts the secrets of the tenant, and no ciphertext may pass as another kind.
		String associatedData = "opencelium-start-data:" + tenant.value() + ":" + run + ":" + version;
		return AesGcm.cipher(mode, new SecretKeySpec(dek, KEY_ALGORITHM), iv,
				associatedData.getBytes(StandardCharsets.UTF_8));
	}

}
