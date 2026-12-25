package io.opencelium.core.secrets.keys;

import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import io.opencelium.core.testsupport.Bytes;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

class JobMessageKeyPairTest {

	@ParameterizedTest
	@CsvSource({ "ENGINE, X25519", "SIGNATURE, Ed25519" })
	void closeZeroesThePrivateKeyAndMakesItUnusable(JobMessageKeyPurpose purpose, String algorithm)
			throws GeneralSecurityException {
		KeyPair generated = KeyPairGenerator.getInstance(algorithm).generateKeyPair();
		byte[] material = Bytes.of(generated.getPrivate());
		var keyPair = new JobMessageKeyPair(purpose, 1, generated.getPublic(), material);
		assertThat(keyPair.privateKey()).isEqualTo(generated.getPrivate());

		keyPair.close();

		assertThat(material).containsOnly(0);
		assertThatIllegalStateException().isThrownBy(keyPair::privateKey).withMessageContaining("closed");
	}

}
