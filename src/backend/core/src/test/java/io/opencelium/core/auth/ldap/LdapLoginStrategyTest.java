package io.opencelium.core.auth.ldap;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.common.secret.SecretReference;
import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.auth.shared.LoginPlaces;
import io.opencelium.core.auth.shared.NoLoginPlaces;
import io.opencelium.core.settings.SettingReader;
import io.opencelium.core.testsupport.fake.FakeLdapDirectory;
import io.opencelium.core.testsupport.fake.FakeLdapDirectory.Bind;
import io.opencelium.core.testsupport.fake.SilentLdapServer;
import io.opencelium.core.user.LdapUserService;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

/**
 * An LDAP login waits for the LDAP servers at most the total wait of the login, for the search and the bind together:
 * the bind gets only the part of the total wait that the search left. When the total wait ends before an LDAP server
 * answers the bind, the login stops with {@link LdapUnavailableException} at about the end of the total wait, and the
 * LDAP account gets no bind.
 * <p>
 * The cases use the real LDAP client against a server that never answers and the in-memory LDAP directory of the
 * tests, on 127.0.0.1. With the timeout of 3 seconds, the wait at the server that never answers ends after about 3
 * seconds for the search and again for the bind. The LDAP configuration and the bind password come from stubs of the
 * settings service and of the secret provider. The total wait is also 1 for the searches of more than 1 LDAP
 * configuration together.
 * <p>
 * A login that sends a request to an LDAP server needs a place. Without a place it stops with
 * {@link LdapBusyException} and sends no request.
 */
class LdapLoginStrategyTest {

	private static final String BIND_DN = "cn=reader," + FakeLdapDirectory.BASE_DN;

	/** The timeout of the LDAP configuration of the cases. */
	private static final int TIMEOUT_SECONDS = 3;

	/**
	 * The total wait of the cases: longer than the search with the wait at the server that never answers, and shorter
	 * than that search and a bind with a full timeout at that server. The rest after the first timeout is the time of
	 * the second server for its answer to the search.
	 */
	private static final Duration TOTAL_WAIT = Duration.ofMillis(5500);

	/** How much longer than the total wait a login can take, for a slow machine. */
	private static final Duration MARGIN = Duration.ofSeconds(3);

	/** How much shorter than the total wait the login can be, for the clock of the test. */
	private static final Duration TOLERANCE = Duration.ofMillis(200);

	private final String bindPassword = UUID.randomUUID().toString();

	private final SecretReference bindPasswordReference = new SecretReference(TenantId.SYSTEM,
			UUID.randomUUID().toString());

	private final LdapClient client = new LdapClient(Thread.ofVirtual().name("ldap-guard-", 0).factory());

	private final SettingReader settings = mock(SettingReader.class);

	private final SecretProvider secrets = mock(SecretProvider.class);

	private final List<AutoCloseable> servers = new ArrayList<>();

	@AfterEach
	void stopTheServers() throws Exception {
		for (AutoCloseable server : servers) {
			server.close();
		}
	}

	/**
	 * The search waits about 3 seconds at the server that never answers and finds the LDAP account at the second server
	 * URL. The bind then waits at the server that never answers again, and the total wait ends there: with a total
	 * wait of its own, the bind would reach the second server URL and succeed.
	 */
	@Test
	void authenticateThrowsLdapUnavailableExceptionAtAboutTheTotalWaitWhenTheSearchAndTheBindTogetherWaitLonger() {
		SilentLdapServer silent = new SilentLdapServer();
		servers.add(silent);
		FakeLdapDirectory directory = new FakeLdapDirectory(BIND_DN, bindPassword);
		servers.add(directory);
		String jdoePassword = UUID.randomUUID().toString();
		String jdoeDn = directory.addAccount("jdoe", "jdoe@example.com", jdoePassword);
		configure(List.of(silent.ldapUrl(), directory.url()));
		AuthenticationProvider login = new LdapLoginStrategy(settings, secrets, client, mock(LdapUserService.class),
				new LoginPlaces(), TOTAL_WAIT).authenticationProvider();

		long start = System.nanoTime();
		Throwable thrown = assertTimeoutPreemptively(TOTAL_WAIT.plus(MARGIN), () -> catchThrowable(
				() -> login.authenticate(UsernamePasswordAuthenticationToken.unauthenticated("jdoe", jdoePassword))));
		Duration waited = Duration.ofNanos(System.nanoTime() - start);

		assertThat(thrown).isExactlyInstanceOf(LdapUnavailableException.class);
		assertThat(waited).as("the wait of the login").isGreaterThanOrEqualTo(TOTAL_WAIT.minus(TOLERANCE));
		assertThat(directory.searches()).as("the searches at the second server URL").isNotEmpty();
		assertThat(directory.binds()).as("the binds at the second server URL")
			.extracting(Bind::dn)
			.doesNotContain(FakeLdapDirectory.normalizedDn(jdoeDn));
	}

