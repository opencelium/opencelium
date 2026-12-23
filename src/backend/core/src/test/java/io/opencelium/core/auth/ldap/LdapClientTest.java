package io.opencelium.core.auth.ldap;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import com.unboundid.ldap.sdk.ResultCode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import io.opencelium.core.testsupport.fake.FakeLdapDirectory;
import io.opencelium.core.testsupport.fake.FakeLdapDirectory.Bind;
import io.opencelium.core.testsupport.fake.FakeLdapDirectory.Search;
import io.opencelium.core.testsupport.fake.SilentLdapServer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

/**
 * The LDAP client binds with a DN and a password at the server URLs in their order, against real LDAP servers on
 * 127.0.0.1: the in-memory LDAP directory of the tests and a server that never answers. A server that accepts the bind
 * gives {@link BindResult.Bound}, and a server that answers with each other result code gives
 * {@link BindResult.Refused}; in the 2 cases the next server URL gets no bind. Only no LDAP answer moves the bind to
 * the next server URL: no connection, a TLS handshake that fails or never ends, or no answer within the timeout. Thus
 * an {@code ldaps} server whose certificate the JVM does not trust gets no bind. When no server URL answers, the result
 * is {@link BindResult.NoServer}, after about the timeout for a server that never answers. An empty password is not
 * a password: a bind with it would be an unauthenticated bind, which many LDAP servers accept, so the client refuses it
 * and sends nothing.
 * <p>
 * A search for the LDAP account of a username binds with the bind DN and the bind password, and searches below the
 * search base with the user search filter. It gives the LDAP account with its DN, its username and its email when
 * exactly 1 LDAP account matches, without an email when the LDAP account has none, and {@link SearchResult.NoAccount}
 * for 0 or more than 1. The username is a value in the filter and never a part of the filter: a username with the
 * special characters of an LDAP filter finds only the LDAP account with exactly that username. An LDAP configuration
 * that does not fit the LDAP directory gives {@link SearchResult.Refused}: a refused bind of the bind DN, without a
 * search, and an error result of the search, for example for a search base that does not exist or that the server does
 * not accept as a DN, and a referral as the answer to the search. The next server URL then gets no request, and the
 * client follows no referral. References that come with the results of a successful search change nothing: the client
 * keeps the results that it read. A search base that is not a DN also gives {@link SearchResult.Refused}, without a
 * request, and so does a search base with a bad escape or a bad hex value, for which the JDK gives another type of
 * error than for the other forms. No server URL that answers gives {@link SearchResult.NoServer}.
 * <p>
 * A bind and a search with a total wait end at about the end of that wait, for all server URLs together. The wait at a
 * server that never answers ends at the timeout or at the end of the total wait, whichever comes first, and a server
 * URL after the end of the total wait gets no request: the result is {@link BindResult.NoServer} or
 * {@link SearchResult.NoServer}. A total wait that leaves time after a server that never answers lets the next server
 * URL answer.
 * <p>
 * A group search binds with the bind DN and the bind password, and searches below the group search base with the
 * group search filter. It gives the DN of each group whose filter finds the DN of the LDAP account, and no group when
 * none does. The DN of the LDAP account is a value in the filter and never a part of the filter: a DN with the special
 * characters of an LDAP filter finds exactly the groups of that LDAP account. A refused bind of the bind DN, an
 * error result of the search and a search that the server ends at its size limit give
 * {@link GroupSearchResult.Refused}. No server URL that answers gives {@link GroupSearchResult.NoServer}, also at the
 * end of the total wait, which limits the group search as it limits the other requests of a login. A server that never
 * answers moves the group search to the next server URL.
 */
class LdapClientTest {

	private static final String BIND_DN = "cn=reader," + FakeLdapDirectory.BASE_DN;

	/** The timeout of the cases, the shortest that an LDAP configuration can have. */
	private static final Duration TIMEOUT = Duration.ofSeconds(1);

	/** The longest time of a bind with 1 server that never answers: the timeout and a margin for a slow machine. */
	private static final Duration ONE_TIMEOUT_AND_A_MARGIN = TIMEOUT.plusSeconds(2);

	/** How much shorter than the timeout the wait at a server that never answers can be, for the clock of the test. */
	private static final Duration TOLERANCE = Duration.ofMillis(200);

	/**
	 * How much longer than the total wait a call with a total wait can take, for a slow machine. In the 2 cases where
	 * the total wait ends at the first server URL, a call without the total wait adds about this margin, so the time
	 * limit does not separate the two: the result {@code NoServer} and the count of the requests at the second server
	 * URL do.
	 */
	private static final Duration TOTAL_WAIT_MARGIN = Duration.ofSeconds(1);

	private static final byte[] LOOPBACK = { 127, 0, 0, 1 };

	/** The search of the LDAP configuration of the cases: the username in {@code uid}, the email in {@code mail}. */
	private static final AccountSearch SEARCH = new AccountSearch(FakeLdapDirectory.PEOPLE_DN, "(uid={0})", "uid",
			"mail");

	/** The group search of the LDAP configuration of the cases: each group with the LDAP account as a member. */
	private static final GroupSearch GROUP_SEARCH = new GroupSearch(FakeLdapDirectory.GROUPS_DN, "(member={0})");

	/** The total wait of a group search of the cases that do not test the total wait: far above each wait of a case. */
	private static final Duration LONG_TOTAL_WAIT = Duration.ofSeconds(30);

	private final String bindPassword = UUID.randomUUID().toString();

	private final LdapClient client = new LdapClient(Thread.ofVirtual().name("ldap-guard-", 0).factory());

	private final List<AutoCloseable> servers = new ArrayList<>();

	@AfterEach
	void stopTheServers() throws Exception {
		for (AutoCloseable server : servers) {
			server.close();
		}
	}

	@Test
	void bindGivesBoundWhenTheBindDnAndThePasswordAreCorrect() {
		FakeLdapDirectory directory = directory();

		BindResult result = bind(List.of(directory.url()), BIND_DN, bindPassword);

		assertThat(result).isInstanceOf(BindResult.Bound.class);
		assertThat(directory.binds()).containsExactly(Bind.of(BIND_DN, true));
	}

	@Test
	void bindGivesRefusedWhenThePasswordIsWrong() {
		FakeLdapDirectory directory = directory();

		BindResult result = bind(List.of(directory.url()), BIND_DN, UUID.randomUUID().toString());

		assertThat(result).isInstanceOf(BindResult.Refused.class);
		assertThat(directory.binds()).containsExactly(Bind.of(BIND_DN, false));
	}

