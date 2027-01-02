package io.opencelium.core.secrets.keys;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class CorePublicKeyTest {

	@Test
	void encodedGivesThePublicKeyOfTheSignatureAndNotTheOneOfTheEngine() {
		try (JobMessageKeyPair engine = JobMessageKeyPair.generate(JobMessageKeyPurpose.ENGINE, 1);
				JobMessageKeyPair signature = JobMessageKeyPair.generate(JobMessageKeyPurpose.SIGNATURE, 1)) {
			JobMessageKeysLoader loader = mock(JobMessageKeysLoader.class);
			when(loader.keyPair(JobMessageKeyPurpose.ENGINE)).thenReturn(engine);
			when(loader.keyPair(JobMessageKeyPurpose.SIGNATURE)).thenReturn(signature);

			assertThat(new CorePublicKey(loader).encoded()).isEqualTo(signature.publicKey().getEncoded());
		}
	}

}