	/**
	 * 3 LDAP configurations, each with 1 server that never answers. The search of the first one waits its timeout of
	 * about 3 seconds, and the search of the second one gets only the rest of the total wait. The login skips the LDAP
	 * configurations without an answer, and when no LDAP configuration finds the LDAP account it stops with
	 * {@link LdapUnavailableException} at about the end of the total wait: the 3 timeouts together are longer than the
	 * total wait and the margin.
	 */
	@Test
	void authenticateThrowsLdapUnavailableExceptionAtAboutTheTotalWaitWhenThreeLdapConfigurationsNeverAnswer() {
		List<Map<String, Object>> items = new ArrayList<>();
		for (String id : List.of("corp", "partners", "lab")) {
			SilentLdapServer silent = new SilentLdapServer();
			servers.add(silent);
			items.add(item(id, List.of(silent.ldapUrl())));
		}
		configureDirectories(items);
		AuthenticationProvider login = new LdapLoginStrategy(settings, secrets, client, mock(LdapUserService.class),
				new LoginPlaces(), TOTAL_WAIT).authenticationProvider();

		long start = System.nanoTime();
		Throwable thrown = assertTimeoutPreemptively(TOTAL_WAIT.plus(MARGIN), () -> catchThrowable(() -> login
			.authenticate(UsernamePasswordAuthenticationToken.unauthenticated("jdoe", UUID.randomUUID().toString()))));
		Duration waited = Duration.ofNanos(System.nanoTime() - start);

		assertThat(thrown).isExactlyInstanceOf(LdapUnavailableException.class);
		assertThat(waited).as("the wait of the login").isGreaterThanOrEqualTo(TOTAL_WAIT.minus(TOLERANCE));
	}

	/**
	 * A login that sends a request to an LDAP server needs a place, with a name and with an LDAP link. Without a place it
	 * sends none.
	 */
	@Test
	void authenticateThrowsLdapBusyExceptionWithoutARequestWhenTheLoginGetsNoPlace() {
		FakeLdapDirectory directory = new FakeLdapDirectory(BIND_DN, bindPassword);
		servers.add(directory);
		String password = UUID.randomUUID().toString();
		String dn = directory.addAccount("jdoe", "jdoe@example.com", password);
		configure(List.of(directory.url()));
		AuthenticationProvider login = strategyWithoutAFreePlace();

		assertThatThrownBy(() -> login.authenticate(attempt("jdoe", password, null)))
			.isExactlyInstanceOf(LdapBusyException.class);
		assertThatThrownBy(() -> login.authenticate(attempt("jdoe", password, new LdapLinkedUser("corp", dn, null))))
			.isExactlyInstanceOf(LdapBusyException.class);

		assertThat(directory.requestCount()).as("the requests at the LDAP directory").isZero();
	}

	/** A login that sends no request to an LDAP server does not wait for a place. */
	@Test
	void authenticateThrowsBadCredentialsExceptionWithoutAPlaceWhenTheLoginNeedsNoLdapServer() {
		String password = UUID.randomUUID().toString();
		AuthenticationProvider login = strategyWithoutAFreePlace();

		configureDirectories(List.of());
		assertThatThrownBy(() -> login.authenticate(attempt("jdoe", password, null)))
			.as("a login without an LDAP configuration")
			.isExactlyInstanceOf(BadCredentialsException.class);

		configure(List.of("ldap://127.0.0.1:1"));
		assertThatThrownBy(() -> login.authenticate(attempt("jdoe", "", null))).as("a login with an empty password")
			.isExactlyInstanceOf(BadCredentialsException.class);
		assertThatThrownBy(() -> login
			.authenticate(attempt("jdoe", password, new LdapLinkedUser("removed", "uid=jdoe,dc=example", null))))
			.as("a login of an LDAP link without its LDAP configuration")
			.isExactlyInstanceOf(BadCredentialsException.class);
	}

	private AuthenticationProvider strategyWithoutAFreePlace() {
		return new LdapLoginStrategy(settings, secrets, client, mock(LdapUserService.class), NoLoginPlaces.create(),
				TOTAL_WAIT).authenticationProvider();
	}

	/** @param linkedUser the user of the LDAP link of the name, or {@code null} for a name that no user has */
	private static Authentication attempt(String name, String password, LdapLinkedUser linkedUser) {
		var attempt = UsernamePasswordAuthenticationToken.unauthenticated(name, password);
		attempt.setDetails(linkedUser);
		return attempt;
	}

	/** The LDAP configuration of the server URLs as the only one of the installation. */
	private void configure(List<String> serverUrls) {
		configureDirectories(List.of(item("corp", serverUrls)));
	}

	/**
	 * The LDAP configurations in the form of a read of the settings service, with the secret reference of the bind
	 * password, whose read gives new bytes each time, because the login zeroes them.
	 */
	private void configureDirectories(List<Map<String, Object>> items) {
		given(settings.items(LdapDirectories.KEY)).willReturn(items);
		given(secrets.read(bindPasswordReference))
			.willAnswer(read -> bindPassword.getBytes(StandardCharsets.UTF_8));
	}

	/** 1 LDAP configuration of the server URLs: each field with its value and the timeout of the cases. */
	private Map<String, Object> item(String id, List<String> serverUrls) {
		return Map.of(LdapDirectories.ID, id, LdapDirectories.SERVER_URLS, serverUrls, LdapDirectories.BIND_DN, BIND_DN,
				LdapDirectories.BIND_PASSWORD, bindPasswordReference, LdapDirectories.USER_SEARCH_BASE,
				FakeLdapDirectory.PEOPLE_DN, LdapDirectories.USER_SEARCH_FILTER, "(uid={0})",
				LdapDirectories.USERNAME_ATTRIBUTE, "uid", LdapDirectories.EMAIL_ATTRIBUTE, "mail",
				LdapDirectories.PLAIN_LDAP, true, LdapDirectories.TIMEOUT_SECONDS, TIMEOUT_SECONDS);
	}

}