	@Test
	void bindGivesRefusedWhenTheBindDnIsUnknown() {
		FakeLdapDirectory directory = directory();
		String unknownDn = "cn=" + UUID.randomUUID() + "," + FakeLdapDirectory.BASE_DN;

		BindResult result = bind(List.of(directory.url()), unknownDn, bindPassword);

		assertThat(result).isInstanceOf(BindResult.Refused.class);
		assertThat(directory.binds()).containsExactly(Bind.of(unknownDn, false));
	}

	@Test
	void bindGivesNoServerWithinAboutTheTimeoutWhenTheServerNeverAnswers() {
		SilentLdapServer silent = silentServer();

		Timed<BindResult> bind = assertTimeoutPreemptively(ONE_TIMEOUT_AND_A_MARGIN,
				() -> timedBind(List.of(silent.ldapUrl())));

		assertThat(bind.result()).isInstanceOf(BindResult.NoServer.class);
		assertThat(bind.waited()).as("the wait at the server that never answers")
			.isGreaterThanOrEqualTo(TIMEOUT.minus(TOLERANCE));
		assertThat(silent.connections()).as("the connections to the server that never answers").isPositive();
	}

	@Test
	void bindGivesNoServerWithinAboutTheTimeoutWhenTheTlsHandshakeOfLdapsNeverEnds() {
		SilentLdapServer silent = silentServer();

		Timed<BindResult> bind = assertTimeoutPreemptively(ONE_TIMEOUT_AND_A_MARGIN,
				() -> timedBind(List.of(silent.ldapsUrl())));

		assertThat(bind.result()).isInstanceOf(BindResult.NoServer.class);
		assertThat(bind.waited()).as("the wait at the server that never answers")
			.isGreaterThanOrEqualTo(TIMEOUT.minus(TOLERANCE));
		assertThat(silent.connections()).as("the connections to the server that never answers").isPositive();
	}

	@Test
	void bindGivesNoServerAndSendsNoBindWhenTheJvmDoesNotTrustTheCertificateOfTheLdapsServer() {
		FakeLdapDirectory untrusted = FakeLdapDirectory.withLdaps(BIND_DN, bindPassword);
		servers.add(untrusted);

		BindResult result = assertTimeoutPreemptively(ONE_TIMEOUT_AND_A_MARGIN,
				() -> bind(List.of(untrusted.url()), BIND_DN, bindPassword));

		assertThat(result).isInstanceOf(BindResult.NoServer.class);
		assertThat(untrusted.binds()).as("the binds at the server with the untrusted certificate").isEmpty();
	}

	@Test
	void bindGivesNoServerWhenNothingListensAtThePortOfTheServerUrl() {
		BindResult result = assertTimeoutPreemptively(ONE_TIMEOUT_AND_A_MARGIN,
				() -> bind(List.of("ldap://127.0.0.1:" + closedPort()), BIND_DN, bindPassword));

		assertThat(result).isInstanceOf(BindResult.NoServer.class);
	}

	@Test
	void bindGivesBoundAtTheSecondServerWhenTheFirstServerNeverAnswers() {
		SilentLdapServer silent = silentServer();
		FakeLdapDirectory directory = directory();

		BindResult result = assertTimeoutPreemptively(ONE_TIMEOUT_AND_A_MARGIN,
				() -> bind(List.of(silent.ldapUrl(), directory.url()), BIND_DN, bindPassword));

		assertThat(result).isInstanceOf(BindResult.Bound.class);
		assertThat(directory.binds()).containsExactly(Bind.of(BIND_DN, true));
	}

	@Test
	void bindGivesRefusedAndSendsNoBindToTheSecondServerWhenTheFirstServerRefusesTheBind() {
		FakeLdapDirectory first = directory();
		FakeLdapDirectory second = directory();

		BindResult result = bind(List.of(first.url(), second.url()), BIND_DN, UUID.randomUUID().toString());

		assertThat(result).isInstanceOf(BindResult.Refused.class);
		assertThat(first.binds()).containsExactly(Bind.of(BIND_DN, false));
		assertThat(second.binds()).as("the binds at the second server").isEmpty();
	}

	@Test
	void bindGivesRefusedAndSendsNoBindToTheSecondServerWhenTheFirstServerAnswersWithAnotherResultCode() {
		FakeLdapDirectory first = directory();
		FakeLdapDirectory second = directory();
		first.answerEachBindWith(ResultCode.UNWILLING_TO_PERFORM);

		BindResult result = bind(List.of(first.url(), second.url()), BIND_DN, bindPassword);

		assertThat(result).isInstanceOf(BindResult.Refused.class);
		assertThat(first.binds()).containsExactly(Bind.of(BIND_DN, false));
		assertThat(second.binds()).as("the binds at the second server").isEmpty();
	}

	@Test
	void bindSendsTheBindOnlyToTheFirstServerWhenTheFirstServerAcceptsIt() {
		FakeLdapDirectory first = directory();
		FakeLdapDirectory second = directory();

		BindResult result = bind(List.of(first.url(), second.url()), BIND_DN, bindPassword);

		assertThat(result).isInstanceOf(BindResult.Bound.class);
		assertThat(first.binds()).containsExactly(Bind.of(BIND_DN, true));
		assertThat(second.binds()).as("the binds at the second server").isEmpty();
	}

	@Test
	void bindGivesNoServerAndStartsNoFurtherRequestWhenTheCallingThreadIsInterrupted() {
		SilentLdapServer silent = silentServer();
		FakeLdapDirectory directory = directory();
		AtomicInteger requests = new AtomicInteger();
		ThreadFactory virtualThreads = Thread.ofVirtual().factory();
		LdapClient countingClient = new LdapClient(request -> {
			requests.incrementAndGet();
			return virtualThreads.newThread(request);
		});

		BindResult result;
		boolean interruptedAfterTheBind;
		Thread.currentThread().interrupt();
		try {
			result = countingClient.bind(List.of(silent.ldapUrl(), directory.url()), TIMEOUT, BIND_DN,
					bindPassword.getBytes(StandardCharsets.UTF_8));
		}
		finally {
			// Clears the flag, so that the next case runs on a thread without an interrupt.
			interruptedAfterTheBind = Thread.interrupted();
		}

		assertThat(result).isInstanceOf(BindResult.NoServer.class);
		assertThat(requests).as("the requests that the client started").hasValue(1);
		assertThat(interruptedAfterTheBind).as("the interrupt flag after the bind").isTrue();
		assertThat(directory.binds()).as("the binds at the second server").isEmpty();
	}

