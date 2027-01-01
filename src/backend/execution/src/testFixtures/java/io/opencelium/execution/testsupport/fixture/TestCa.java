package io.opencelium.execution.testsupport.fixture;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/// The CA of a company, with the certificates that it signs. The program `keytool` of Java makes each key during the test, so
/// the repository holds no key.
public final class TestCa {

	private static final String CA = "ca";

	private static final String STORE_TYPE = "PKCS12";

	private final String password = "Pw-" + UUID.randomUUID();

	private final Path directory;

	private final Path keyStore;

	private final Path pem;

	private final String certificate;

	public TestCa(Path parent) {
		try {
			directory = Files.createTempDirectory(parent, CA);
			keyStore = directory.resolve("ca.p12");
			makeKeys(CA, "CN=The CA " + directory.getFileName(), "-ext", "bc:c=ca:true", "-validity", "2");
			pem = directory.resolve("ca.pem");
			keytool("-exportcert", "-rfc", "-alias", CA, "-file", pem.toString(), "-keystore", keyStore.toString(),
					"-storepass", password);
			// The keytool ends some of the lines with CR LF.
			certificate = Files.readString(pem).replace("\r\n", "\n");
		}
		catch (IOException ex) {
			throw new UncheckedIOException("The CA of the test has no directory or no certificate.", ex);
		}
	}

	/// The CA certificate as PEM text, with the line end LF.
	public String certificate() {
		return certificate;
	}

	/// A new trust store with this CA only. The type is JKS, because Java reads the certificates in it without a password.
	public Path trustStore() {
		Path trustStore = directory.resolve(UUID.randomUUID() + ".jks");
		keytool("-importcert", "-noprompt", "-alias", CA, "-file", pem.toString(), "-keystore", trustStore.toString(),
				"-storetype", "JKS", "-storepass", password);
		return trustStore;
	}

	public ServerCertificate certificateFor(String hostName) {
		return sign(hostName, "-validity", "2");
	}

	public ServerCertificate expiredCertificateFor(String hostName) {
		return sign(hostName, "-startdate", "-2d", "-validity", "1");
	}

	private ServerCertificate sign(String hostName, String... validity) {
		String alias = UUID.randomUUID().toString();
		List<String> options = new ArrayList<>(List.of("-signer", CA, "-ext", "san=dns:" + hostName));
		options.addAll(List.of(validity));
		makeKeys(alias, "CN=" + hostName, options.toArray(String[]::new));
		// In a file of its own: with the key of the CA next to it, a server can show the certificate of the CA.
		Path own = directory.resolve(alias + ".p12");
		keytool("-importkeystore", "-srckeystore", keyStore.toString(), "-srcstorepass", password, "-srcalias", alias,
				"-destkeystore", own.toString(), "-deststoretype", STORE_TYPE, "-deststorepass", password);
		return new ServerCertificate(own, password);
	}

	private void makeKeys(String alias, String name, String... options) {
		List<String> arguments = new ArrayList<>(List.of("-genkeypair", "-alias", alias, "-dname", name, "-keyalg", "EC",
				"-groupname", "secp256r1", "-keystore", keyStore.toString(), "-storetype", STORE_TYPE, "-storepass",
				password));
		arguments.addAll(List.of(options));
		keytool(arguments.toArray(String[]::new));
	}

	private static void keytool(String... arguments) {
		List<String> command = new ArrayList<>();
		command.add(Path.of(System.getProperty("java.home"), "bin", "keytool").toString());
		command.addAll(List.of(arguments));
		try {
			Process keytool = new ProcessBuilder(command).redirectErrorStream(true).start();
			String output = new String(keytool.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
			if (keytool.waitFor() != 0) {
				throw new IllegalStateException("The keytool failed: " + output);
			}
		}
		catch (IOException ex) {
			throw new UncheckedIOException("The keytool of Java did not start.", ex);
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException("The test ended while the keytool made a certificate.", ex);
		}
	}

	/// The key store with the key and the certificate of 1 server.
	public record ServerCertificate(Path keyStore, String password) {

		@Override
		public String toString() {
			return "ServerCertificate[keyStore=" + keyStore + "]";
		}

	}

}
