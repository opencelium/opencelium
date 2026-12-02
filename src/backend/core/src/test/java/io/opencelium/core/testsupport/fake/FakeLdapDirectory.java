package io.opencelium.core.testsupport.fake;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

import javax.net.ssl.TrustManager;

import com.unboundid.ldap.listener.InMemoryDirectoryServer;
import com.unboundid.ldap.listener.InMemoryDirectoryServerConfig;
import com.unboundid.ldap.listener.InMemoryListenerConfig;
import com.unboundid.ldap.listener.interceptor.InMemoryInterceptedSimpleBindRequest;
import com.unboundid.ldap.listener.interceptor.InMemoryInterceptedSimpleBindResult;
import com.unboundid.ldap.listener.interceptor.InMemoryOperationInterceptor;
import com.unboundid.ldap.sdk.DN;
import com.unboundid.ldap.sdk.LDAPConnection;
import com.unboundid.ldap.sdk.LDAPException;
import com.unboundid.ldap.sdk.ResultCode;
import com.unboundid.util.ssl.KeyStoreKeyManager;
import com.unboundid.util.ssl.SSLUtil;
import com.unboundid.util.ssl.TrustAllTrustManager;
import com.unboundid.util.ssl.cert.ManageCertificates;

/**
 * An LDAP directory for the tests: an in-memory LDAP server of the UnboundID library on a free port of 127.0.0.1. Its
 * server URL has the address and not the name {@code localhost}, so that a client makes no name lookup before it
 * connects. The server has plain LDAP, or with {@link #withLdaps} LDAPS with a self-signed certificate that the JVM
 * does not trust.
 * <p>
 * The server accepts a simple bind with the bind DN and the bind password that the test gives, and it refuses each
 * other simple bind with "invalid credentials", as an LDAP directory does for a wrong DN or a wrong password. The test
 * gives the bind password from a generator, so that no password is fixed in the code. With
 * {@link #answerEachBindWith} the server answers each simple bind with another result code, as an LDAP directory that
 * refuses a bind for a reason of its own. The fake records each simple bind, so that a test sees the bind DN of each
 * bind, whether the server accepted it, and the number of binds. It writes no log.
 */
public final class FakeLdapDirectory implements AutoCloseable {

	/** The base DN of the directory. */
	public static final String BASE_DN = "dc=example,dc=com";

	private static final byte[] LOOPBACK = { 127, 0, 0, 1 };

	private static final String KEY_STORE_TYPE = "PKCS12";

	private static final String KEY_STORE_FILE = "server.p12";

	private final InMemoryDirectoryServer server;

	private final String scheme;

	private final List<Bind> binds = new CopyOnWriteArrayList<>();

	private volatile ResultCode bindAnswer;

	/**
	 * Starts the server with plain LDAP on a free port.
	 *
	 * @param bindDn       the DN of the bind that the server accepts
	 * @param bindPassword the password of the bind that the server accepts
	 */
	public FakeLdapDirectory(String bindDn, String bindPassword) {
		this(bindDn, bindPassword, false);
	}

	/**
	 * Starts the server with LDAPS on a free port. Its certificate is a new self-signed certificate that the fake makes
	 * at the start, so no test resource holds a key. No CA signed it, so a client with the trust store of the JVM ends
	 * the TLS handshake before it sends a bind. At the start, the fake checks that a client that trusts the
	 * certificate completes the handshake.
	 *
	 * @param bindDn       the DN of the bind that the server accepts
	 * @param bindPassword the password of the bind that the server accepts
	 * @return the started server; its server URL has {@code ldaps}
	 */
	public static FakeLdapDirectory withLdaps(String bindDn, String bindPassword) {
		return new FakeLdapDirectory(bindDn, bindPassword, true);
	}

	private FakeLdapDirectory(String bindDn, String bindPassword, boolean ldaps) {
		Objects.requireNonNull(bindDn, "bindDn");
		Objects.requireNonNull(bindPassword, "bindPassword");
		scheme = ldaps ? "ldaps" : "ldap";
		try {
			InetAddress address = InetAddress.getByAddress(LOOPBACK);
			InMemoryDirectoryServerConfig config = new InMemoryDirectoryServerConfig(BASE_DN);
			config.addAdditionalBindCredentials(bindDn, bindPassword);
			config.setListenerConfigs(ldaps ? ldapsListener(address)
					: InMemoryListenerConfig.createLDAPConfig(scheme, address, 0, null));
			config.addInMemoryOperationInterceptor(new BindRecorder());
			server = new InMemoryDirectoryServer(config);
			server.startListening();
		}
		catch (LDAPException | UnknownHostException ex) {
			throw new IllegalStateException("The fake LDAP directory did not start.", ex);
		}
		if (ldaps) {
			completeOneTlsHandshake();
		}
	}

	/**
	 * Connects once with a client that trusts each certificate and reads the root DSE without a bind. Thus a client
	 * that refuses the certificate ends the handshake for that reason only, and not because the listener can complete
	 * no handshake at all. The check records no bind.
	 */
	private void completeOneTlsHandshake() {
		try (LDAPConnection connection = new LDAPConnection(
				new SSLUtil(new TrustAllTrustManager()).createSSLSocketFactory(), "127.0.0.1", server.getListenPort())) {
			connection.getRootDSE();
		}
		catch (LDAPException | GeneralSecurityException ex) {
			server.shutDown(true);
			throw new IllegalStateException("The LDAPS listener of the fake LDAP directory completes no TLS handshake.",
					ex);
		}
	}