	@Test
	void bindGivesRefusedAndSendsNoRequestWhenThePasswordIsEmpty() {
		FakeLdapDirectory directory = directory();
		String dn = directory.addAccount("jdoe", "jdoe@example.com", newPassword());

		BindResult result = client.bind(List.of(directory.url()), TIMEOUT, dn, new byte[0]);

		assertThat(result).isInstanceOf(BindResult.Refused.class);
		assertThat(directory.binds()).as("the binds at the LDAP directory").isEmpty();
		assertThat(directory.requestCount()).as("the requests at the LDAP directory").isZero();
	}

	@Test
	void searchGivesTheLdapAccountWithItsDnUsernameAndEmailWhenOneLdapAccountHasTheUsername() {
		FakeLdapDirectory directory = directory();
		String dn = directory.addAccount("jdoe", "jdoe@example.com", newPassword());
		directory.addAccount("asmith", "asmith@example.com", newPassword());

		SearchResult result = search(List.of(directory.url()), bindPassword, "jdoe");

		LdapAccount account = foundAccount(result);
		assertThat(FakeLdapDirectory.normalizedDn(account.dn())).as("the DN of the LDAP account")
			.isEqualTo(FakeLdapDirectory.normalizedDn(dn));
		assertThat(account.username()).isEqualTo("jdoe");
		assertThat(account.email()).isEqualTo("jdoe@example.com");
		assertThat(directory.binds()).as("the binds at the LDAP directory").containsExactly(Bind.of(BIND_DN, true));
		assertThat(directory.searches()).as("the searches at the LDAP directory")
			.extracting(Search::base)
			.containsExactly(FakeLdapDirectory.normalizedDn(FakeLdapDirectory.PEOPLE_DN));
	}

	@Test
	void searchGivesTheLdapAccountWithoutAnEmailWhenTheLdapAccountHasNoEmailAttribute() {
		FakeLdapDirectory directory = directory();
		String dn = directory.addAccount("jdoe", null, newPassword());

		SearchResult result = search(List.of(directory.url()), bindPassword, "jdoe");

		LdapAccount account = foundAccount(result);
		assertThat(FakeLdapDirectory.normalizedDn(account.dn())).as("the DN of the LDAP account")
			.isEqualTo(FakeLdapDirectory.normalizedDn(dn));
		assertThat(account.username()).isEqualTo("jdoe");
		assertThat(account.email()).as("the email of the LDAP account").isNull();
	}

	@Test
	void searchGivesNoAccountWhenNoLdapAccountHasTheUsername() {
		FakeLdapDirectory directory = directory();
		directory.addAccount("asmith", "asmith@example.com", newPassword());

		SearchResult result = search(List.of(directory.url()), bindPassword, "jdoe");

		assertThat(result).isInstanceOf(SearchResult.NoAccount.class);
		assertThat(directory.binds()).as("the binds at the LDAP directory").containsExactly(Bind.of(BIND_DN, true));
	}

	@Test
	void searchGivesNoAccountWhenTwoLdapAccountsHaveTheUsername() {
		FakeLdapDirectory directory = directory();
		directory.addAccount("jdoe", "jdoe", "jdoe@example.com", newPassword());
		directory.addAccount("jdoe", "jdoe-2", "jdoe2@example.com", newPassword());

		SearchResult result = search(List.of(directory.url()), bindPassword, "jdoe");

		assertThat(result).isInstanceOf(SearchResult.NoAccount.class);
		assertThat(directory.binds()).as("the binds at the LDAP directory").containsExactly(Bind.of(BIND_DN, true));
	}

	@Test
	void searchGivesRefusedAndSendsNoSearchWhenTheBindPasswordIsWrong() {
		FakeLdapDirectory directory = directory();
		directory.addAccount("jdoe", "jdoe@example.com", newPassword());

		SearchResult result = search(List.of(directory.url()), newPassword(), "jdoe");

		assertThat(result).isInstanceOf(SearchResult.Refused.class);
		assertThat(directory.binds()).as("the binds at the LDAP directory").containsExactly(Bind.of(BIND_DN, false));
		assertThat(directory.searches()).as("the searches at the LDAP directory").isEmpty();
	}

	@Test
	void searchGivesRefusedWhenTheSearchBaseDoesNotExist() {
		FakeLdapDirectory directory = directory();
		directory.addAccount("jdoe", "jdoe@example.com", newPassword());
		AccountSearch noSuchBase = new AccountSearch("ou=nowhere," + FakeLdapDirectory.BASE_DN, "(uid={0})", "uid",
				"mail");

		SearchResult result = client.search(List.of(directory.url()), TIMEOUT, BIND_DN,
				bindPassword.getBytes(StandardCharsets.UTF_8), noSuchBase, "jdoe");

		assertThat(result).isInstanceOf(SearchResult.Refused.class);
		assertThat(directory.binds()).as("the binds at the LDAP directory").containsExactly(Bind.of(BIND_DN, true));
		assertThat(directory.searches()).as("the searches at the LDAP directory").isNotEmpty();
	}

	/**
	 * For the 2 result codes "invalid DN syntax" and "naming violation", the JDK puts the search base before the result
	 * code in its error, unlike for each other result code.
	 */
	@Test
	void searchGivesRefusedAndSendsNoRequestToTheSecondServerWhenTheServerDoesNotAcceptTheSearchBaseAsADn() {
		for (ResultCode code : List.of(ResultCode.INVALID_DN_SYNTAX, ResultCode.NAMING_VIOLATION)) {
			FakeLdapDirectory first = directory();
			FakeLdapDirectory second = directory();
			first.answerEachSearchWith(FakeLdapDirectory.PEOPLE_DN, code);
			second.addAccount("jdoe", "jdoe@example.com", newPassword());

			SearchResult result = search(List.of(first.url(), second.url()), bindPassword, "jdoe");

			assertThat(result).as("the result for %s", code).isInstanceOf(SearchResult.Refused.class);
			assertThat(second.requestCount()).as("the requests at the second server for %s", code).isZero();
		}
	}

