package io.opencelium.core.connector.test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;

import org.springframework.stereotype.Service;

import io.opencelium.common.connector.KeptValues;
import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.authz.ResourceAccessDeniedException;
import io.opencelium.core.connector.session.ConnectorSessions;
import io.opencelium.core.connector.shared.TestReason;
import io.opencelium.core.connector.shared.TestResult;
import io.opencelium.core.connector.shared.TestStatus;
import io.opencelium.core.connector.store.ConnectorForTest;
import io.opencelium.core.connector.store.ConnectorService;
import io.opencelium.core.connector.values.ConnectorValues;
import io.opencelium.core.invoker.items.InvokerItems;
import io.opencelium.core.invoker.items.InvokerTestParts;
import io.opencelium.core.proxy.EffectiveProxyService;
import io.opencelium.execution.authentication.AuthenticationRun;
import io.opencelium.execution.authentication.ConnectorParts;
import io.opencelium.execution.authentication.RequestMessages;
import io.opencelium.execution.authentication.RunOutcome;
import io.opencelium.execution.authentication.SentRequest;
import io.opencelium.execution.request.RequestLimits;
import io.opencelium.execution.request.RequestOutcome;

/**
 * The test of a connector: core sends the test operation of the invoker, and before it each authentication step that
 * the test operation needs, with the values of the connector, in each deployment shape and without a transport, and
 * keeps the result in the connector.
 * <p>
 * The checks come in this order, and the first that fails ends the test without a request, with the stored result as
 * it is: the connector with the access level {@code execute}; the invoker with a test operation; the required items
 * without a value, by the same rule as the field {@code missing} of the read of the connector; the address of each
 * request that the test can send. The run of the authentication steps compares these addresses with the accepted
 * addresses of the connector from the public values alone, before it sends a request, and it reads no secret before
 * that. Then each request reads the secrets at its own build, after its address is compared again, and no object of the
 * run keeps them after the build. So a credential never goes to an address that the owner did not accept. The invoker
 * comes from the read without an access level, because the sender of a test can have none on it.
 * <p>
 * The test operation needs an authentication step when it names a step item of that step, also through a computed
 * item. The run sends the steps that it needs in the order of the step references, and it gives the value of each step
 * item to the next requests. A request holds the value of each computed item that a placeholder of it names, for
 * example the header of the basic authentication of HTTP. The Request Builder makes these values from the text of the
 * private items in the invoker and the values of the connector, so the test gives it the text of each private item with
 * the config of the invoker. The result and the log hold no such value.
 * <p>
 * A step item with a {@code lifetime} keeps its value in the connector session of the connector, so the test gives the
 * run the kept values of the connector. The run uses a valid kept value and sends no step for it, and it gives each new
 * value of such an item to the connector session, which keeps it until the end of its lifetime for the next test of each
 * OpenCelium user with the access level {@code execute}. The connector session is no change of the connector: the
 * revision number stays, and a connector that changed during the test keeps no value of it. In 1 core instance, 2 tests
 * of 1 connector that need the same kept value send its step 1 time: the second test waits at most {@code timeoutSeconds}
 * of the connector, and then sends the step itself. A request that gets the status code 401 with a kept value ends the
 * connector session, and the run sends the steps and the requests again 1 time; the list of the sent requests, and so
 * the last request that decides the result, comes from the second attempt then.
 * <p>
 * Each request goes through the effective proxy of the connector: its own proxy, the global proxy of the tenant, or no
 * proxy, as the proxy mode of the connector says. The run asks for the effective proxy only after the addresses are
 * accepted, and for each request, because the request client zeroes the proxy password after it. So a proxy password
 * never goes to a proxy for an address that the owner did not accept. The accepted addresses never apply to the proxy
 * URL.
 * <p>
 * The status of the result follows from the last request that the run sent. No reason is {@code ok}. For the test
 * operation, the reason {@code status-code} with the status code 401 or 403 is {@code auth-failed}, and each other
 * reason is {@code down}. For an authentication step, which ends the test when it fails, the reasons
 * {@code status-code} with the status code 401 or 403, {@code error-condition} and {@code no-value} are
 * {@code auth-failed}, and each other reason is {@code down}; the result then has the ID of that step, and core does
 * not send the test operation. The reason {@code proxy}, which a proxy that refuses the request or that core cannot
 * reach gives, has no status code. The time of the result is the time of the clock when the response came. The
 * connector keeps the result with the revision number of the invoker at the start of the test, in 1 conditional update
 * that keeps the revision number of the connector. A connector that changed during the test keeps no result, and the
 * test still gives its result. The result holds no value, no header and no body of the external system.
 * <p>
 * A failed request has the fixed message of its reason, which names the request, the items that it uses and, for some
 * reasons, the host, a path, the status code or the time limit of the connector. The message holds no part of a value, so
 * a sender without an access level on the invoker gets it too. The result keeps the message of the last request, and
 * the test gives, besides the result, the list of its requests in their order: each request that the run sent, and each
 * authentication step that a kept value made unnecessary. After a repeat because of the status code 401, the list has
 * the requests of both attempts, and the last request of the repeat decides the result.
 */