	/** @return the server URL, {@code ldap://127.0.0.1:<port>} or {@code ldaps://127.0.0.1:<port>} */
	public String url() {
		return scheme + "://127.0.0.1:" + server.getListenPort();
	}

	/**
	 * From now on, the server answers each simple bind with the result code, also a bind with the correct bind DN and
	 * bind password, and records it as refused.
	 *
	 * @param resultCode a result code other than success, for example {@link ResultCode#UNWILLING_TO_PERFORM}
	 */
	public void answerEachBindWith(ResultCode resultCode) {
		if (ResultCode.SUCCESS.equals(Objects.requireNonNull(resultCode, "resultCode"))) {
			throw new IllegalArgumentException("The fixed answer to a bind is a result code other than success.");
		}
		bindAnswer = resultCode;
	}

	/** @return each simple bind that the server got, in the order of their answers */
	public List<Bind> binds() {
		return List.copyOf(binds);
	}

	/** Stops the server and closes each connection to it. */
	@Override
	public void close() {
		server.shutDown(true);
	}

	/**
	 * 1 simple bind at the server.
	 *
	 * @param dn       the bind DN in its normalized form, so that a test compares it without regard to case and spaces;
	 *                 the text of the request when it is not a valid DN
	 * @param accepted {@code true} when the server accepted the DN and the password
	 */
	public record Bind(String dn, boolean accepted) {

		/**
		 * @param dn       a DN, which the record normalizes
		 * @param accepted {@code true} for an accepted bind
		 * @return the bind
		 */
		public static Bind of(String dn, boolean accepted) {
			return new Bind(normalized(dn), accepted);
		}

	}

	private static String normalized(String dn) {
		try {
			return DN.normalize(dn);
		}
		catch (LDAPException ex) {
			return dn;
		}
	}

	/**
	 * An LDAPS listener with a new self-signed certificate for 127.0.0.1, with an EC key. The certificate names the
	 * address itself, so that its making needs no name lookup of the local host, which can take many seconds. The
	 * temporary key store has a random password, and it is deleted as soon as the key manager has read it.
	 */
	private static InMemoryListenerConfig ldapsListener(InetAddress address) throws LDAPException {
		String keyStorePassword = UUID.randomUUID().toString();
		Path folder = null;
		try {
			folder = Files.createTempDirectory("fake-ldap-directory-");
			Path keyStore = folder.resolve(KEY_STORE_FILE);
			ByteArrayOutputStream errors = new ByteArrayOutputStream();
			ResultCode made = ManageCertificates.main(InputStream.nullInputStream(), OutputStream.nullOutputStream(),
					errors, "generate-self-signed-certificate", "--keystore", keyStore.toString(), "--keystore-password",
					keyStorePassword, "--keystore-type", KEY_STORE_TYPE, "--alias", "server", "--subject-dn",
					"CN=127.0.0.1", "--subject-alternative-name-ip-address", "127.0.0.1", "--key-algorithm", "EC",
					"--key-size-bits", "256", "--signature-algorithm", "SHA256withECDSA", "--days-valid", "1");
			if (!ResultCode.SUCCESS.equals(made)) {
				throw new IllegalStateException("The fake LDAP directory got no certificate: "
						+ errors.toString(StandardCharsets.UTF_8));
			}
			SSLUtil tls = new SSLUtil(new KeyStoreKeyManager(keyStore.toFile(), keyStorePassword.toCharArray(),
					KEY_STORE_TYPE, null), (TrustManager) null);
			return InMemoryListenerConfig.createLDAPSConfig("ldaps", address, 0, tls.createSSLServerSocketFactory(),
					null);
		}
		catch (IOException ex) {
			throw new UncheckedIOException("The fake LDAP directory got no folder for its key store.", ex);
		}
		catch (GeneralSecurityException ex) {
			throw new IllegalStateException("The fake LDAP directory could not read its key store.", ex);
		}
		finally {
			deleteKeyStore(folder);
		}
	}

	private static void deleteKeyStore(Path folder) {
		if (folder == null) {
			return;
		}
		try {
			Files.deleteIfExists(folder.resolve(KEY_STORE_FILE));
			Files.deleteIfExists(folder);
		}
		catch (IOException ex) {
			throw new UncheckedIOException("The temporary key store of the fake LDAP directory stays.", ex);
		}
	}

	/**
	 * Records each simple bind: a bind that gets the fixed answer of {@link #answerEachBindWith} at its request, and
	 * each other bind at its result.
	 */
	private final class BindRecorder extends InMemoryOperationInterceptor {

		@Override
		public void processSimpleBindRequest(InMemoryInterceptedSimpleBindRequest request) throws LDAPException {
			ResultCode answer = bindAnswer;
			if (answer != null) {
				binds.add(Bind.of(request.getRequest().getBindDN(), false));
				throw new LDAPException(answer);
			}
		}

		@Override
		public void processSimpleBindResult(InMemoryInterceptedSimpleBindResult result) {
			if (bindAnswer == null) {
				binds.add(Bind.of(result.getRequest().getBindDN(),
						result.getResult().getResultCode() == ResultCode.SUCCESS));
			}
		}

	}

}