	@Test
	void searchGivesRefusedAndFollowsNoReferralWhenTheServerAnswersTheSearchWithAReferral() {
		FakeLdapDirectory first = directory();
		FakeLdapDirectory second = directory();
		FakeLdapDirectory elsewhere = directory();
		second.addAccount("jdoe", "jdoe@example.com", newPassword());
		elsewhere.addAccount("jdoe", "jdoe@example.com", newPassword());
		first.answerEachSearchWithReferral(FakeLdapDirectory.PEOPLE_DN,
				elsewhere.url() + "/" + FakeLdapDirectory.PEOPLE_DN);

		SearchResult result = search(List.of(first.url(), second.url()), bindPassword, "jdoe");

		assertThat(result).isInstanceOf(SearchResult.Refused.class);
		assertThat(second.requestCount()).as("the requests at the second server").isZero();
		assertThat(elsewhere.requestCount()).as("the requests at the server of the referral").isZero();
	}

	@Test
	void searchGivesNoServerWhenTheServerNeverAnswers() {
		SilentLdapServer silent = silentServer();

		SearchResult result = assertTimeoutPreemptively(ONE_TIMEOUT_AND_A_MARGIN,
				() -> search(List.of(silent.ldapUrl()), bindPassword, "jdoe"));

		assertThat(result).isInstanceOf(SearchResult.NoServer.class);
		assertThat(silent.connections()).as("the connections to the server that never answers").isPositive();
	}

	@Test
	void searchGivesNoServerWhenNothingListensAtThePortOfTheServerUrl() {
		SearchResult result = assertTimeoutPreemptively(ONE_TIMEOUT_AND_A_MARGIN,
				() -> search(List.of("ldap://127.0.0.1:" + closedPort()), bindPassword, "jdoe"));

		assertThat(result).isInstanceOf(SearchResult.NoServer.class);
	}

	@Test
	void searchGivesTheLdapAccountAtTheSecondServerWhenTheFirstServerNeverAnswers() {
		SilentLdapServer silent = silentServer();
		FakeLdapDirectory directory = directory();
		String dn = directory.addAccount("jdoe", "jdoe@example.com", newPassword());

		SearchResult result = assertTimeoutPreemptively(ONE_TIMEOUT_AND_A_MARGIN,
				() -> search(List.of(silent.ldapUrl(), directory.url()), bindPassword, "jdoe"));

		assertThat(FakeLdapDirectory.normalizedDn(foundAccount(result).dn())).as("the DN of the LDAP account")
			.isEqualTo(FakeLdapDirectory.normalizedDn(dn));
	}

	@Test
	void searchGivesNoAccountWhenTheUsernameHasAWildcardThatMatchesAnotherLdapAccount() {
		FakeLdapDirectory directory = directory();
		directory.addAccount("jdoe", "jdoe@example.com", newPassword());

		SearchResult result = search(List.of(directory.url()), bindPassword, "jd*");

		assertThat(result).isInstanceOf(SearchResult.NoAccount.class);
	}

	@Test
	void searchFindsExactlyTheLdapAccountOfTheUsernameWhenTheUsernameHasLdapFilterCharacters() {
		FakeLdapDirectory directory = directory();
		String username = "a*(b)\\c";
		String dn = directory.addAccount(username, "special", "special@example.com", newPassword());
		directory.addAccount("ab", "ab@example.com", newPassword());
		directory.addAccount("a-(b)-c", "a-b-c", "abc@example.com", newPassword());

		SearchResult result = search(List.of(directory.url()), bindPassword, username);

		LdapAccount account = foundAccount(result);
		assertThat(FakeLdapDirectory.normalizedDn(account.dn())).as("the DN of the LDAP account")
			.isEqualTo(FakeLdapDirectory.normalizedDn(dn));
		assertThat(account.username()).isEqualTo(username);
	}

	@Test
	void searchFindsTheLdapAccountWhenTheSearchBaseHasASlash() {
		FakeLdapDirectory directory = directory();
		String unit = directory.addOrganizationalUnit(FakeLdapDirectory.BASE_DN, "R/D");
		String dn = directory.addAccountBelow(unit, "jdoe", "jdoe", "jdoe@example.com", newPassword());
		AccountSearch slashBase = new AccountSearch(unit, "(uid={0})", "uid", "mail");

		SearchResult result = client.search(List.of(directory.url()), TIMEOUT, BIND_DN,
				bindPassword.getBytes(StandardCharsets.UTF_8), slashBase, "jdoe");

		LdapAccount account = foundAccount(result);
		assertThat(FakeLdapDirectory.normalizedDn(account.dn())).as("the DN of the LDAP account")
			.isEqualTo(FakeLdapDirectory.normalizedDn(dn));
		assertThat(account.username()).isEqualTo("jdoe");
	}

	@Test
	void searchGivesRefusedAndSendsNoRequestToTheSecondServerWhenTheUserSearchFilterIsNotAFilter() {
		FakeLdapDirectory first = directory();
		FakeLdapDirectory second = directory();
		first.addAccount("jdoe", "jdoe@example.com", newPassword());
		second.addAccount("jdoe", "jdoe@example.com", newPassword());
		AccountSearch brokenFilter = new AccountSearch(FakeLdapDirectory.PEOPLE_DN, "(uid={0}", "uid", "mail");

		SearchResult result = client.search(List.of(first.url(), second.url()), TIMEOUT, BIND_DN,
				bindPassword.getBytes(StandardCharsets.UTF_8), brokenFilter, "jdoe");

		assertThat(result).isInstanceOf(SearchResult.Refused.class);
		assertThat(second.requestCount()).as("the requests at the second server").isZero();
	}

	/**
	 * A search base in the form of an LDAP URL is not a DN. JNDI opens a URL name at the host of the URL, with the bind
	 * DN and the bind password of the request, so such a base would send the bind password to a server that is not a
	 * server URL of the LDAP configuration.
	 */
	@Test
	void searchGivesRefusedAndSendsNoRequestToTheServerOfTheBaseWhenTheSearchBaseIsAnLdapUrl() {
		FakeLdapDirectory directory = directory();
		FakeLdapDirectory other = directory();
		directory.addAccount("jdoe", "jdoe@example.com", newPassword());
		other.addAccount("jdoe", "jdoe@example.com", newPassword());
		AccountSearch urlBase = new AccountSearch(other.url() + "/" + FakeLdapDirectory.PEOPLE_DN, "(uid={0})", "uid",
				"mail");

		SearchResult result = client.search(List.of(directory.url()), TIMEOUT, BIND_DN,
				bindPassword.getBytes(StandardCharsets.UTF_8), urlBase, "jdoe");

		assertThat(result).isInstanceOf(SearchResult.Refused.class);
		assertThat(directory.requestCount()).as("the requests at the server URL").isZero();
		assertThat(other.requestCount()).as("the requests at the server of the base").isZero();
	}

