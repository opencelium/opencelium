package io.opencelium.execution.engine.intake;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.common.connector.ConnectorLimits;
import io.opencelium.common.tenant.TenantId;
import io.opencelium.common.transport.CiphertextPlace;
import io.opencelium.common.transport.ConnectorData;
import io.opencelium.common.transport.JobMessage;
import io.opencelium.common.transport.ProxyData;
import io.opencelium.common.transport.ReportedError;
import io.opencelium.common.workflow.OrderEntry.Step;
import io.opencelium.execution.authentication.RunKeptValues;
import io.opencelium.execution.engine.limits.ConnectorCount;
import io.opencelium.execution.engine.limits.ConnectorCounts;
import io.opencelium.execution.engine.limits.CountedRequest;
import io.opencelium.execution.node.NodeSecrets;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.request.ProxyAddress;
import io.opencelium.execution.request.RequestProxy;
import io.opencelium.execution.secrets.JobMessageOpen;
import io.opencelium.execution.secrets.RunKey;
import io.opencelium.execution.secrets.RunSecretCipher;
import io.opencelium.execution.testsupport.fake.HeldThreads;
import io.opencelium.execution.testsupport.fake.MovedClock;
import io.opencelium.execution.testsupport.fake.RecordedReports;
import io.opencelium.execution.testsupport.fixture.CalculationFixture;
import io.opencelium.execution.testsupport.fixture.NodeFixture;
import io.opencelium.execution.testsupport.fixture.SealedJobMessages;
import io.opencelium.execution.testsupport.fixture.SharedWorkingFile;
import io.opencelium.execution.testsupport.fixture.WorkflowFixture;

import static io.opencelium.execution.testsupport.fixture.NodeConnectorFixture.aConnector;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrowsExactly;

/**
 * The connectors of a run give each send of an {@code operation} node the secrets of its connector, and the values that the
 * authentication steps of the run keep.
 * <ul>
 * <li>The job message has a secret only as a ciphertext with the key of the run, for 1 place: an item of 1 connector, or
 * the proxy password of 1 connector. Each send gets the plaintext again, because the request client zeroes a proxy password
 * after each request.</li>
 * <li>The secrets of the job message end with the key of the run: the closed key gives no secret, also not one that a
 * send already used.</li>
 * <li>A ciphertext at another place does not decrypt. This is an internal error of the node, and the node sends
 * nothing.</li>
 * <li>All nodes with 1 connector share the kept values, until the end of the lifetime of each value. Another connector
 * shares none of them.</li>
 * </ul>
 * The run has the connectors {@code tickets} and {@code cmdb} with the same items. No server listens at their address.
 */
class RunConnectorsTest {

	private static final String SYSTEM = "http://127.0.0.1:1";

	private static final String TOKEN = "token";

	private static final Duration LONGEST_WAIT = Duration.ofSeconds(10);

	private static final ConnectorLimits ONLY_1 = new ConnectorLimits(1, null);

	private static final Optional<Duration> ITS_TURN = Optional.of(Duration.ZERO);

	private static final EvaluationThreads EVALUATION_THREADS = new EvaluationThreads();

	private final MovedClock clock = new MovedClock(Instant.parse("2030-01-02T02:00:00Z"));

	private final AtomicLong nanoTime = new AtomicLong();

	private final byte[] keyOfTheRun = SealedJobMessages.newRunKey();

	private final RunKey key = new RunKey(keyOfTheRun.clone());

	private final String password = "Grüße-€-" + UUID.randomUUID();

	@AfterAll
	static void stopTheThreads() {
		EVALUATION_THREADS.close();
	}

	@Test
	void secretsOfGivesTheTextOfEachProtectedItemForEachSendWhenTheConnectorHas2Secrets() {
		String apiKey = "Key-" + UUID.randomUUID();
		NodeSecrets secrets = aRunWith(Map.of("tickets",
				aConnectorWith(Map.of("password", itemOf("tickets", "password", password), "apiKey",
						itemOf("tickets", "apiKey", apiKey)), null)))
			.secretsOf("tickets");

		assertEquals(Map.of("password", password, "apiKey", apiKey), secrets.protectedValues(), "for the first request");
		assertEquals(Map.of("password", password, "apiKey", apiKey), secrets.protectedValues(), "for the second request");
	}

