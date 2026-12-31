package io.opencelium.execution.testsupport.fixture;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.jspecify.annotations.Nullable;

import io.opencelium.common.connector.ConnectorLimits;
import io.opencelium.common.invoker.ConfigItem;
import io.opencelium.common.invoker.ErrorCondition;
import io.opencelium.common.invoker.Header;
import io.opencelium.common.invoker.Operation;
import io.opencelium.common.invoker.Pagination;
import io.opencelium.common.invoker.RefusalRule;
import io.opencelium.common.invoker.Request;
import io.opencelium.common.invoker.Response;
import io.opencelium.common.transport.ConnectorData;
import io.opencelium.execution.node.NodeConnector;
import io.opencelium.execution.request.RequestLimits;
import io.opencelium.execution.request.SharedConnector;

/**
 * The connector of an {@code operation} node, with the parts of its invoker. At the start, it has these items:
 * <ul>
 * <li>public: {@code url}, the URL of the external system; {@code team} with the value {@code blue}; {@code room} without
 * a value</li>
 * <li>protected: {@code password}, whose value the secrets of the execution give</li>
 * <li>step item: {@code token}, the text at {@code body.$.token} in the response to {@code login}</li>
 * <li>computed: {@code bearer} is <code>Bearer {token}</code>, {@code credentials} is <code>{team}:{password}</code>, and
 * {@code encodedTeam} is the Base64 form of <code>{team}:7</code></li>
 * </ul>
 * The authentication step {@code login} is <code>POST {url}/login</code> with the header
 * <code>X-Password: {password}</code>, and its response 200 is an error when the body has the field {@code error}. The
 * operation {@code getPrivate} has no error condition. The connector accepts only the address of the external system.
 */
public final class NodeConnectorFixture {

	/** 10 seconds, with the TLS certificate check, and 1 MB for the response to an authentication step. */
	public static final RequestLimits LIMITS = new RequestLimits(Duration.ofSeconds(10), true, ResponseFixture.MB);

	private static final String PUBLIC = "public";

	private static final String PRIVATE = "private";

	private final List<ConfigItem> config = new ArrayList<>();

	private final Map<String, String> publicValues = new HashMap<>();

	private List<Operation> steps = List.of(login("{url}/login"));

	private List<Response> responses = List.of(response("200"));

	private Request request = new Request("GET", "{url}/private", List.of(), List.of(), null);

	private Pagination pagination;

	private boolean hasOperation = true;

	private Set<String> acceptedAddresses;

	private RequestLimits limits = LIMITS;

	private @Nullable ConnectorLimits ofTheConnector;

	private List<RefusalRule> refusalRules = List.of();

	private NodeConnectorFixture(String system) {
		acceptedAddresses = Set.of(system);
		withPublicItem("url", system).withPublicItem("team", "blue").withPublicItem("room", null);
		config.add(new ConfigItem("password", "protected", null, null, null, null));
		withPrivateItem("token", "{#login.body.$.token}").withPrivateItem("bearer", "Bearer {token}")
			.withPrivateItem("credentials", "{team}:{password}");
		config.add(new ConfigItem("encodedTeam", PRIVATE, null, "base64", null, "{team}:7"));
	}

	/** @param system the external system as {@code scheme://host:port}, which is also its address */
	public static NodeConnectorFixture aConnector(String system) {
		return new NodeConnectorFixture(system);
	}

	/** @param url the URL of the authentication step {@code login}, with its placeholders */
	public static Operation login(String url) {
		return step("login", url, new Header("X-Password", null, "{password}"));
	}

	/** @return an authentication step {@code POST} whose response 200 is an error when the body has the field {@code error} */
	public static Operation step(String id, String url, Header... headers) {
		return new Operation(id, null, null, new Request("POST", url, List.of(), List.of(headers), null), null,
				List.of(response("200", exists("body.$.error"))));
	}

	/** @param status a status code, a range such as {@code 2XX}, or {@code default} */
	public static Response response(String status, ErrorCondition... conditions) {
		return new Response(status, null, null, List.of(conditions));
	}

	/** @return an error condition that applies when the path finds a value */
	public static ErrorCondition exists(String path) {
		return new ErrorCondition(path, true, null, null);
	}