	/**
	 * A backslash before 2 characters that are not hex digits, a backslash before 1 hex digit, and a {@code #} before a
	 * value that is not hex: the JDK refuses these forms of a DN with {@link IllegalArgumentException} and not with
	 * {@link javax.naming.InvalidNameException}.
	 */
	@Test
	void searchGivesRefusedAndSendsNoRequestWhenTheSearchBaseHasABadEscapeOrABadHexValue() {
		FakeLdapDirectory directory = directory();
		directory.addAccount("jdoe", "jdoe@example.com", newPassword());

		for (String base : new String[] { "ou=pe\\zz," + FakeLdapDirectory.BASE_DN,
				"ou=pe\\2," + FakeLdapDirectory.BASE_DN, "ou=#zz," + FakeLdapDirectory.BASE_DN }) {
			AccountSearch badBase = new AccountSearch(base, "(uid={0})", "uid", "mail");

			SearchResult result = client.search(List.of(directory.url()), TIMEOUT, BIND_DN,
					bindPassword.getBytes(StandardCharsets.UTF_8), badBase, "jdoe");

			assertThat(result).as("the result with the search base %s", base).isInstanceOf(SearchResult.Refused.class);
		}
		assertThat(directory.requestCount()).as("the requests at the LDAP directory").isZero();
	}

	@Test
	void searchGivesNoAccountWhenTheLdapAccountHasNoUsernameAttribute() {
		FakeLdapDirectory directory = directory();
		directory.addAccount("jdoe", "jdoe@example.com", newPassword());
		AccountSearch otherUsernameAttribute = new AccountSearch(FakeLdapDirectory.PEOPLE_DN, "(uid={0})",
				"employeeNumber", "mail");

		SearchResult result = client.search(List.of(directory.url()), TIMEOUT, BIND_DN,
				bindPassword.getBytes(StandardCharsets.UTF_8), otherUsernameAttribute, "jdoe");

		assertThat(result).isInstanceOf(SearchResult.NoAccount.class);
	}

	@Test
	void searchGivesNoAccountWhenThreeLdapAccountsHaveTheUsername() {
		FakeLdapDirectory directory = directory();
		directory.addAccount("jdoe", "jdoe", "jdoe@example.com", newPassword());
		directory.addAccount("jdoe", "jdoe-2", "jdoe2@example.com", newPassword());
		directory.addAccount("jdoe", "jdoe-3", "jdoe3@example.com", newPassword());

		SearchResult result = search(List.of(directory.url()), bindPassword, "jdoe");

		assertThat(result).isInstanceOf(SearchResult.NoAccount.class);
	}

	@Test
	void searchGivesRefusedAndSendsNoRequestWhenTheBindPasswordIsEmpty() {
		FakeLdapDirectory directory = directory();
		directory.addAccount("jdoe", "jdoe@example.com", newPassword());

		SearchResult result = search(List.of(directory.url()), "", "jdoe");

		assertThat(result).isInstanceOf(SearchResult.Refused.class);
		assertThat(directory.requestCount()).as("the requests at the LDAP directory").isZero();
	}

	@Test
	void searchGivesTheLdapAccountThatItReadAndFollowsNoReferralWhenTheServerSendsAReferral() {
		FakeLdapDirectory directory = directory();
		FakeLdapDirectory elsewhere = directory();
		String dn = directory.addAccount("jdoe", "jdoe@example.com", newPassword());
		elsewhere.addAccount("jdoe", "jdoe", "jdoe-elsewhere@example.com", newPassword());
		directory.addReferral(FakeLdapDirectory.PEOPLE_DN, elsewhere.url() + "/" + FakeLdapDirectory.PEOPLE_DN);

		SearchResult result = search(List.of(directory.url()), bindPassword, "jdoe");

		LdapAccount account = foundAccount(result);
		assertThat(FakeLdapDirectory.normalizedDn(account.dn())).as("the DN of the LDAP account")
			.isEqualTo(FakeLdapDirectory.normalizedDn(dn));
		assertThat(account.email()).isEqualTo("jdoe@example.com");
		assertThat(elsewhere.requestCount()).as("the requests at the server of the referral").isZero();
	}

	/**
	 * 3 server URLs that never answer, each with a timeout of 2 seconds: without the total wait the bind waits 6
	 * seconds. The total wait ends during the wait at the second server, so the third server gets no request.
	 */
	@Test
	void bindGivesNoServerAtAboutTheTotalWaitAndSendsNoRequestToTheLastServerWhenNoServerAnswers() {
		SilentLdapServer first = silentServer();
		SilentLdapServer second = silentServer();
		SilentLdapServer third = silentServer();
		Duration timeout = Duration.ofSeconds(2);
		Duration totalWait = Duration.ofMillis(2500);

		Timed<BindResult> bind = assertTimeoutPreemptively(totalWait.plus(TOTAL_WAIT_MARGIN),
				() -> timed(() -> client.bind(List.of(first.ldapUrl(), second.ldapUrl(), third.ldapUrl()), timeout,
						totalWait, BIND_DN, bindPassword.getBytes(StandardCharsets.UTF_8))));

		assertThat(bind.result()).isInstanceOf(BindResult.NoServer.class);
		assertThat(bind.waited()).as("the wait of the bind").isGreaterThanOrEqualTo(totalWait.minus(TOLERANCE));
		assertThat(third.connections()).as("the connections to the server URL after the end of the total wait")
			.isZero();
	}

	@Test
	void bindGivesNoServerAndSendsNoBindToTheSecondServerWhenTheTotalWaitEndsAtTheFirstServer() {
		SilentLdapServer silent = silentServer();
		FakeLdapDirectory directory = directory();
		Duration totalWait = Duration.ofSeconds(1);

		BindResult result = assertTimeoutPreemptively(totalWait.plus(TOTAL_WAIT_MARGIN),
				() -> client.bind(List.of(silent.ldapUrl(), directory.url()), Duration.ofSeconds(2), totalWait,
						BIND_DN, bindPassword.getBytes(StandardCharsets.UTF_8)));

		assertThat(result).isInstanceOf(BindResult.NoServer.class);
		assertThat(directory.requestCount()).as("the requests at the second server").isZero();
	}

