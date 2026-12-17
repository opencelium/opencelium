package io.opencelium.core.connector.test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;

import org.springframework.stereotype.Service;

import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.authz.ResourceAccessDeniedException;
import io.opencelium.core.connector.shared.TestReason;
import io.opencelium.core.connector.shared.TestResult;
import io.opencelium.core.connector.shared.TestStatus;
import io.opencelium.core.connector.store.ConnectorForTest;
import io.opencelium.core.connector.store.ConnectorService;
import io.opencelium.core.connector.values.ConnectorValues;
import io.opencelium.core.invoker.items.InvokerItems;
import io.opencelium.core.invoker.items.InvokerTestParts;
import io.opencelium.core.proxy.EffectiveProxyService;
import io.opencelium.execution.request.PreparedRequest;
import io.opencelium.execution.request.RequestBuilder;
import io.opencelium.execution.request.RequestClient;
import io.opencelium.execution.request.RequestLimits;
import io.opencelium.execution.request.RequestOutcome;
import io.opencelium.execution.request.RequestPreparation;
import io.opencelium.execution.request.RequestProxy;

/**
 * The test of a connector: core sends the test operation of the invoker with the values of the connector, in each
 * deployment shape and without a transport, and keeps the result in the connector.
 * <p>
 * The checks come in this order, and the first that fails ends the test without a request, with the stored result as
 * it is: the connector with the access level {@code execute}; the invoker with a test operation; the required items
 * without a value, by the same rule as the field {@code missing} of the read of the connector; the address of the
 * request. The Request Builder gives the address from the public values alone and compares it with the accepted
 * addresses of the connector, and it reads the secrets only for an accepted address, so a credential never goes to an
 * address that the owner did not accept. The invoker comes from the read without an access level, because the sender
 * of a test can have none on it.
 * <p>
 * The request holds the value of each computed item that a placeholder of the test operation names, for example the
 * header of the basic authentication of HTTP. The Request Builder makes it from the text of the item in the invoker and
 * the values of the connector, so the test gives it the text of each private item with the config of the invoker. The
 * result and the log hold no such value.
 * <p>
 * The request goes through the effective proxy of the connector: its own proxy, the global proxy of the tenant, or no
 * proxy, as the proxy mode of the connector says. The test asks for the effective proxy only after the address of the
 * request is accepted, and the proxy password is read then, at the moment of the request, so a proxy password never
 * goes to a proxy for an address that the owner did not accept. The accepted addresses never apply to the proxy URL.
 * The request client sends the proxy username and the proxy password to the proxy only and zeroes the proxy password.
 * <p>
 * The request client gives the reason and the status code. It also examines the error conditions of the responses of
 * the test operation, for a {@code 2XX} response whose body came in full. The status follows from the reason and the
 * status code: no reason is {@code ok}, the reason {@code status-code} with the status code 401 or 403 is
 * {@code auth-failed}, and each other reason is {@code down}. The reason {@code proxy}, which a proxy that refuses the
 * request or that core cannot reach gives, has no status code. The time of the result is the time of the clock when the
 * response came. The connector keeps the result with the revision number of the invoker at the start of the test, in 1
 * conditional update that keeps the revision number of the connector. A connector that changed during the test keeps no
 * result, and the test still gives its result. The result holds no value, no header and no body of the external
 * system.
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

	private final RequestBuilder builder;

	private final RequestClient client;

	private final EffectiveProxyService proxies;

	private final Clock clock;

	ConnectorTestService(ConnectorService connectors, InvokerItems invokerItems, ConnectorValues values,
			RequestBuilder builder, RequestClient client, EffectiveProxyService proxies, Clock clock) {
		this.connectors = connectors;
		this.invokerItems = invokerItems;
		this.values = values;
		this.builder = builder;
		this.client = client;
		this.proxies = proxies;
		this.clock = clock;
	}

	/**
	 * Tests the connector.
	 *
	 * @param sender the OpenCelium user who tests the connector
	 * @param key    the connector key
	 * @return what the test did; core kept a result only for {@link TestRunResult.Tested}, and sent no request for each
	 *         other result
	 * @throws ResourceAccessDeniedException without a key when the access level of the sender on the connector is below
	 *                                       {@code execute}; core sends no request
	 * @throws IllegalArgumentException      when the request needs a value above a limit of the Request Builder, for
	 *                                       example a sequence of more than 100 computed items; the message holds no
	 *                                       part of a value, core sends no request and keeps no result, and nothing in
	 *                                       core handles the exception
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
		RequestPreparation preparation = builder.prepare(invoker.test().request(), requestValues.config(),
				requestValues.publicValues(), connector.addresses(), requestValues.protectedValues());
		return switch (preparation) {
			case RequestPreparation.Prepared prepared -> send(sender, connector, invoker, prepared.request());
			case RequestPreparation.NoAddress _ -> new TestRunResult.NoAddress();
			case RequestPreparation.NewAddress newAddress ->
				new TestRunResult.NewAddress(newAddress.address().text());
		};
	}

	/** Sends the request with the limits of the connector and keeps the result, if the connector is still the same. */
	private TestRunResult send(UserPrincipal sender, ConnectorForTest connector, InvokerTestParts invoker,
			PreparedRequest request) {
		RequestLimits limits = new RequestLimits(Duration.ofSeconds(connector.timeoutSeconds()),
				connector.tlsCertificateCheck(), MAX_RESPONSE_BODY_BYTES);
		Optional<RequestProxy> proxy = proxies.effectiveProxyOf(connector.proxy().mode(), connector.proxy().url(),
				connector.proxy().username(), connector.proxyPassword());
		RequestOutcome outcome = proxy.isPresent()
				? client.send(request, limits, invoker.test().responses(), proxy.get())
				: client.send(request, limits, invoker.test().responses());
		Instant testedAt = clock.instant().truncatedTo(ChronoUnit.MILLIS);
		TestResult result = new TestResult(statusOf(outcome), testedAt,
				outcome.reason() == null ? null : reasonOf(outcome.reason()), outcome.statusCode());
		connectors.keepTestResult(sender, connector, result, invoker.revision());
		return new TestRunResult.Tested(result);
	}

	private static TestStatus statusOf(RequestOutcome outcome) {
		if (outcome.reason() == null) {
			return TestStatus.OK;
		}
		boolean refusedCredentials = outcome.reason() == RequestOutcome.Reason.STATUS_CODE
				&& (outcome.statusCode() == UNAUTHORIZED || outcome.statusCode() == FORBIDDEN);
		return refusedCredentials ? TestStatus.AUTH_FAILED : TestStatus.DOWN;
	}

	private static TestReason reasonOf(RequestOutcome.Reason reason) {
		return switch (reason) {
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
