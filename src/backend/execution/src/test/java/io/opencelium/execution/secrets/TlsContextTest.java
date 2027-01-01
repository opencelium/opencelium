package io.opencelium.execution.secrets;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.file.Path;
import java.util.List;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLHandshakeException;
import javax.net.ssl.SSLSocket;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import io.opencelium.execution.testsupport.fixture.ServerTls;
import io.opencelium.execution.testsupport.fixture.TestCa;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrowsExactly;

/// A server on the loopback address shows a certificate of the CA of a company, which Java does not know by default. The
/// context completes the TLS handshake only when it has the certificate of this CA.
class TlsContextTest {

	private static final String TRUST_STORE = "javax.net.ssl.trustStore";

	private static TestCa ca;

	private static TestCa otherCa;

	private static SSLContext server;

	@BeforeAll
	static void makeTheCertificates(@TempDir Path directory) {
		ca = new TestCa(directory);
		otherCa = new TestCa(directory);
		server = ServerTls.of(ca.certificateFor("rabbit.internal"));
	}

	@Test
	void ofTrustsTheServerWhenOneCaOfTheTextSignedItsCertificate() {
		for (String text : List.of(ca.certificate(), ca.certificate() + otherCa.certificate(),
				otherCa.certificate() + ca.certificate())) {
			SSLContext client = TlsContext.of(text);

			assertDoesNotThrow(() -> connect(client));
		}
	}

	@Test
	void ofRefusesTheServerWhenNoCaOfTheTextSignedItsCertificate() {
		SSLContext client = TlsContext.of(otherCa.certificate());

		assertThrowsExactly(SSLHandshakeException.class, () -> connect(client));
	}

	/// The system property names the CA certificates of Java for the whole JVM, so it must not stay for the next test.
	@Test
	void ofTrustsTheServerWhenItGetsNoTextAndTheCaIsOneOfJava() {
		String before = System.getProperty(TRUST_STORE);
		System.setProperty(TRUST_STORE, ca.trustStore().toString());
		try {
			SSLContext client = TlsContext.of(null);

			assertDoesNotThrow(() -> connect(client));
		}
		finally {
			if (before == null) {
				System.clearProperty(TRUST_STORE);
			}
			else {
				System.setProperty(TRUST_STORE, before);
			}
		}
	}

	@Test
	void ofRefusesTheServerOfACompanyWhenItGetsNoText() {
		SSLContext client = TlsContext.of(null);

		assertThrowsExactly(SSLHandshakeException.class, () -> connect(client));
	}

	private static void connect(SSLContext client) throws IOException {
		try (ServerSocket listener = server.getServerSocketFactory()
			.createServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
			Thread.ofVirtual().start(() -> acceptOne(listener));
			try (SSLSocket socket = (SSLSocket) client.getSocketFactory()
				.createSocket(listener.getInetAddress(), listener.getLocalPort())) {
				socket.startHandshake();
			}
		}
	}

	private static void acceptOne(ServerSocket listener) {
		try (SSLSocket accepted = (SSLSocket) listener.accept()) {
			accepted.startHandshake();
		}
		catch (IOException refused) {
			// The client gets the failure of its own side.
		}
	}

}