	@Test
	void secretsOfGivesOnlyTheSecretOfItsConnectorWhen2ConnectorsHaveTheSameItem() {
		String another = "Password-" + UUID.randomUUID();
		RunConnectors connectors = aRunWith(
				Map.of("tickets", aConnectorWith(Map.of("password", itemOf("tickets", "password", password)), null), "cmdb",
						aConnectorWith(Map.of("password", itemOf("cmdb", "password", another)), null)));

		assertEquals(Map.of("password", password), connectors.secretsOf("tickets").protectedValues());
		assertEquals(Map.of("password", another), connectors.secretsOf("cmdb").protectedValues());
	}

	@Test
	void secretsOfGivesNoValueAndNoProxyWhenTheConnectorHasNone() {
		NodeSecrets secrets = aRunWith(Map.of("tickets", aConnectorWith(Map.of(), null))).secretsOf("tickets");

		assertEquals(Map.of(), secrets.protectedValues());
		assertEquals(Optional.empty(), secrets.proxy());
	}

	/** The request client zeroes the password of the first request before the node sends its second one. */
	@Test
	void secretsOfGivesTheProxyWithItsPasswordAgainWhenTheRequestBeforeZeroedIt() {
		String ciphertext = encrypted(CiphertextPlace.ofProxyPassword("tickets"), password);
		NodeSecrets secrets = aRunWith(Map.of("tickets", aConnectorWith(Map.of(),
				new ProxyData("http://proxy.acme.com:3128", "oc-proxy", ciphertext, List.of("localhost", "*.acme.com")))))
			.secretsOf("tickets");
		RequestProxy first = secrets.proxy().orElseThrow();
		Arrays.fill(first.password(), (byte) 0);

		RequestProxy second = secrets.proxy().orElseThrow();

		assertEquals(new ProxyAddress("proxy.acme.com", 3128), second.address());
		assertEquals("oc-proxy", second.username());
		assertArrayEquals(password.getBytes(StandardCharsets.UTF_8), second.password());
		assertEquals(List.of("localhost", "*.acme.com"), second.noProxyHosts());
	}

	/** @param username the proxy username; {@code null} for a proxy without a login */
	@ParameterizedTest(name = "the username {0}")
	@NullSource
	@ValueSource(strings = "oc-proxy")
	void secretsOfGivesTheProxyWithoutAPasswordWhenTheProxyHasNone(String username) {
		RequestProxy proxy = aRunWith(Map.of("tickets",
				aConnectorWith(Map.of(), new ProxyData("http://proxy.acme.com:3128", username, null, List.of()))))
			.secretsOf("tickets")
			.proxy()
			.orElseThrow();

		assertEquals(new ProxyAddress("proxy.acme.com", 3128), proxy.address());
		assertEquals(username, proxy.username());
		assertNull(proxy.password());
	}

	/** A send uses the 2 secrets before the end of the run. */
	@Test
	void secretsOfGivesNoSecretAnyMoreWhenTheKeyOfTheRunIsClosed() {
		String ciphertext = encrypted(CiphertextPlace.ofProxyPassword("tickets"), password);
		NodeSecrets secrets = aRunWith(
				Map.of("tickets", aConnectorWith(Map.of("password", itemOf("tickets", "password", password)),
						new ProxyData("http://proxy.acme.com:3128", "oc-proxy", ciphertext, List.of()))))
			.secretsOf("tickets");
		assertEquals(Map.of("password", password), secrets.protectedValues());
		assertArrayEquals(password.getBytes(StandardCharsets.UTF_8), secrets.proxy().orElseThrow().password());

		key.close();

		assertThrowsExactly(IllegalStateException.class, secrets::protectedValues);
		assertThrowsExactly(IllegalStateException.class, secrets::proxy);
	}

	@Test
	void keptValuesOfGivesTheTokenOfAnEarlierNodeOnlyToTheNodesWithTheSameConnector() {
		RunConnectors connectors = aRunWith(Map.of("tickets", aConnectorWith(Map.of(), null), "cmdb",
				aConnectorWith(Map.of(), null)));

		keep(connectors.keptValuesOf("tickets"), "Token-4711", 60);

		assertEquals(Map.of(TOKEN, "Token-4711"), validIn(connectors.keptValuesOf("tickets")), "the same connector");
		assertEquals(Map.of(), validIn(connectors.keptValuesOf("cmdb")), "another connector");
	}