	@Test
	void bindGivesBoundAtTheSecondServerWhenTheTotalWaitLeavesTimeAfterTheFirstServer() {
		SilentLdapServer silent = silentServer();
		FakeLdapDirectory directory = directory();
		Duration totalWait = Duration.ofSeconds(3);

		BindResult result = assertTimeoutPreemptively(totalWait.plus(TOTAL_WAIT_MARGIN),
				() -> client.bind(List.of(silent.ldapUrl(), directory.url()), TIMEOUT, totalWait, BIND_DN,
						bindPassword.getBytes(StandardCharsets.UTF_8)));

		assertThat(result).isInstanceOf(BindResult.Bound.class);
		assertThat(directory.binds()).containsExactly(Bind.of(BIND_DN, true));
	}

	/** The timeout of 5 seconds alone would end the wait at the server that never answers much later. */
	@Test
	void searchGivesNoServerAtAboutTheTotalWaitWhenTheServerNeverAnswersAndTheTimeoutIsLonger() {
		SilentLdapServer silent = silentServer();
		Duration totalWait = Duration.ofSeconds(1);

		Timed<SearchResult> search = assertTimeoutPreemptively(totalWait.plus(TOTAL_WAIT_MARGIN),
				() -> timed(() -> client.search(List.of(silent.ldapUrl()), Duration.ofSeconds(5), totalWait, BIND_DN,
						bindPassword.getBytes(StandardCharsets.UTF_8), SEARCH, "jdoe")));

		assertThat(search.result()).isInstanceOf(SearchResult.NoServer.class);
		assertThat(search.waited()).as("the wait of the search").isGreaterThanOrEqualTo(totalWait.minus(TOLERANCE));
		assertThat(silent.connections()).as("the connections to the server that never answers").isPositive();
	}

	@Test
	void searchGivesNoServerAtAboutTheTotalWaitWhenTheTlsHandshakeOfLdapsNeverEnds() {
		SilentLdapServer silent = silentServer();
		Duration totalWait = Duration.ofSeconds(1);

		Timed<SearchResult> search = assertTimeoutPreemptively(totalWait.plus(TOTAL_WAIT_MARGIN),
				() -> timed(() -> client.search(List.of(silent.ldapsUrl()), Duration.ofSeconds(5), totalWait, BIND_DN,
						bindPassword.getBytes(StandardCharsets.UTF_8), SEARCH, "jdoe")));

		assertThat(search.result()).isInstanceOf(SearchResult.NoServer.class);
		assertThat(search.waited()).as("the wait of the search").isGreaterThanOrEqualTo(totalWait.minus(TOLERANCE));
		assertThat(silent.connections()).as("the connections to the server that never answers").isPositive();
	}

	@Test
	void searchGivesNoServerAndSendsNoRequestToTheSecondServerWhenTheTotalWaitEndsAtTheFirstServer() {
		SilentLdapServer silent = silentServer();
		FakeLdapDirectory directory = directory();
		directory.addAccount("jdoe", "jdoe@example.com", newPassword());
		Duration totalWait = Duration.ofSeconds(1);

		SearchResult result = assertTimeoutPreemptively(totalWait.plus(TOTAL_WAIT_MARGIN),
				() -> client.search(List.of(silent.ldapUrl(), directory.url()), Duration.ofSeconds(2), totalWait,
						BIND_DN, bindPassword.getBytes(StandardCharsets.UTF_8), SEARCH, "jdoe"));

		assertThat(result).isInstanceOf(SearchResult.NoServer.class);
		assertThat(directory.requestCount()).as("the requests at the second server").isZero();
	}

	@Test
	void searchGivesTheLdapAccountAtTheSecondServerWhenTheTotalWaitLeavesTimeAfterTheFirstServer() {
		SilentLdapServer silent = silentServer();
		FakeLdapDirectory directory = directory();
		String dn = directory.addAccount("jdoe", "jdoe@example.com", newPassword());
		Duration totalWait = Duration.ofSeconds(4);

		SearchResult result = assertTimeoutPreemptively(totalWait.plus(TOTAL_WAIT_MARGIN),
				() -> client.search(List.of(silent.ldapUrl(), directory.url()), TIMEOUT, totalWait, BIND_DN,
						bindPassword.getBytes(StandardCharsets.UTF_8), SEARCH, "jdoe"));

		assertThat(FakeLdapDirectory.normalizedDn(foundAccount(result).dn())).as("the DN of the LDAP account")
			.isEqualTo(FakeLdapDirectory.normalizedDn(dn));
	}

	@Test
	void searchGroupsGivesTheDnOfEachGroupWhoseFilterFindsTheLdapAccount() {
		FakeLdapDirectory directory = directory();
		String jdoe = directory.addAccount("jdoe", "jdoe@example.com", newPassword());
		String asmith = directory.addAccount("asmith", "asmith@example.com", newPassword());
		String admins = directory.addGroup("admins", jdoe, asmith);
		String staff = directory.addGroup("staff", jdoe);
		directory.addGroup("visitors", asmith);

		GroupSearchResult result = searchGroups(List.of(directory.url()), bindPassword, jdoe);

		assertThat(groupsOf(result)).as("the groups of jdoe").containsExactlyInAnyOrder(
				FakeLdapDirectory.normalizedDn(admins), FakeLdapDirectory.normalizedDn(staff));
		assertThat(directory.binds()).as("the binds at the LDAP directory").containsExactly(Bind.of(BIND_DN, true));
		assertThat(directory.searches()).as("the searches at the LDAP directory")
			.extracting(Search::base)
			.containsExactly(FakeLdapDirectory.normalizedDn(FakeLdapDirectory.GROUPS_DN));
	}

	@Test
	void searchGroupsGivesNoGroupWhenNoGroupHasTheLdapAccount() {
		FakeLdapDirectory directory = directory();
		String jdoe = directory.addAccount("jdoe", "jdoe@example.com", newPassword());
		String asmith = directory.addAccount("asmith", "asmith@example.com", newPassword());
		directory.addGroup("visitors", asmith);

		GroupSearchResult result = searchGroups(List.of(directory.url()), bindPassword, jdoe);

		assertThat(groupsOf(result)).as("the groups of jdoe").isEmpty();
	}

