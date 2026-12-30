package io.opencelium.core.secrets.signature;

import org.springframework.modulith.NamedInterface;

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.common.secret.SecretReference;

@NamedInterface(name = "call-signature", propagate = false)
public final class CallSignatures {

	private final SecretProvider secrets;

	CallSignatures(SecretProvider secrets) {
		this.secrets = secrets;
	}

	/// An error of the secret storage keeps its own exception: it must not look like an incorrect signature.
	public boolean isCorrect(SecretReference signatureKey, byte[] body, byte[] signature) {
		throw new UnsupportedOperationException();
	}

}
