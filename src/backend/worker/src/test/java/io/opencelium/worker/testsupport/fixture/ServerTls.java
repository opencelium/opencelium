package io.opencelium.worker.testsupport.fixture;

import java.io.IOException;
import java.security.GeneralSecurityException;
import java.security.KeyStore;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;

import io.opencelium.execution.testsupport.fixture.TestCa.ServerCertificate;

/// The TLS of a server that shows a certificate of a test CA. Not in the test fixtures of `execution`, because its build
/// rules examine them and permit a key store only in the package with the secrets of a run.
public final class ServerTls {

	private ServerTls() {
	}

	public static SSLContext of(ServerCertificate certificate) {
		char[] password = certificate.password().toCharArray();
		try {
			KeyManagerFactory keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
			keys.init(KeyStore.getInstance(certificate.keyStore().toFile(), password), password);
			SSLContext tls = SSLContext.getInstance("TLS");
			tls.init(keys.getKeyManagers(), null, null);
			return tls;
		}
		catch (GeneralSecurityException | IOException ex) {
			throw new IllegalStateException("The server of the test has no certificate.", ex);
		}
	}

}