@Service
final class ConnectorTestService {

	/** The largest response body that a test reads: 10 MB. */
	private static final long MAX_RESPONSE_BODY_BYTES = 10L * 1024 * 1024;

	private static final int UNAUTHORIZED = 401;

	private static final int FORBIDDEN = 403;

	private final ConnectorService connectors;

	private final InvokerItems invokerItems;

	private final ConnectorValues values;

	private final AuthenticationRun run;

	private final EffectiveProxyService proxies;

	private final ConnectorSessions sessions;

	private final Clock clock;

	ConnectorTestService(ConnectorService connectors, InvokerItems invokerItems, ConnectorValues values,
			AuthenticationRun run, EffectiveProxyService proxies, ConnectorSessions sessions, Clock clock) {
		this.connectors = connectors;
		this.invokerItems = invokerItems;
		this.values = values;
		this.run = run;
		this.proxies = proxies;
		this.sessions = sessions;
		this.clock = clock;
	}

	/**
	 * Tests the connector.
	 *
	 * @param sender the OpenCelium user who tests the connector
	 * @param key    the connector key
	 * @return what the test did; core kept a result only for {@link TestRunResult.Tested}, and sent no request for each
	 *         other result, except for {@link TestRunResult.NoAddress} after an authentication step whose value moved
	 *         the address of a later request: that step was sent, and core keeps no result
	 * @throws ResourceAccessDeniedException without a key when the access level of the sender on the connector is below
	 *                                       {@code execute}; core sends no request
	 * @throws IllegalArgumentException      when a request needs a value above a limit of the Request Builder, for
	 *                                       example a sequence of more than 100 computed items; the message holds no
	 *                                       part of a value, core sends no further request and keeps no result, and
	 *                                       nothing in core handles the exception
	 */
	TestRunResult test(UserPrincipal sender, String key) {
		Optional<ConnectorForTest> found = connectors.readForTest(sender, key);
		if (found.isEmpty()) {
			return new TestRunResult.NotFound();
		}
		ConnectorForTest connector = found.get();
		Optional<InvokerTestParts> foundInvoker = invokerItems.testPartsWithoutAccessLevel(connector.invoker());
		if (foundInvoker.isEmpty() || foundInvoker.get().test() == null) {
			return new TestRunResult.NoTestOperation();
		}
		InvokerTestParts invoker = foundInvoker.get();
		List<String> missing = values
			.show(invoker.items(), connector.values().texts(), connector.values().secretItems())
			.missing();
		if (!missing.isEmpty()) {
			return new TestRunResult.ValuesMissing(missing);
		}
		RequestValues requestValues = RequestValues.of(
				values.addressConfig(invoker.config(), connector.values().secretItems()), connector);
		RequestLimits limits = new RequestLimits(Duration.ofSeconds(connector.timeoutSeconds()),
				connector.tlsCertificateCheck(), MAX_RESPONSE_BODY_BYTES);
		ConnectorParts parts = new ConnectorParts(requestValues.publicValues(), connector.addresses(),
				requestValues.protectedValues(), limits,
				() -> proxies.effectiveProxyOf(connector.proxy().mode(), connector.proxy().url(),
						connector.proxy().username(), connector.proxyPassword()));
		KeptValues kept = sessions.forTest(sender, connector, invoker.revision());
		return switch (run.run(invoker.test(), invoker.authentication(), requestValues.config(), parts, kept)) {
			case RunOutcome.Sent sent -> keep(sender, connector, invoker, sent);
			case RunOutcome.NoAddress _ -> new TestRunResult.NoAddress();
			case RunOutcome.NewAddress newAddress -> new TestRunResult.NewAddress(newAddress.address().text());
		};
	}