	/** The token comes at 02:00:00 and has a lifetime of 60 seconds. */
	@Test
	void keptValuesOfGivesNoTokenWhenItsLifetimeIsOver() {
		RunConnectors connectors = aRunWith(Map.of("tickets", aConnectorWith(Map.of(), null)));
		keep(connectors.keptValuesOf("tickets"), "Token-4711", 60);

		clock.moveTo(Instant.parse("2030-01-02T02:00:59Z"));
		Map<String, String> before = validIn(connectors.keptValuesOf("tickets"));
		clock.moveTo(Instant.parse("2030-01-02T02:01:00Z"));
		Map<String, String> after = validIn(connectors.keptValuesOf("tickets"));

		assertEquals(Map.of(TOKEN, "Token-4711"), before, "1 second before the end of the lifetime");
		assertEquals(Map.of(), after, "at the end of the lifetime");
	}

	@Test
	void nextRequestOfGivesTheTurnOnlyInTheLimitsOfTheConnectorWhenOneOf2ConnectorsHasThem() {
		RunConnectors connectors = aRunWith(new ConnectorCounts(nanoTime::get, InstantSource.system()), Map.of("tickets",
				aConnector(SYSTEM).withConnectorLimits(ONLY_1).data(), "cmdb", aConnector(SYSTEM).data()));

		assertEquals(ITS_TURN, connectors.nextRequestOf("tickets").takeTheTurn(), "the first request");
		assertEquals(Optional.empty(), connectors.nextRequestOf("tickets").takeTheTurn(), "the second request");
		assertEquals(ITS_TURN, connectors.nextRequestOf("cmdb").takeTheTurn(), "the first request without limits");
		assertEquals(ITS_TURN, connectors.nextRequestOf("cmdb").takeTheTurn(), "the second request without limits");
	}

	/** An owner added the limits between the starts of the 2 runs. */
	@Test
	void nextRequestOfCountsTheRequestOfAnotherRunWhenTheOtherRunHasNoLimits() {
		ConnectorCounts counts = new ConnectorCounts(nanoTime::get, InstantSource.system());
		RunConnectors withoutLimits = aRunWith(counts, Map.of("tickets", aConnector(SYSTEM).data()));
		RunConnectors withLimits = aRunWith(counts,
				Map.of("tickets", aConnector(SYSTEM).withConnectorLimits(ONLY_1).data()));
		CountedRequest open = withoutLimits.nextRequestOf("tickets");
		assertEquals(ITS_TURN, open.takeTheTurn());
		open.wentOut();
		CountedRequest next = withLimits.nextRequestOf("tickets");

		assertEquals(Optional.empty(), next.takeTheTurn(), "during the request of the other run");
		open.ended(null);
		assertEquals(ITS_TURN, next.takeTheTurn(), "after its end");
	}

	/** The start of a run makes its connectors. */
	@Test
	void newRunConnectorsRemovesTheCountWhenItsLastRequestWasMoreThan1HourAgo() {
		TenantId tenant = jobMessageWith(Map.of()).tenant();
		ConnectorCounts counts = new ConnectorCounts(nanoTime::get, InstantSource.system());
		CountedRequest request = aRunWith(counts, Map.of("cmdb", aConnector(SYSTEM).data())).nextRequestOf("cmdb");
		request.takeTheTurn();
		request.wentOut();
		request.ended(null);
		ConnectorCount count = counts.of(tenant, "cmdb");
		nanoTime.addAndGet(Duration.ofMinutes(61).toNanos());

		aRunWith(counts, Map.of("tickets", aConnector(SYSTEM).data()));

		assertNotSame(count, counts.of(tenant, "cmdb"));
	}

