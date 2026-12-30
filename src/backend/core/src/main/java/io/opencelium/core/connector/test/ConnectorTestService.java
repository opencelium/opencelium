package io.opencelium.core.connector.test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.stereotype.Service;

import io.opencelium.common.connector.KeptValues;
import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.connector.session.ConnectorSessions;
import io.opencelium.core.connector.shared.ConnectorTestSizes;
import io.opencelium.core.connector.shared.TestReason;
import io.opencelium.core.connector.shared.TestResult;
import io.opencelium.core.connector.shared.TestStatus;
import io.opencelium.core.connector.store.ConnectorForTest;
import io.opencelium.core.connector.store.ConnectorService;
import io.opencelium.core.connector.values.ConnectorValues;
import io.opencelium.core.connector.variables.ConnectionFields;
import io.opencelium.core.connector.variables.ConnectorReferences;
import io.opencelium.core.connector.variables.FilledConnector;
import io.opencelium.core.connector.variables.FilledForTest;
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

@Service
final class ConnectorTestService {

	private static final int UNAUTHORIZED = 401;

	private static final int FORBIDDEN = 403;

	private final ConnectorService connectors;

	private final InvokerItems invokerItems;

	private final ConnectorValues values;

	private final ConnectorReferences references;

	private final AuthenticationRun run;

	private final EffectiveProxyService proxies;

	private final ConnectorSessions sessions;

	private final Clock clock;

	ConnectorTestService(ConnectorService connectors, InvokerItems invokerItems, ConnectorValues values,
			ConnectorReferences references, AuthenticationRun run, EffectiveProxyService proxies,
			ConnectorSessions sessions, Clock clock) {
		this.connectors = connectors;
		this.invokerItems = invokerItems;
		this.values = values;
		this.references = references;
		this.run = run;
		this.proxies = proxies;
		this.sessions = sessions;
		this.clock = clock;
	}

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
		ConnectionFields connection = new ConnectionFields(connector.tlsCertificateCheck(), connector.proxy().mode(),
				connector.addresses());
		FilledForTest filledForTest = references.fillForTest(connector.owner(), connector.globalVariables(),
				invoker.items(), connector.values().texts(), connection);
		return switch (filledForTest.connector()) {
			case FilledConnector.Refused(String item, String name) ->
				new TestRunResult.GlobalVariableNotUsable(item, name);
			case FilledConnector.Filled filled -> test(sender, connector, invoker, filled, filledForTest.valueIds());
			case FilledConnector.AboveLimit _ ->
				throw new IllegalStateException("The values of a connector test have only the limit of its requests.");
		};
	}

	private TestRunResult test(UserPrincipal sender, ConnectorForTest connector, InvokerTestParts invoker,
			FilledConnector.Filled filled, Map<String, String> valueIds) {
		List<String> missing = values
			.show(invoker.items(), connector.values().texts(), connector.values().secretItems())
			.missing();
		if (!missing.isEmpty()) {
			return new TestRunResult.ValuesMissing(missing);
		}
		RequestValues requestValues = RequestValues.of(
				values.addressConfig(invoker.config(), connector.values().secretItems()), filled, connector,
				() -> connectors.readSecretsForTest(filled.secrets()));
		RequestLimits limits = new RequestLimits(Duration.ofSeconds(connector.timeoutSeconds()),
				connector.tlsCertificateCheck(), RequestLimits.MAX_STEP_RESPONSE_BYTES, ConnectorTestSizes.HELD);
		ConnectorParts parts = new ConnectorParts(requestValues.publicValues(), filled.addresses(),
				requestValues.protectedValues(), limits,
				// Asked again for each request, because the request client zeroes the proxy password after it.
				() -> proxies.effectiveProxyOf(connector.proxy().mode(), connector.proxy().url(),
						connector.proxy().username(), connector.proxyPassword()));
		KeptValues kept = sessions.forTest(sender, connector, invoker.revision(), valueIds);
		return switch (run.run(invoker.test(), invoker.authentication(), requestValues.config(), parts, kept)) {
			case RunOutcome.Sent sent -> keep(sender, connector, invoker, valueIds, sent);
			case RunOutcome.NoAddress _ -> new TestRunResult.NoAddress();
			case RunOutcome.NewAddress newAddress -> new TestRunResult.NewAddress(newAddress.address().text());
		};
	}

	private TestRunResult keep(UserPrincipal sender, ConnectorForTest connector, InvokerTestParts invoker,
			Map<String, String> valueIds, RunOutcome.Sent sent) {
		List<TestStep> steps = sent.requests()
			.stream()
			.map(request -> stepOf(request, connector.timeoutSeconds()))
			.toList();
		SentRequest last = sent.requests().getLast();
		Instant testedAt = clock.instant().truncatedTo(ChronoUnit.MILLIS);
		TestResult result = new TestResult(statusOf(last), testedAt,
				last.reason() == null ? null : reasonOf(last.reason()), last.statusCode(), last.stepId(),
				steps.getLast().message());
		// Keeps nothing when the connector changed during the test. The answer has the result also then.
		connectors.keepTestResult(sender, connector, result, invoker.revision(), valueIds);
		return new TestRunResult.Tested(result, steps);
	}

	private static TestStep stepOf(SentRequest request, int timeoutSeconds) {
		TestStep.Outcome outcome = request.kept() ? TestStep.Outcome.KEPT
				: request.reason() == null ? TestStep.Outcome.OK : TestStep.Outcome.FAILED;
		return new TestStep(request.stepId() == null ? TestStep.Kind.TEST : TestStep.Kind.STEP, request.operationId(),
				request.name(), outcome, request.statusCode(), request.durationMs(),
				request.reason() == null ? null : reasonOf(request.reason()),
				RequestMessages.of(request, timeoutSeconds));
	}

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