	/**
	 * Makes the result from the last request that the run sent, and keeps it if the connector is still the same. The
	 * result has the ID of the authentication step that failed and the message of the last request, which the stored
	 * result keeps as they are. The list of the requests is for the response only.
	 */
	private TestRunResult keep(UserPrincipal sender, ConnectorForTest connector, InvokerTestParts invoker,
			RunOutcome.Sent sent) {
		List<TestStep> steps = sent.requests()
			.stream()
			.map(request -> stepOf(request, connector.timeoutSeconds()))
			.toList();
		SentRequest last = sent.requests().getLast();
		Instant testedAt = clock.instant().truncatedTo(ChronoUnit.MILLIS);
		TestResult result = new TestResult(statusOf(last), testedAt,
				last.reason() == null ? null : reasonOf(last.reason()), last.statusCode(), last.stepId(),
				steps.getLast().message());
		connectors.keepTestResult(sender, connector, result, invoker.revision());
		return new TestRunResult.Tested(result, steps);
	}

	/** The entry of the list of the requests for 1 request of the run. */
	private static TestStep stepOf(SentRequest request, int timeoutSeconds) {
		TestStep.Outcome outcome = request.kept() ? TestStep.Outcome.KEPT
				: request.reason() == null ? TestStep.Outcome.OK : TestStep.Outcome.FAILED;
		return new TestStep(request.stepId() == null ? TestStep.Kind.TEST : TestStep.Kind.STEP, request.operationId(),
				request.name(), outcome, request.statusCode(), request.durationMs(),
				request.reason() == null ? null : reasonOf(request.reason()),
				RequestMessages.of(request, timeoutSeconds));
	}

	/**
	 * The status of the result. The last request that the run sent decides: the test operation, or the first
	 * authentication step that failed.
	 */
	private static TestStatus statusOf(SentRequest last) {
		if (last.reason() == null) {
			return TestStatus.OK;
		}
		boolean ofAStep = last.stepId() != null;
		boolean refusedCredentials = switch (last.reason()) {
			case STATUS_CODE -> last.statusCode() == UNAUTHORIZED || last.statusCode() == FORBIDDEN;
			case ERROR_CONDITION, NO_VALUE -> ofAStep;
			case INCORRECT_VALUE, PROXY, NO_CONNECTION, TLS, TIMEOUT, TOO_LARGE -> false;
		};
		return refusedCredentials ? TestStatus.AUTH_FAILED : TestStatus.DOWN;
	}

	private static TestReason reasonOf(RequestOutcome.Reason reason) {
		return switch (reason) {
			case INCORRECT_VALUE -> TestReason.INCORRECT_VALUE;
			case PROXY -> TestReason.PROXY;
			case NO_CONNECTION -> TestReason.NO_CONNECTION;
			case TLS -> TestReason.TLS;
			case STATUS_CODE -> TestReason.STATUS_CODE;
			case TIMEOUT -> TestReason.TIMEOUT;
			case TOO_LARGE -> TestReason.TOO_LARGE;
			case ERROR_CONDITION -> TestReason.ERROR_CONDITION;
			case NO_VALUE -> TestReason.NO_VALUE;
		};
	}

}