	/**
	 * Without the encoding, the parentheses of the DN end the filter early, and the {@code *} is a wildcard that also
	 * finds the group of another LDAP account.
	 */
	@Test
	void searchGroupsFindsExactlyTheGroupsOfTheLdapAccountWhenItsDnHasLdapFilterCharacters() {
		FakeLdapDirectory directory = directory();
		String special = directory.addAccount("special", "j*doe (ops)", "special@example.com", newPassword());
		String other = directory.addAccount("other", "jxdoe (ops)", "other@example.com", newPassword());
		String operators = directory.addGroup("operators", special);
		directory.addGroup("visitors", other);

		GroupSearchResult result = searchGroups(List.of(directory.url()), bindPassword, special);

		assertThat(groupsOf(result)).as("the groups of the LDAP account with the special DN")
			.containsExactly(FakeLdapDirectory.normalizedDn(operators));
	}

	/**
	 * A server that ends the group search at its size limit gives only a part of the groups. A part can lack a group of
	 * a role, so the result holds no group at all.
	 */
	@Test
	void searchGroupsGivesRefusedWhenTheServerEndsTheGroupSearchAtItsSizeLimit() {
		FakeLdapDirectory directory = FakeLdapDirectory.withMaxSizeLimit(BIND_DN, bindPassword, 2);
		servers.add(directory);
		String jdoe = directory.addAccount("jdoe", "jdoe@example.com", newPassword());
		directory.addGroup("admins", jdoe);
		directory.addGroup("staff", jdoe);
		directory.addGroup("operators", jdoe);

		GroupSearchResult result = searchGroups(List.of(directory.url()), bindPassword, jdoe);

		assertThat(result).isInstanceOf(GroupSearchResult.Refused.class);
		assertThat(directory.searches()).as("the searches at the LDAP directory")
			.extracting(Search::base)
			.containsExactly(FakeLdapDirectory.normalizedDn(FakeLdapDirectory.GROUPS_DN));
	}

	@Test
	void searchGroupsGivesRefusedWhenTheServerAnswersTheGroupSearchWithAnErrorResult() {
		FakeLdapDirectory directory = directory();
		String jdoe = directory.addAccount("jdoe", "jdoe@example.com", newPassword());
		directory.addGroup("admins", jdoe);
		directory.answerEachSearchWith(FakeLdapDirectory.GROUPS_DN, ResultCode.UNWILLING_TO_PERFORM);

		GroupSearchResult result = searchGroups(List.of(directory.url()), bindPassword, jdoe);

		assertThat(result).isInstanceOf(GroupSearchResult.Refused.class);
		assertThat(directory.searches()).as("the searches at the LDAP directory").isNotEmpty();
	}

	@Test
	void searchGroupsGivesRefusedAndSendsNoRequestToTheSecondServerWhenTheServerDoesNotAcceptTheSearchBaseAsADn() {
		for (ResultCode code : List.of(ResultCode.INVALID_DN_SYNTAX, ResultCode.NAMING_VIOLATION)) {
			FakeLdapDirectory first = directory();
			FakeLdapDirectory second = directory();
			String jdoe = second.addAccount("jdoe", "jdoe@example.com", newPassword());
			second.addGroup("admins", jdoe);
			first.answerEachSearchWith(FakeLdapDirectory.GROUPS_DN, code);

			GroupSearchResult result = searchGroups(List.of(first.url(), second.url()), bindPassword, jdoe);

			assertThat(result).as("the result for %s", code).isInstanceOf(GroupSearchResult.Refused.class);
			assertThat(second.requestCount()).as("the requests at the second server for %s", code).isZero();
		}
	}

	/** No group would be a wrong answer: the person would lose the role of each group. */
	@Test
	void searchGroupsGivesRefusedAndFollowsNoReferralWhenTheServerAnswersTheSearchWithAReferral() {
		FakeLdapDirectory first = directory();
		FakeLdapDirectory second = directory();
		FakeLdapDirectory elsewhere = directory();
		String jdoe = second.addAccount("jdoe", "jdoe@example.com", newPassword());
		second.addGroup("admins", jdoe);
		first.answerEachSearchWithReferral(FakeLdapDirectory.GROUPS_DN,
				elsewhere.url() + "/" + FakeLdapDirectory.GROUPS_DN);

		GroupSearchResult result = searchGroups(List.of(first.url(), second.url()), bindPassword, jdoe);

		assertThat(result).isInstanceOf(GroupSearchResult.Refused.class);
		assertThat(second.requestCount()).as("the requests at the second server").isZero();
		assertThat(elsewhere.requestCount()).as("the requests at the server of the referral").isZero();
	}

	@Test
	void searchGroupsGivesTheGroupsThatItReadAndFollowsNoReferralWhenTheServerSendsAReferralWithTheGroups() {
		FakeLdapDirectory directory = directory();
		FakeLdapDirectory elsewhere = directory();
		String jdoe = directory.addAccount("jdoe", "jdoe@example.com", newPassword());
		String admins = directory.addGroup("admins", jdoe);
		directory.addReferral(FakeLdapDirectory.GROUPS_DN, elsewhere.url() + "/" + FakeLdapDirectory.GROUPS_DN);

		GroupSearchResult result = searchGroups(List.of(directory.url()), bindPassword, jdoe);

		assertThat(groupsOf(result)).containsExactly(FakeLdapDirectory.normalizedDn(admins));
		assertThat(elsewhere.requestCount()).as("the requests at the server of the referral").isZero();
	}

	@Test
	void searchGroupsGivesRefusedAndSendsNoSearchWhenTheServerRefusesTheBindDn() {
		FakeLdapDirectory directory = directory();
		String jdoe = directory.addAccount("jdoe", "jdoe@example.com", newPassword());
		directory.addGroup("admins", jdoe);

		GroupSearchResult result = searchGroups(List.of(directory.url()), newPassword(), jdoe);

		assertThat(result).isInstanceOf(GroupSearchResult.Refused.class);
		assertThat(directory.binds()).as("the binds at the LDAP directory").containsExactly(Bind.of(BIND_DN, false));
		assertThat(directory.searches()).as("the searches at the LDAP directory").isEmpty();
	}

