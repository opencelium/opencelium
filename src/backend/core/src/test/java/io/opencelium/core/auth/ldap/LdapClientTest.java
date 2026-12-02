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

import com.unboundid.ldap.sdk.ResultCode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import io.opencelium.core.testsupport.fake.FakeLdapDirectory;
import io.opencelium.core.testsupport.fake.FakeLdapDirectory.Bind;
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
 * is {@link BindResult.NoServer}, after about the timeout for a server that never answers.
 */
class LdapClientTest {

	private static final String BIND_DN = "cn=reader," + FakeLdapDirectory.BASE_DN;

	/** The timeout of the cases, the shortest that an LDAP configuration can have. */
	private static final Duration TIMEOUT = Duration.ofSeconds(1);

	/** The longest time of a bind with 1 server that never answers: the timeout and a margin for a slow machine. */
	private static final Duration ONE_TIMEOUT_AND_A_MARGIN = TIMEOUT.plusSeconds(2);

	/** How much shorter than the timeout the wait at a server that never answers can be, for the clock of the test. */
	private static final Duration TOLERANCE = Duration.ofMillis(200);

	private static final byte[] LOOPBACK = { 127, 0, 0, 1 };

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

		TimedBind bind = assertTimeoutPreemptively(ONE_TIMEOUT_AND_A_MARGIN,
				() -> timedBind(List.of(silent.ldapUrl())));

		assertThat(bind.result()).isInstanceOf(BindResult.NoServer.class);
		assertThat(bind.waited()).as("the wait at the server that never answers")
			.isGreaterThanOrEqualTo(TIMEOUT.minus(TOLERANCE));
		assertThat(silent.connections()).as("the connections to the server that never answers").isPositive();
	}

	@Test
	void bindGivesNoServerWithinAboutTheTimeoutWhenTheTlsHandshakeOfLdapsNeverEnds() {
		SilentLdapServer silent = silentServer();

		TimedBind bind = assertTimeoutPreemptively(ONE_TIMEOUT_AND_A_MARGIN,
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

	/** A bind with the timeout of the cases, with new password bytes, as a caller gives them. */
	private BindResult bind(List<String> serverUrls, String bindDn, String password) {
		return client.bind(serverUrls, TIMEOUT, bindDn, password.getBytes(StandardCharsets.UTF_8));
	}

	/** A bind with the bind DN and the bind password of the case, with the time that it waited. */
	private TimedBind timedBind(List<String> serverUrls) {
		long start = System.nanoTime();
		BindResult result = bind(serverUrls, BIND_DN, bindPassword);
		return new TimedBind(result, Duration.ofNanos(System.nanoTime() - start));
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
	 * @param result the result of the bind
	 * @param waited the time of the call
	 */
	private record TimedBind(BindResult result, Duration waited) {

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