	/**
	 * Adds a public item, or changes the value of the public item with this name.
	 *
	 * @param value the text that the connector has; {@code null} for an item without a value
	 */
	public NodeConnectorFixture withPublicItem(String name, String value) {
		if (config.stream().noneMatch(item -> item.name().equals(name))) {
			config.add(new ConfigItem(name, PUBLIC, null, null, null, null));
		}
		if (value != null) {
			publicValues.put(name, value);
		}
		return this;
	}

	/** Adds a private item: a step item when the text is 1 step reference, and else a computed item. */
	public NodeConnectorFixture withPrivateItem(String name, String text) {
		config.add(new ConfigItem(name, PRIVATE, null, null, null, text));
		return this;
	}

	/**
	 * Gives the step item a lifetime, so that a run keeps its value. At the start, no step item has one.
	 *
	 * @param seconds the number of seconds from the full response of the authentication step
	 */
	public NodeConnectorFixture withLifetime(String name, int seconds) {
		config.replaceAll(item -> item.name().equals(name)
				? new ConfigItem(name, item.access(), item.required(), item.encode(), seconds, item.value()) : item);
		return this;
	}

	/**
	 * Adds 101 computed items, 1 more than the limit of such a sequence: {@code chain1} names {@code chain2}, and so on to
	 * {@code chain101}.
	 */
	public NodeConnectorFixture withTooManyComputedItemsInSequence() {
		for (int i = 1; i <= 100; i++) {
			withPrivateItem("chain" + i, "{chain" + (i + 1) + "}");
		}
		return withPrivateItem("chain101", "end");
	}

	/** The invoker has only these authentication steps, in this order. */
	public NodeConnectorFixture withSteps(Operation... steps) {
		this.steps = List.of(steps);
		return this;
	}

	/** The operation {@code getPrivate} has only these responses. */
	public NodeConnectorFixture withResponses(Response... responses) {
		this.responses = List.of(responses);
		return this;
	}

	/** The operation {@code getPrivate} has this request, for example with the default value of a parameter. */
	public NodeConnectorFixture withRequest(Request request) {
		this.request = request;
		return this;
	}

	/** The operation {@code getPrivate} gives its list in pages; {@code null} for an operation without a pagination. */
	public NodeConnectorFixture withPagination(Pagination pagination) {
		this.pagination = pagination;
		return this;
	}

	/** The invoker does not have the operation that the node names. */
	public NodeConnectorFixture withoutOperation() {
		hasOperation = false;
		return this;
	}

	/** @param addresses each as {@code scheme://host:port} */
	public NodeConnectorFixture withAcceptedAddresses(String... addresses) {
		acceptedAddresses = Set.of(addresses);
		return this;
	}

	public NodeConnectorFixture withLimits(RequestLimits limits) {
		this.limits = limits;
		return this;
	}

	/** Only {@link #data()} has them, because a node does not know the limits of its connector. */
	public NodeConnectorFixture withConnectorLimits(ConnectorLimits limits) {
		this.ofTheConnector = limits;
		return this;
	}

	public NodeConnectorFixture withRefusalRules(RefusalRule... rules) {
		this.refusalRules = List.of(rules);
		return this;
	}

	/** @return the connector as the preparation of the node gets it */
	public NodeConnector build() {
		return new NodeConnector(shared(), hasOperation ? operation() : null, limits);
	}

	private SharedConnector shared() {
		return refusalRules.isEmpty()
				? new SharedConnector(config, steps, publicValues, acceptedAddresses)
				: new SharedConnector(config, steps, publicValues, acceptedAddresses, refusalRules);
	}

	/** @return the operation {@code getPrivate} of the invoker, as the job message has it for a node that names it */
	public Operation operation() {
		return new Operation("getPrivate", null, null, request, pagination, responses);
	}

	/** @return the connector as the job message has it, without a proxy and without a value of a protected item */
	public ConnectorData data() {
		return new ConnectorData(config, steps, publicValues, acceptedAddresses, (int) limits.timeout().toSeconds(),
				limits.tlsCertificateCheck(), null, ofTheConnector, Map.of());
	}

}
