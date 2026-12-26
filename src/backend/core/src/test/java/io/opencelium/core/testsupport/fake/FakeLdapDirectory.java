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
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;

import javax.net.ssl.TrustManager;

import com.unboundid.ldap.listener.InMemoryDirectoryServer;
import com.unboundid.ldap.listener.InMemoryDirectoryServerConfig;
import com.unboundid.ldap.listener.InMemoryListenerConfig;
import com.unboundid.ldap.listener.interceptor.InMemoryInterceptedAddRequest;
import com.unboundid.ldap.listener.interceptor.InMemoryInterceptedCompareRequest;
import com.unboundid.ldap.listener.interceptor.InMemoryInterceptedDeleteRequest;
import com.unboundid.ldap.listener.interceptor.InMemoryInterceptedExtendedRequest;
import com.unboundid.ldap.listener.interceptor.InMemoryInterceptedModifyDNRequest;
import com.unboundid.ldap.listener.interceptor.InMemoryInterceptedModifyRequest;
import com.unboundid.ldap.listener.interceptor.InMemoryInterceptedSASLBindRequest;
import com.unboundid.ldap.listener.interceptor.InMemoryInterceptedSearchRequest;
import com.unboundid.ldap.listener.interceptor.InMemoryInterceptedSimpleBindRequest;
import com.unboundid.ldap.listener.interceptor.InMemoryInterceptedSimpleBindResult;
import com.unboundid.ldap.listener.interceptor.InMemoryOperationInterceptor;
import com.unboundid.ldap.sdk.Attribute;
import com.unboundid.ldap.sdk.Control;
import com.unboundid.ldap.sdk.DN;
import com.unboundid.ldap.sdk.Entry;
import com.unboundid.ldap.sdk.LDAPConnection;
import com.unboundid.ldap.sdk.LDAPException;
import com.unboundid.ldap.sdk.OperationType;
import com.unboundid.ldap.sdk.RDN;
import com.unboundid.ldap.sdk.ResultCode;
import com.unboundid.ldap.sdk.SearchResultReference;
import com.unboundid.ldap.sdk.extensions.WhoAmIExtendedRequest;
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
 * <p>
 * The directory has the base entry {@value #BASE_DN} and the entry {@value #PEOPLE_DN}. A test adds the LDAP accounts
 * of its case below {@value #PEOPLE_DN} with {@link #addAccount}: each LDAP account accepts a simple bind with its DN
 * and its password. As many LDAP directories do, the server refuses a search of a connection without an accepted bind,
 * so a client must bind with the bind DN before it searches. The fake records each search and counts each request of
 * a client, so that a test sees that a login sent no request; {@link #forgetRequests} forgets the requests that came
 * before, for example the bind of the save of the LDAP configuration.
 * <p>
 * The directory also has the entry {@value #GROUPS_DN}. A test adds the groups of its case below it with
 * {@link #addGroup}: each group is an entry of the object class {@code groupOfNames} with the DN of each of its LDAP
 * accounts in the attribute {@code member}, so the group search filter {@code (member={0})} finds the groups of an LDAP
 * account. With {@link #answerEachSearchWith} the server answers each search of a search base with an error result, as
 * an LDAP directory that refuses the group search for a reason of its own. With {@link #answerEachSearchWithReferral}
 * the server answers each search of a search base with a referral, as an LDAP directory that does not hold the search
 * base. With {@link #neverAnswerEachSearchOf} the server gives no answer to a search of a search base, as an LDAP
 * server that stops answering after the bind of the LDAP account; it holds each such search until {@link #close}.
 */
public final class FakeLdapDirectory implements AutoCloseable {

	/** The base DN of the directory. */
	public static final String BASE_DN = "dc=example,dc=com";

	/** The DN of the entry below which {@link #addAccount} adds each LDAP account. */
	public static final String PEOPLE_DN = "ou=people," + BASE_DN;

	/** The DN of the entry below which {@link #addGroup} adds each group. */
	public static final String GROUPS_DN = "ou=groups," + BASE_DN;

	private static final byte[] LOOPBACK = { 127, 0, 0, 1 };

	private static final String KEY_STORE_TYPE = "PKCS12";

	private static final String KEY_STORE_FILE = "server.p12";

	private final InMemoryDirectoryServer server;

	private final String scheme;

	private final List<Bind> binds = new CopyOnWriteArrayList<>();

	private final List<Search> searches = new CopyOnWriteArrayList<>();

	private final List<Referral> referrals = new CopyOnWriteArrayList<>();

	private final AtomicInteger requests = new AtomicInteger();

	/** The fixed answer to each search of a search base, by the normalized DN of the search base. */
	private final Map<String, ResultCode> searchAnswers = new ConcurrentHashMap<>();

	/** The LDAP URL of the referral that answers each search of a search base, by the normalized DN of the base. */
	private final Map<String, String> searchReferrals = new ConcurrentHashMap<>();

	/** The normalized DN of each search base whose searches get no answer. */
	private final Set<String> silentSearchBases = ConcurrentHashMap.newKeySet();

	/** The hold of each search base whose searches wait for {@link #releaseSearches}, by the normalized DN. */
	private final Map<String, CountDownLatch> heldSearchBases = new ConcurrentHashMap<>();

	/** Released by {@link #close}, so that no held search outlives the server. */
	private final CountDownLatch stopped = new CountDownLatch(1);

	private volatile ResultCode bindAnswer;

	/**
	 * Starts the server with plain LDAP on a free port.
	 *
	 * @param bindDn       the DN of the bind that the server accepts
	 * @param bindPassword the password of the bind that the server accepts
	 */
	public FakeLdapDirectory(String bindDn, String bindPassword) {
		this(bindDn, bindPassword, false, 0);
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
		return new FakeLdapDirectory(bindDn, bindPassword, true, 0);
	}

	/**
	 * Starts the server with plain LDAP on a free port and a size limit of its own, as an LDAP directory with a limit
	 * for each search: a search that finds more entries gets the first entries up to the limit and then the result
	 * "size limit exceeded", whatever size limit the client asks for.
	 *
	 * @param bindDn       the DN of the bind that the server accepts
	 * @param bindPassword the password of the bind that the server accepts
	 * @param maxSizeLimit the largest number of entries of the answer to 1 search, 1 or more
	 * @return the started server
	 */
	public static FakeLdapDirectory withMaxSizeLimit(String bindDn, String bindPassword, int maxSizeLimit) {
		if (maxSizeLimit < 1) {
			throw new IllegalArgumentException("The size limit of the server is 1 entry or more.");
		}
		return new FakeLdapDirectory(bindDn, bindPassword, false, maxSizeLimit);
	}

	/** @param maxSizeLimit the size limit of the server, or 0 for no limit */
	private FakeLdapDirectory(String bindDn, String bindPassword, boolean ldaps, int maxSizeLimit) {
		Objects.requireNonNull(bindDn, "bindDn");
		Objects.requireNonNull(bindPassword, "bindPassword");
		scheme = ldaps ? "ldaps" : "ldap";
		try {
			InetAddress address = InetAddress.getByAddress(LOOPBACK);
			InMemoryDirectoryServerConfig config = new InMemoryDirectoryServerConfig(BASE_DN);
			config.addAdditionalBindCredentials(bindDn, bindPassword);
			config.setListenerConfigs(ldaps ? ldapsListener(address)
					: InMemoryListenerConfig.createLDAPConfig(scheme, address, 0, null));
			config.setAuthenticationRequiredOperationTypes(OperationType.SEARCH);
			if (maxSizeLimit > 0) {
				config.setMaxSizeLimit(maxSizeLimit);
			}
			config.addInMemoryOperationInterceptor(new RequestRecorder());
			server = new InMemoryDirectoryServer(config);
			server.add(new Entry(BASE_DN, new Attribute("objectClass", "top", "domain"),
					new Attribute("dc", "example")));
			server.add(new Entry(PEOPLE_DN, new Attribute("objectClass", "top", "organizationalUnit"),
					new Attribute("ou", "people")));
			server.add(new Entry(GROUPS_DN, new Attribute("objectClass", "top", "organizationalUnit"),
					new Attribute("ou", "groups")));
			server.startListening();
		}
		catch (LDAPException | UnknownHostException ex) {
			throw new IllegalStateException("The fake LDAP directory did not start.", ex);
		}
		if (ldaps) {
			completeOneTlsHandshake();
		}
		forgetRequests();
	}

	/**
	 * Connects once with a client that trusts each certificate and asks "who am I" without a bind: the server refuses
	 * a search without a bind, so the check does not read the root DSE. Thus a client that refuses the certificate ends
	 * the handshake for that reason only, and not because the listener can complete no handshake at all. The check
	 * records no bind, and the constructor forgets its request.
	 */
	private void completeOneTlsHandshake() {
		try (LDAPConnection connection = new LDAPConnection(
				new SSLUtil(new TrustAllTrustManager()).createSSLSocketFactory(), "127.0.0.1", server.getListenPort())) {
			connection.processExtendedOperation(new WhoAmIExtendedRequest());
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

	/**
	 * From now on, the server answers each search whose search base is the DN with the result code, after it records
	 * the search. A search of another search base gets its normal answer.
	 *
	 * @param baseDn     the search base, for example {@value #GROUPS_DN}; a DN that differs only in upper case and lower
	 *                   case, or in the spaces around the separators, is the same search base
	 * @param resultCode a result code other than success, for example {@link ResultCode#UNWILLING_TO_PERFORM}
	 */
	public void answerEachSearchWith(String baseDn, ResultCode resultCode) {
		if (ResultCode.SUCCESS.equals(Objects.requireNonNull(resultCode, "resultCode"))) {
			throw new IllegalArgumentException("The fixed answer to a search is a result code other than success.");
		}
		searchAnswers.put(normalized(baseDn), resultCode);
	}

	/**
	 * From now on, the server answers each search whose search base is the DN with the result code "referral" and the
	 * LDAP URL, after it records the search: the server does not hold the search base, and names a server that does.
	 * The search gives no entry. This is not a search result reference of {@link #addReferral}, which comes with the
	 * entries of a successful search.
	 *
	 * @param baseDn  the search base, for example {@value #GROUPS_DN}; a DN that differs only in upper case and lower
	 *                case, or in the spaces around the separators, is the same search base
	 * @param ldapUrl the LDAP URL of the referral, for example the server URL of another fake LDAP directory with a DN
	 */
	public void answerEachSearchWithReferral(String baseDn, String ldapUrl) {
		searchReferrals.put(normalized(baseDn), Objects.requireNonNull(ldapUrl, "ldapUrl"));
	}

	/**
	 * From now on, the server gives no answer to a search whose search base is the DN: it records the search and holds
	 * it until {@link #close}, so the client waits until its own timeout. A search of another search base, and each
	 * bind, gets its normal answer.
	 *
	 * @param baseDn the search base, for example {@value #GROUPS_DN}; a DN that differs only in upper case and lower
	 *               case, or in the spaces around the separators, is the same search base
	 */
	public void neverAnswerEachSearchOf(String baseDn) {
		silentSearchBases.add(normalized(baseDn));
	}

	/**
	 * From now on, the server records a search whose search base is the DN and holds it until {@link #releaseSearches}.
	 * Then the search gets its normal answer.
	 *
	 * @param baseDn the search base, in the forms of {@link #neverAnswerEachSearchOf}
	 */
	public void holdEachSearchOf(String baseDn) {
		heldSearchBases.put(normalized(baseDn), new CountDownLatch(1));
	}

	/** Answers each search that {@link #holdEachSearchOf} holds, and holds no search after it. */
	public void releaseSearches() {
		heldSearchBases.values().forEach(CountDownLatch::countDown);
		heldSearchBases.clear();
	}

	/** @return each simple bind that the server got, in the order of their answers */
	public List<Bind> binds() {
		return List.copyOf(binds);
	}

	/** @return each search that the server got, also a search that it refused, in the order of the requests */
	public List<Search> searches() {
		return List.copyOf(searches);
	}

	/**
	 * @return the number of requests that the server got from a client since the start or since
	 *         {@link #forgetRequests}: each bind, search, compare, add, change, delete, rename and extended request
	 */
	public int requestCount() {
		return requests.get();
	}

	/** Forgets each recorded bind, each recorded search and the count of the requests. */
	public void forgetRequests() {
		binds.clear();
		searches.clear();
		requests.set(0);
	}

	/**
	 * Adds an LDAP account below {@value #PEOPLE_DN}, with the username as the value of {@code cn}.
	 *
	 * @param uid      the value of the attribute {@code uid}, the username of the LDAP account
	 * @param mail     the value of the attribute {@code mail}, or {@code null} for an LDAP account without it
	 * @param password the password of the LDAP account, from a generator of the test
	 * @return the DN of the LDAP account
	 */
	public String addAccount(String uid, String mail, String password) {
		return addAccount(uid, uid, mail, password);
	}

	/**
	 * Adds an LDAP account below {@value #PEOPLE_DN}. Its DN is {@code cn=<cn>,} and the DN of that entry, so 2 LDAP
	 * accounts with the same {@code uid} and another {@code cn} are 2 LDAP accounts.
	 *
	 * @param uid      the value of the attribute {@code uid}, the username of the LDAP account
	 * @param cn       the value of the attribute {@code cn}, also of the {@code sn}
	 * @param mail     the value of the attribute {@code mail}, or {@code null} for an LDAP account without it
	 * @param password the password of the LDAP account, from a generator of the test
	 * @return the DN of the LDAP account
	 */
	public String addAccount(String uid, String cn, String mail, String password) {
		return addAccountBelow(PEOPLE_DN, uid, cn, mail, password);
	}

	/**
	 * Adds an LDAP account below another entry of the directory, for example an organizational unit of
	 * {@link #addOrganizationalUnit}. Its DN is {@code cn=<cn>,} and the DN of that entry.
	 *
	 * @param parentDn the DN of the entry above the LDAP account
	 * @param uid      the value of the attribute {@code uid}, the username of the LDAP account
	 * @param cn       the value of the attribute {@code cn}, also of the {@code sn}
	 * @param mail     the value of the attribute {@code mail}, or {@code null} for an LDAP account without it
	 * @param password the password of the LDAP account, from a generator of the test
	 * @return the DN of the LDAP account
	 */
	public String addAccountBelow(String parentDn, String uid, String cn, String mail, String password) {
		Objects.requireNonNull(password, "password");
		try {
			DN dn = new DN(new RDN("cn", cn), new DN(parentDn));
			Entry account = new Entry(dn);
			account.addAttribute("objectClass", "top", "person", "organizationalPerson", "inetOrgPerson");
			account.addAttribute("cn", cn);
			account.addAttribute("sn", cn);
			account.addAttribute("uid", uid);
			if (mail != null) {
				account.addAttribute("mail", mail);
			}
			account.addAttribute("userPassword", password);
			server.add(account);
			return dn.toString();
		}
		catch (LDAPException ex) {
			throw new IllegalStateException("The fake LDAP directory did not add the LDAP account.", ex);
		}
	}

	/**
	 * Adds a group below {@value #GROUPS_DN}: an entry of the object class {@code groupOfNames} with the DN of each
	 * LDAP account in the attribute {@code member}.
	 *
	 * @param cn        the value of the attribute {@code cn}, the first part of the DN of the group
	 * @param memberDns the DN of each LDAP account of the group, at least 1, as {@link #addAccount} gives it
	 * @return the DN of the group
	 */
	public String addGroup(String cn, String... memberDns) {
		if (memberDns.length == 0) {
			throw new IllegalArgumentException("A group of the object class groupOfNames has 1 member or more.");
		}
		try {
			DN dn = new DN(new RDN("cn", cn), new DN(GROUPS_DN));
			server.add(new Entry(dn, new Attribute("objectClass", "top", "groupOfNames"), new Attribute("cn", cn),
					new Attribute("member", memberDns)));
			return dn.toString();
		}
		catch (LDAPException ex) {
			throw new IllegalStateException("The fake LDAP directory did not add the group.", ex);
		}
	}

	/**
	 * Adds an organizational unit below another entry of the directory.
	 *
	 * @param parentDn the DN of the entry above the organizational unit, for example {@value #BASE_DN}
	 * @param ou       the value of the attribute {@code ou}, also a value with a character that a composite name of
	 *                 JNDI reads as a separator, for example {@code R/D}
	 * @return the DN of the organizational unit
	 */
	public String addOrganizationalUnit(String parentDn, String ou) {
		try {
			DN dn = new DN(new RDN("ou", ou), new DN(parentDn));
			server.add(new Entry(dn, new Attribute("objectClass", "top", "organizationalUnit"), new Attribute("ou", ou)));
			return dn.toString();
		}
		catch (LDAPException ex) {
			throw new IllegalStateException("The fake LDAP directory did not add the organizational unit.", ex);
		}
	}

	/**
	 * From now on, each search whose base is the parent DN or an entry above it gets a search result reference to the
	 * LDAP URL, before the entries that it finds. The server sends the reference also when the request has the control
	 * that asks for no referral, as Microsoft Active Directory sends references in a search from the root of a domain.
	 * A client that follows no referral gets the entries and no request goes to the LDAP URL.
	 *
	 * @param parentDn the DN of the part of the directory that the reference stands for
	 * @param ldapUrl  the LDAP URL of the reference, for example the server URL of another fake LDAP directory with a
	 *                 DN
	 */
	public void addReferral(String parentDn, String ldapUrl) {
		try {
			referrals.add(new Referral(new DN(parentDn), ldapUrl));
		}
		catch (LDAPException ex) {
			throw new IllegalStateException("The fake LDAP directory did not add the referral.", ex);
		}
	}

	/**
	 * Gives an LDAP account another DN, as a move in the LDAP directory does: the new {@code cn} is the first part of
	 * the DN, and the LDAP account keeps its {@code uid}, its {@code mail} and its password.
	 *
	 * @param dn    the DN of the LDAP account
	 * @param newCn the new value of {@code cn}
	 * @return the new DN of the LDAP account
	 */
	public String renameAccount(String dn, String newCn) {
		try {
			RDN newRdn = new RDN("cn", newCn);
			server.modifyDN(dn, newRdn.toString(), true);
			return new DN(newRdn, new DN(dn).getParent()).toString();
		}
		catch (LDAPException ex) {
			throw new IllegalStateException("The fake LDAP directory did not give the LDAP account another DN.", ex);
		}
	}

	/**
	 * @param dn a DN
	 * @return the DN in its normalized form, so that a test compares 2 DNs without regard to case and spaces; the text
	 *         itself when it is not a valid DN
	 */
	public static String normalizedDn(String dn) {
		return normalized(dn);
	}

	/**
	 * Releases each search that {@link #neverAnswerEachSearchOf} or {@link #holdEachSearchOf} holds, then stops the
	 * server and closes each connection to it.
	 */
	@Override
	public void close() {
		stopped.countDown();
		releaseSearches();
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

	/**
	 * A reference that each search at or above its parent DN gets.
	 *
	 * @param parent  the DN of the part of the directory that the reference stands for
	 * @param ldapUrl the LDAP URL of the reference
	 */
	private record Referral(DN parent, String ldapUrl) {

	}

	/**
	 * 1 search at the server.
	 *
	 * @param base the search base in its normalized form
	 */
	public record Search(String base) {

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
	 * Counts each request of a client and records each search and each simple bind: a bind that gets the fixed answer
	 * of {@link #answerEachBindWith} at its request, and each other bind at its result. A search of a search base with
	 * a fixed answer of {@link #answerEachSearchWith} or {@link #answerEachSearchWithReferral} gets that answer after
	 * it is recorded, and a search of a search base of {@link #neverAnswerEachSearchOf} gets no answer until
	 * {@link #close}.
	 */
	private final class RequestRecorder extends InMemoryOperationInterceptor {

		@Override
		public void processSearchRequest(InMemoryInterceptedSearchRequest request) throws LDAPException {
			requests.incrementAndGet();
			searches.add(new Search(normalized(request.getRequest().getBaseDN())));
			String searchBase = normalized(request.getRequest().getBaseDN());
			if (silentSearchBases.contains(searchBase)) {
				holdUntilTheServerStops();
			}
			CountDownLatch held = heldSearchBases.get(searchBase);
			if (held != null) {
				holdUntilTheRelease(held);
			}
			ResultCode answer = searchAnswers.get(searchBase);
			if (answer != null) {
				throw new LDAPException(answer);
			}
			String referralUrl = searchReferrals.get(searchBase);
			if (referralUrl != null) {
				throw new LDAPException(ResultCode.REFERRAL, "The search base is at another server.", null,
						new String[] { referralUrl });
			}
			DN base = new DN(request.getRequest().getBaseDN());
			for (Referral referral : referrals) {
				if (base.isAncestorOf(referral.parent(), true)) {
					request.sendSearchReference(new SearchResultReference(new String[] { referral.ldapUrl() },
							new Control[0]));
				}
			}
		}

		/**
		 * Holds the search until {@link #close}. The client has stopped its wait by then, so the search ends with
		 * "unavailable" and never with an answer of the directory.
		 */
		private void holdUntilTheServerStops() throws LDAPException {
			try {
				stopped.await();
			}
			catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
			}
			throw new LDAPException(ResultCode.UNAVAILABLE);
		}

		private void holdUntilTheRelease(CountDownLatch held) throws LDAPException {
			try {
				held.await();
			}
			catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
				throw new LDAPException(ResultCode.UNAVAILABLE);
			}
		}

		@Override
		public void processSASLBindRequest(InMemoryInterceptedSASLBindRequest request) {
			requests.incrementAndGet();
		}

		@Override
		public void processCompareRequest(InMemoryInterceptedCompareRequest request) {
			requests.incrementAndGet();
		}

		@Override
		public void processAddRequest(InMemoryInterceptedAddRequest request) {
			requests.incrementAndGet();
		}

		@Override
		public void processModifyRequest(InMemoryInterceptedModifyRequest request) {
			requests.incrementAndGet();
		}

		@Override
		public void processModifyDNRequest(InMemoryInterceptedModifyDNRequest request) {
			requests.incrementAndGet();
		}

		@Override
		public void processDeleteRequest(InMemoryInterceptedDeleteRequest request) {
			requests.incrementAndGet();
		}

		@Override
		public void processExtendedRequest(InMemoryInterceptedExtendedRequest request) {
			requests.incrementAndGet();
		}

		@Override
		public void processSimpleBindRequest(InMemoryInterceptedSimpleBindRequest request) throws LDAPException {
			requests.incrementAndGet();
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