	/** A request to the address of the connector would give the code {@code no-connection}. */
	@Test
	void startFailsTheNodeWithAnInternalErrorAndSendsNothingWhenItsConnectorHasTheCiphertextOfAnotherOne()
			throws Exception {
		SealedJobMessages core = new SealedJobMessages();
		RecordedReports reports = new RecordedReports();
		HeldThreads threads = new HeldThreads();
		String ciphertext = itemOf("cmdb", "password", password);
		RunIntake intake = new RunIntake(new JobMessageOpen(core.keys()), SharedWorkingFile.get(), reports, clock,
				new RunPreparation(NodeFixture.actionWith(EVALUATION_THREADS), Optional.empty()),
				new RunExecution(NodeFixture.actionWith(EVALUATION_THREADS), EVALUATION_THREADS,
						CalculationFixture.calculation(),
						new ConnectorCounts(System::nanoTime, InstantSource.system()), new UsedRunTimes()),
				threads);

		intake.start(core.seal(WorkflowFixture.withOrder(new Step("getTickets_1"), new Step("getCI_1"))
			.withNode("getTickets_1", NodeFixture.operationOf("GET", "{url}/tickets", """
					"request": { "header": { "X-Password": "{password}" } }"""))
			.withNode("getCI_1", NodeFixture.getOf(SYSTEM + "/objects"))
			.withConnector("tickets", aConnectorWith(Map.of("password", ciphertext), null))
			.jobMessage(), keyOfTheRun));
		threads.runToTheEnd();

		assertEquals(List.of("run-started getTickets_1 getCI_1", "node-started getTickets_1",
				"node-ended getTickets_1 failed null"), reports.steps());
		assertEquals(1, reports.ended().size(), "the number of the reports of the end");
		List<ReportedError> errors = reports.ended().getFirst().errors();
		assertEquals(List.of("getTickets_1 internal-error"),
				errors.stream().map(error -> error.alias() + " " + error.code()).toList());
		assertFalse(errors.toString().contains(password) || errors.toString().contains(ciphertext),
				"a secret or its ciphertext in " + errors);
	}

	/** Keeps the token as the first node with the connector does it, after the response of the authentication step. */
	private static void keep(RunKeptValues keptValues, String token, int lifetimeSeconds) {
		keptValues.forExecution(LONGEST_WAIT).use(Set.of(TOKEN), (_, keep) -> {
			keep.value(TOKEN, token, lifetimeSeconds);
			return null;
		});
	}

	/** @return the kept values that the next node with the connector uses in place of an authentication step */
	private static Map<String, String> validIn(RunKeptValues keptValues) {
		return keptValues.forExecution(LONGEST_WAIT).use(Set.of(TOKEN), (kept, _) -> Map.copyOf(kept));
	}

	private RunConnectors aRunWith(Map<String, ConnectorData> connectors) {
		return aRunWith(new ConnectorCounts(System::nanoTime, InstantSource.system()), connectors);
	}

	private RunConnectors aRunWith(ConnectorCounts counts, Map<String, ConnectorData> connectors) {
		return new RunConnectors(jobMessageWith(connectors), key, clock, counts);
	}

	private static JobMessage jobMessageWith(Map<String, ConnectorData> connectors) {
		WorkflowFixture workflow = WorkflowFixture.withOrder(new Step("getTickets_1"));
		connectors.forEach(workflow::withConnector);
		return workflow.jobMessage();
	}

	/**
	 * @param secrets the ciphertext of each protected item with a value, by item name
	 * @param proxy   the effective proxy of the connector; {@code null} for none
	 */
	private static ConnectorData aConnectorWith(Map<String, String> secrets, ProxyData proxy) {
		ConnectorData connector = aConnector(SYSTEM).data();
		return new ConnectorData(connector.config(), connector.authentication(), connector.publicValues(),
				connector.acceptedAddresses(), connector.timeoutSeconds(), connector.tlsCertificateCheck(), proxy,
				connector.limits(), connector.refusalRules(), secrets);
	}

	private String itemOf(String connector, String item, String plaintext) {
		return encrypted(CiphertextPlace.ofItem(connector, item), plaintext);
	}

	/** @return the ciphertext that core puts into the job message for the place */
	private String encrypted(CiphertextPlace place, String plaintext) {
		return RunSecretCipher.encrypt(key.secretKey(), SealedJobMessages.RUN, place,
				plaintext.getBytes(StandardCharsets.UTF_8));
	}

}