	@Test
	void searchGroupsGivesNoServerWhenTheServerNeverAnswers() {
		SilentLdapServer silent = silentServer();

		GroupSearchResult result = assertTimeoutPreemptively(ONE_TIMEOUT_AND_A_MARGIN,
				() -> searchGroups(List.of(silent.ldapUrl()), bindPassword, "cn=jdoe," + FakeLdapDirectory.PEOPLE_DN));

		assertThat(result).isInstanceOf(GroupSearchResult.NoServer.class);
		assertThat(silent.connections()).as("the connections to the server that never answers").isPositive();
	}

	@Test
	void searchGroupsGivesTheGroupsAtTheSecondServerWhenTheFirstServerNeverAnswers() {
		SilentLdapServer silent = silentServer();
		FakeLdapDirectory directory = directory();
		String jdoe = directory.addAccount("jdoe", "jdoe@example.com", newPassword());
		String admins = directory.addGroup("admins", jdoe);

		GroupSearchResult result = assertTimeoutPreemptively(ONE_TIMEOUT_AND_A_MARGIN,
				() -> searchGroups(List.of(silent.ldapUrl(), directory.url()), bindPassword, jdoe));

		assertThat(groupsOf(result)).as("the groups of jdoe").containsExactly(FakeLdapDirectory.normalizedDn(admins));
	}

	/** The timeout of 5 seconds alone would end the wait at the server that never answers much later. */
	@Test
	void searchGroupsGivesNoServerAtAboutTheTotalWaitWhenTheServerNeverAnswersAndTheTimeoutIsLonger() {
		SilentLdapServer silent = silentServer();
		Duration totalWait = Duration.ofSeconds(1);

		Timed<GroupSearchResult> search = assertTimeoutPreemptively(totalWait.plus(TOTAL_WAIT_MARGIN),
				() -> timed(() -> client.searchGroups(List.of(silent.ldapUrl()), Duration.ofSeconds(5), totalWait,
						BIND_DN, bindPassword.getBytes(StandardCharsets.UTF_8), GROUP_SEARCH,
						"cn=jdoe," + FakeLdapDirectory.PEOPLE_DN)));

		assertThat(search.result()).isInstanceOf(GroupSearchResult.NoServer.class);
		assertThat(search.waited()).as("the wait of the group search").isGreaterThanOrEqualTo(totalWait.minus(TOLERANCE));
		assertThat(silent.connections()).as("the connections to the server that never answers").isPositive();
	}

	/** No log line shows a group of a person, also not through the text of a result of the group search. */
	@Test
	void toStringShowsNoGroupDnOfTheGroups() {
		String first = "cn=Platform Admins,ou=groups,dc=example,dc=com";
		String second = "cn=Finance Staff,ou=groups,dc=example,dc=com";

		String text = new GroupSearchResult.Groups(List.of(first, second)).toString();

		assertThat(text).as("the text of the groups")
			.doesNotContain(first)
			.doesNotContain(second)
			.doesNotContain("Platform Admins")
			.doesNotContain("Finance Staff")
			.doesNotContainIgnoringCase("ou=groups");
	}

	@Test
	void toStringShowsNoDnAndNoEmailOfTheLdapAccount() {
		String dn = "cn=Jane Doe,ou=people,dc=example,dc=com";
		String email = "jane.doe@example.com";

		String text = new LdapAccount(dn, "jdoe", email).toString();

		assertThat(text).as("the text of the LDAP account")
			.doesNotContain(dn)
			.doesNotContain("Jane Doe")
			.doesNotContain(email)
			.doesNotContain("@");
	}

	/** A search with the timeout and the search of the cases, with new bind password bytes, as a caller gives them. */
	private SearchResult search(List<String> serverUrls, String bindPassword, String username) {
		return client.search(serverUrls, TIMEOUT, BIND_DN, bindPassword.getBytes(StandardCharsets.UTF_8), SEARCH,
				username);
	}

	/**
	 * A group search with the timeout, a long total wait and the group search of the cases, with new bind password
	 * bytes, as a caller gives them.
	 */
	private GroupSearchResult searchGroups(List<String> serverUrls, String bindPassword, String accountDn) {
		return client.searchGroups(serverUrls, TIMEOUT, LONG_TOTAL_WAIT, BIND_DN,
				bindPassword.getBytes(StandardCharsets.UTF_8), GROUP_SEARCH, accountDn);
	}

	/** The normalized DN of each group of the result; the assertion fails when the result has no groups. */
	private static List<String> groupsOf(GroupSearchResult result) {
		assertThat(result).as("the result of the group search").isInstanceOf(GroupSearchResult.Groups.class);
		return ((GroupSearchResult.Groups) result).dns().stream().map(FakeLdapDirectory::normalizedDn).toList();
	}

	/** The LDAP account of the result; the assertion fails when the search found none. */
	private static LdapAccount foundAccount(SearchResult result) {
		assertThat(result).as("the result of the search").isInstanceOf(SearchResult.Found.class);
		return ((SearchResult.Found) result).account();
	}

	/** A new random password, so that no password is fixed in the code. */
	private static String newPassword() {
		return UUID.randomUUID().toString();
	}

	/** A bind with the timeout of the cases, with new password bytes, as a caller gives them. */
	private BindResult bind(List<String> serverUrls, String bindDn, String password) {
		return client.bind(serverUrls, TIMEOUT, bindDn, password.getBytes(StandardCharsets.UTF_8));
	}

	/** A bind with the bind DN and the bind password of the case, with the time that it waited. */
	private Timed<BindResult> timedBind(List<String> serverUrls) {
		return timed(() -> bind(serverUrls, BIND_DN, bindPassword));
	}

	/** The result of the call, with the time that it waited. */
	private static <R> Timed<R> timed(Supplier<R> call) {
		long start = System.nanoTime();
		R result = call.get();
		return new Timed<>(result, Duration.ofNanos(System.nanoTime() - start));
	}

	/** A new LDAP directory that accepts the bind DN and the bind password of the case. */
	private FakeLdapDirectory directory() {
		FakeLdapDirectory directory = new FakeLdapDirectory(BIND_DN, bindPassword);
		servers.add(directory);
		return directory;
	}

	private SilentLdapServer silentServer() {
		SilentLdapServer silent = new SilentLdapServer();
		servers.add(silent);
		return silent;
	}

	/**
	 * @param result the result of the call
	 * @param waited the time of the call
	 */
	private record Timed<R>(R result, Duration waited) {

	}

	/** A port of 127.0.0.1 where nothing listens: a free port, whose server socket is closed again. */
	private static int closedPort() {
		try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getByAddress(LOOPBACK))) {
			return socket.getLocalPort();
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

}
