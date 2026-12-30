package io.opencelium.execution.node;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.stream.Stream;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.MappingBuilder;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.http.Fault;
import com.github.tomakehurst.wiremock.http.MultiValue;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.common.invoker.Body;
import io.opencelium.common.invoker.Field;
import io.opencelium.common.invoker.Header;
import io.opencelium.common.invoker.Pagination;
import io.opencelium.common.invoker.Parameter;
import io.opencelium.common.invoker.Request;
import io.opencelium.execution.authentication.RunKeptValues;
import io.opencelium.execution.ocel.MissingReason;
import io.opencelium.execution.ocel.RunValues;
import io.opencelium.execution.ocel.ValueAnswer;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.path.PathLimits;
import io.opencelium.execution.request.ProxyAddress;
import io.opencelium.execution.request.RequestProxy;
import io.opencelium.execution.testsupport.fake.FakeNodeSecrets;
import io.opencelium.execution.testsupport.fake.FakeRunValues;
import io.opencelium.execution.testsupport.fake.TestProxy;
import io.opencelium.execution.testsupport.fake.TestProxy.ProxyRequest;
import io.opencelium.execution.testsupport.fixture.JsonFixture;
import io.opencelium.execution.testsupport.fixture.NodeConnectorFixture;
import io.opencelium.execution.testsupport.fixture.ResponseFixture;
import io.opencelium.execution.testsupport.fixture.RunFixture;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static io.opencelium.execution.testsupport.assertion.JsonAssertions.jsonOf;
import static io.opencelium.execution.testsupport.assertion.NodeAssertions.HIDDEN;
import static io.opencelium.execution.testsupport.assertion.NodeAssertions.assertOnlyError;
import static io.opencelium.execution.testsupport.assertion.NodeAssertions.errorsOf;
import static io.opencelium.execution.testsupport.fixture.NodeConnectorFixture.exists;
import static io.opencelium.execution.testsupport.fixture.NodeConnectorFixture.response;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.DEFAULT_MAX_PAGES;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.actionWith;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.node;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.operationOf;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.preparedOperation;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.send;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * An {@code operation} node whose operation has a pagination sends 1 request for each page, and its result is 1
 * response with the array elements of all pages. The run limits the number of the pages, and the size of all pages
 * together.
 * <p>
 * The node gives the start value, or else the invoker, also for a {@code null} in the node. For the paging kinds
 * {@code offset} and {@code page}, it is a whole number of 0 or more with 15 digits or less, or a text of 1 to 15
 * digits. Each other value is an error of its field, before the first request. Each request has the value with digits
 * only and with the JSON type of the start value. The node adds the body and the parent fields of the target that it
 * does not have. The query of the URL cannot have the target too.
 * <p>
 * For the paging kind {@code cursor}, each page gives the value of the target in the next request, and the first
 * request can have none. For the paging kind {@code link}, each page gives the URL of the next request, which replaces
 * the URL and the query parameters of the node. A cursor and a next URL are values of the external system, so no part
 * of them is a placeholder. A value that the list already used gives {@code repeated-page}. A next URL with another
 * address than the first request gives {@code next-address}, and no request goes there.
 * <p>
 * A value of the run can give the start value, or a value around the target: the body or a parent field. The object of the
 * run gets the target then, and {@code null} gets the object around it.
 * <p>
 * The authentication steps go out before the first page, and all pages use their values, also without a lifetime. After
 * the status code 401 for a value from before the page, the node sends the steps again and repeats that page 1 time. A
 * repeat is no page. A later page that fails gives the failed request of that page, without the elements before it.
 * <p>
 * The external system is a WireMock server on the loopback address. {@code GET /items} gives 5 array elements in pages
 * of 2, with the number 5 as the total, for the start values 0, 2 and 4. The connector and its step {@code login} are
 * the ones of {@link NodeConnectorFixture}, whose operation has the pagination of the test.
 */
@Timeout(60)
class NodePagingTest {

	private static final String ALIAS = "getItems_1";

	private static final String NODE = "/draft/nodes/getItems_1";

	private static final Pagination BY_OFFSET = new Pagination("offset", "startAt", null, null, null, "body.$.items",
			"body.$.total", null);

	/** Only an empty page array ends this list. */
	private static final Pagination BY_PAGE = new Pagination("page", "page", null, null, null, "body.$.items", null,
			null);

	/** Only a page without a next value ends this list. */
	private static final Pagination BY_CURSOR = cursorIn("cursor", null, null);

	/** Only a page without a next value ends this list. */
	private static final Pagination BY_LINK = new Pagination("link", null, null, null, "body.$.next", "body.$.items",
			null, null);

	private static final String FROM_0 = """
			"request": { "query": { "startAt": 0, "maxResults": 2 } }""";

	private static final String FROM_0_WITH_THE_TOKEN = """
			"request": {
			  "query": { "startAt": 0, "maxResults": 2 }, "header": { "Authorization": "Bearer {token}" }
			}""";

	private static final String WITHOUT_VALUES = "\"request\": {}";

	/** The message for a next value that is correct JSON, and that the next request cannot have at its place. */
	private static final String NOT_ACCEPTED = "The list of the node getItems_1 gives a next value that a request"
			+ " cannot have. Examine the request in the workflow and the pagination in the invoker.";

	private static final String WITH_THE_TOKEN = """
			"request": { "header": { "Authorization": "Bearer {token}" } }""";

	private static final String FROM_PAGE_1 = """
			"request": { "query": { "page": 1 } }""";

	private static final String LOGIN = "POST /login";

	/** The text for a request without a value in the target. */
	private static final String NO_TARGET = "no target";

	private static final String FIRST = "GET /items?startAt=0&maxResults=2";

	private static final String SECOND = "GET /items?startAt=2&maxResults=2";

	private static final String THIRD = "GET /items?startAt=4&maxResults=2";

	private static final StartField QUERY_FIELD = new StartField("query/startAt", offsetIn("startAt", null, null), """
			"request": { "query": { "startAt": START } }""", request -> valuesOf(request.queryParameter("startAt")));

	/** The value of this field keeps its JSON type. */
	private static final StartField JSON_FIELD = new StartField("body/paging/startAt",
			offsetIn(null, null, "paging.startAt"), """
					"request": { "body": { "paging": { "startAt": START }, "startAt": "blue" } }""",
			request -> jsonOf(fieldOf(request, "paging", "startAt")));

	/** The places of the start value. The header has another case than its target. */
	private static final List<StartField> START_FIELDS = List.of(QUERY_FIELD, JSON_FIELD,
			new StartField("header/X-Start-At", offsetIn(null, "x-start-at", null), """
					"request": { "header": { "X-Start-At": START } }""",
					request -> valuesOf(request.header("X-Start-At"))),
			new StartField("body/startAt", offsetIn(null, null, "startAt"), """
					"contentType": "application/x-www-form-urlencoded",
					"request": { "body": { "startAt": START, "paging": "blue" } }""",
					request -> valuesOf(request.formParameter("startAt"))));

	/** The target is the field {@code paging.startAt} of the body. */
	private static final Pagination IN_THE_BODY = offsetIn(null, null, "paging.startAt");

	/** The 2 forms of a JSON value that is only a value of the run: a reference and an expression. */
	private static final List<String> PLACES_OF_THE_VALUE = List.of("\"{#getTicket_1.rs.body.$.value}\"",
			"{ \"$oc_expr\": \"{#getTicket_1.rs.body.$.value}\" }");

	/** The body of each page by its start value. */
	private static final Map<String, String> PAGES = Map.of(
			"0", "{ \"startAt\": 0, \"items\": [ { \"id\": 1 }, { \"id\": 2 } ], \"total\": 5 }",
			"2", "{ \"startAt\": 2, \"items\": [ { \"id\": 3 }, { \"id\": 4 } ], \"total\": 5 }",
			"4", "{ \"startAt\": 4, \"items\": [ { \"id\": 5 } ], \"total\": 5 }");

	/** The body of the 1 response of all pages. */
	private static final String ALL_PAGES = """
			{ "startAt": 0, "total": 5,
			  "items": [ { "id": 1 }, { "id": 2 }, { "id": 3 }, { "id": 4 }, { "id": 5 } ] }""";

	private static final String REFUSED_BODY = "{ \"error\": \"the token has ended\" }";

	private static final Instant START = Instant.parse("2026-12-25T10:00:00Z");

	private static final EvaluationThreads EVALUATION_THREADS = new EvaluationThreads();

	private static WireMockServer externalSystem;

	private final NodeAction action = actionWith(EVALUATION_THREADS);

	private final AtomicReference<Instant> now = new AtomicReference<>(START);

	/** The kept values of the connector in the run of the test. */
	private final RunKeptValues kept = new RunKeptValues(now::get);

	private final String token = "Token-" + UUID.randomUUID();

	private final String secondToken = "Second-" + UUID.randomUUID();

	private final String thirdToken = "Third-" + UUID.randomUUID();

	private final FakeNodeSecrets secrets = FakeNodeSecrets.withProtectedValue("password",
			"Password-" + UUID.randomUUID());

	@BeforeAll
	static void startTheExternalSystem() {
		externalSystem = new WireMockServer(options().bindAddress("127.0.0.1").dynamicPort());
		externalSystem.start();
	}

	@AfterAll
	static void stopTheExternalSystem() {
		externalSystem.stop();
		EVALUATION_THREADS.close();
	}

	@BeforeEach
	void forgetTheRequestsAndAnswerThePages() {
		externalSystem.resetAll();
		PAGES.forEach((start, body) -> answerStart(start, json(200, body)));
	}

	/** The external system gives the status code 206 until the last page, and each page has its own request ID. */
	@Test
	void sendGives1ResponseWithTheElementsOfAllPagesWhenThePagingKindIsOffset() {
		answerStart("0", json(206, PAGES.get("0")).withHeader("X-Request-Id", "r-1"));
		answerStart("2", json(206, PAGES.get("2")).withHeader("X-Request-Id", "r-2"));
		answerStart("4", json(200, PAGES.get("4")).withHeader("X-Request-Id", "r-3"));

		NodeResult.Done done = assertInstanceOf(NodeResult.Done.class, execute(FROM_0, aConnector()));

		assertEquals(List.of(FIRST, SECOND, THIRD), requestsAtTheExternalSystem());
		assertAll(() -> assertEquals(JsonFixture.valueOf(ALL_PAGES), JsonFixture.valueOf(done.response().body())),
				() -> assertEquals(200, done.response().statusCode()),
				() -> assertEquals(List.of("r-3"), done.response().headers().get("X-Request-Id")),
				() -> assertEquals(List.of("application/json"), done.response().headers().get("Content-Type")));
	}

	/** The response gives no total number, so a page that is smaller than the pages before it does not end the list. */
	@Test
	void sendSendsRequestsUntilAnEmptyPageWhenThePagingKindIsPageAndTheResponseHasNoTotal() {
		answer4PagesOfWhichTheLastIsEmpty();

		NodeResult result = execute(FROM_PAGE_1, aConnector().withPagination(BY_PAGE));

		assertEquals(List.of(1, 2, 3, 4, 5), itemsOf(result));
		assertEquals(List.of("GET /items?page=1", "GET /items?page=2", "GET /items?page=3", "GET /items?page=4"),
				requestsAtTheExternalSystem());
	}

	@Test
	void sendSendsNoRequestAfterTheLastElementWhenTheTotalIsAMultipleOfThePageSize() {
		answerStart("0", json(200, "{ \"items\": [ 1, 2 ], \"total\": 4 }"));
		answerStart("2", json(200, "{ \"items\": [ 3, 4 ], \"total\": 4 }"));

		NodeResult result = execute(FROM_0, aConnector());

		assertEquals(List.of(1, 2, 3, 4), itemsOf(result));
		assertEquals(List.of(FIRST, SECOND), requestsAtTheExternalSystem());
	}

	/** The status code 204 has no body and no media type, and a later node reads the 1 response as JSON. */
	@Test
	void sendGivesTheElementsAndTheContentTypeOfTheEarlierPagesWhenALaterPageHasNoBody() {
		answerPage("1", json(200, "{ \"items\": [ 1, 2 ] }"));
		answerPage("2", aResponse().withStatus(204));

		NodeResult result = execute(FROM_PAGE_1, aConnector().withPagination(BY_PAGE));

		assertEquals(List.of(1, 2), itemsOf(result));
		assertResponse(204, "application/json", result);
		assertEquals(List.of("GET /items?page=1", "GET /items?page=2"), requestsAtTheExternalSystem());
	}

	@Test
	void sendGivesTheContentTypeOfTheFirstPageWhenTheLastPageHasAnotherJsonMediaType() {
		answerStart("0", json(206, "{ \"items\": [ 1, 2 ], \"total\": 3 }"));
		answerStart("2", aResponse().withStatus(200)
			.withHeader("Content-Type", "application/vnd.items+json")
			.withBody("{ \"items\": [ 3 ], \"total\": 3 }"));

		NodeResult result = execute(FROM_0, aConnector());

		assertEquals(List.of(1, 2, 3), itemsOf(result));
		assertResponse(200, "application/json", result);
	}

	/** Each execution of a prepared node starts at the start value again. */
	@Test
	void sendGivesTheSameResponseWhenAPreparedNodeExecutes2Times() {
		PreparedNode prepared = prepared(FROM_0, aConnector(), RunFixture.DEFAULT_LIMITS, DEFAULT_MAX_PAGES);

		NodeResult first = send(action, prepared, List.of(0), kept, secrets);
		NodeResult second = send(action, prepared, List.of(1), kept, secrets);

		assertAllItems(first);
		assertAllItems(second);
		assertEquals(List.of(FIRST, SECOND, THIRD, FIRST, SECOND, THIRD), requestsAtTheExternalSystem());
	}

	/**
	 * The external system gives 3 pages in their order, whatever the requests have. The item {@code first} has the value
	 * 0. A node without a start value uses the one of the invoker.
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("targets")
	void sendPutsEachNextValueIntoTheTargetWhenTheNodeOrTheInvokerGivesTheStartValue(String description,
			Pagination pagination, Request request, String fields, Function<LoggedRequest, ?> target,
			List<?> expected) {
		answerInOrder(PAGES.get("0"), PAGES.get("2"), PAGES.get("4"));
		NodeConnector connector = aConnector().withPagination(pagination)
			.withRequest(request)
			.withPublicItem("first", "0")
			.build();
		PreparedNode prepared = preparedOperation(action,
				node(ALIAS, operationOf("POST", systemUrl() + "/items", fields), connector));

		NodeResult result = send(action, prepared, List.of(), kept, secrets);

		assertAllItems(result);
		assertEquals(expected, requests().stream().map(target).toList());
	}

	/**
	 * Each argument: a description, the pagination, the request of the operation of the invoker, the other fields of
	 * the node, the reader of the target, and the target in each request. A number in a JSON body stays a number.
	 */
	static Stream<Arguments> targets() {
		Request without = new Request("POST", "{url}/items", List.of(), List.of(), null);
		Pagination parameter = offsetIn("startAt", null, null);
		Pagination header = offsetIn(null, "x-start-at", null);
		Pagination field = offsetIn(null, null, "paging.startAt");
		Function<LoggedRequest, String> ofTheParameter = request -> valuesOf(request.queryParameter("startAt"));
		Function<LoggedRequest, String> ofTheHeader = request -> valuesOf(request.header("X-Start-At"));
		Function<LoggedRequest, Object> ofTheBody = request -> JsonFixture.valueOf(textOf(request));
		Function<LoggedRequest, String> ofTheForm = NodePagingTest::textOf;
		Function<LoggedRequest, Object> ofTheField = request -> fieldOf(request, "paging", "startAt");
		return Stream.of(
				arguments("a query parameter that is a text", parameter, without, """
						"request": { "query": { "startAt": "0" } }""", ofTheParameter, List.of("0", "2", "4")),
				arguments("a query parameter with a placeholder", parameter, without, """
						"request": { "query": { "startAt": "{first}" } }""", ofTheParameter, List.of("0", "2", "4")),
				arguments("a header whose name has another case", header, without, """
						"request": { "header": { "X-Start-At": 0 } }""", ofTheHeader, List.of("0", "2", "4")),
				arguments("a field of the body", offsetIn(null, null, "startAt"), without, """
						"request": { "body": { "startAt": 0, "filter": "new" } }""", ofTheBody,
						List.of(Map.of("startAt", 0, "filter", "new"), Map.of("startAt", 2, "filter", "new"),
								Map.of("startAt", 4, "filter", "new"))),
				arguments("a field of the body that is a text", offsetIn(null, null, "startAt"), without, """
						"request": { "body": { "startAt": "0", "filter": "new" } }""", ofTheBody,
						List.of(Map.of("startAt", "0", "filter", "new"), Map.of("startAt", "2", "filter", "new"),
								Map.of("startAt", "4", "filter", "new"))),
				arguments("a field of the body with a placeholder, which gives a text", field, without, """
						"request": { "body": { "paging": { "startAt": "{first}" } } }""", ofTheField,
						List.of("0", "2", "4")),
				arguments("a field in another field of the body", field, without, """
						"request": { "body": { "paging": { "startAt": 0, "count": 2 }, "startAt": 7 } }""", ofTheBody,
						List.of(Map.of("paging", Map.of("startAt", 0, "count", 2), "startAt", 7),
								Map.of("paging", Map.of("startAt", 2, "count", 2), "startAt", 7),
								Map.of("paging", Map.of("startAt", 4, "count", 2), "startAt", 7))),
				arguments("a field of a form", offsetIn(null, null, "startAt"), without, """
						"contentType": "application/x-www-form-urlencoded",
						"request": { "body": { "startAt": 0, "state": "new" } }""", ofTheForm,
						List.of("startAt=0&state=new", "startAt=2&state=new", "startAt=4&state=new")),
				arguments("a query parameter of the invoker", parameter, withStartAtInTheQuery(BigDecimal.ZERO), """
						"request": { "query": { "maxResults": 2 } }""", ofTheParameter, List.of("0", "2", "4")),
				arguments("a header of the invoker", header,
						new Request("POST", "{url}/items", List.of(),
								List.of(new Header("X-Start-At", null, "0")), null),
						"\"request\": {}", ofTheHeader, List.of("0", "2", "4")),
				arguments("a field of the body of the invoker", field,
						withStartAtInTheBody("integer", BigDecimal.ZERO), """
						"request": { "body": { "paging": { "count": 2 } } }""", ofTheField, List.of(0, 2, 4)),
				arguments("a field of the body of the invoker without a type, which gives a text", field,
						withStartAtInTheBody(null, "0"), """
						"request": { "body": { "paging": { "count": 2 } } }""", ofTheField, List.of("0", "2", "4")),
				arguments("a field of the body of the invoker whose parent field is not in the node", field,
						withStartAtInTheBody("integer", BigDecimal.ZERO), """
						"request": { "body": { "filter": "new" } }""", ofTheField, List.of(0, 2, 4)),
				arguments("a query parameter of the invoker, and null in the node", parameter,
						withStartAtInTheQuery(BigDecimal.ZERO), """
						"request": { "query": { "startAt": null } }""", ofTheParameter, List.of("0", "2", "4")),
				arguments("a header of the invoker, and null in the node", header,
						new Request("POST", "{url}/items", List.of(),
								List.of(new Header("X-Start-At", null, "0")), null), """
						"request": { "header": { "x-start-at": null } }""", ofTheHeader, List.of("0", "2", "4")),
				arguments("a field of the body of the invoker, and null in the node", field,
						withStartAtInTheBody("integer", BigDecimal.ZERO), """
						"request": { "body": { "paging": { "startAt": null } } }""", ofTheField, List.of(0, 2, 4)));
	}

	/** The start value of the invoker is 0. The question mark permits a missing value, which is {@code null} too. */
	@ParameterizedTest(name = "{0}: {1}")
	@MethodSource("startValuesWithoutAValue")
	void sendStartsAtTheValueOfTheInvokerWhenTheStartValueOfTheRunIsNull(StartField field, ValueAnswer answer,
			Request request) {
		answerInOrder(PAGES.get("0"), PAGES.get("2"), PAGES.get("4"));

		NodeResult result = execute("{url}/items", field.fieldsWith("\"{#getTicket_1.rs.body.$.start?}\""),
				aConnector().withPagination(field.pagination()).withRequest(request),
				new FakeRunValues().withAnswer("{#getTicket_1.rs.body.$.start?}", answer));

		assertAllItems(result);
		assertEquals(List.of("0", "2", "4"), requests().stream().map(field.reader()).toList());
	}

	/** Each argument: the place of the start value, the answer of the run, and the request of the invoker. */
	static Stream<Arguments> startValuesWithoutAValue() {
		return Stream.of(new ValueAnswer.Missing(MissingReason.NO_PLACE), new ValueAnswer.Value(null, false))
			.flatMap(answer -> Stream.of(arguments(QUERY_FIELD, answer, withStartAtInTheQuery(BigDecimal.ZERO)),
					arguments(JSON_FIELD, answer, withStartAtInTheBody("integer", BigDecimal.ZERO))));
	}

	/**
	 * A field of a form does not accept {@code null} from a reference without a question mark. Without this error, the list
	 * would start at another place and nobody would know it. The item {@code mediaType} is a form, which only the send
	 * knows.
	 */
	@ParameterizedTest(name = "{0} in {1}")
	@MethodSource("startValuesOfAForm")
	void sendGivesWrongTypeAndSendsNoRequestWhenTheStartValueInAFormIsNullOfTheRun(String name, String contentType,
			Pagination pagination) {
		Field startAt = new Field("startAt", null, "integer", null, null, null, null, null, BigDecimal.ZERO);

		NodeResult result = execute("{url}/items", """
				"contentType": "%s",
				"request": { "body": { "state": "new", "%s": "{#getTicket_1.rs.body.$.value}" } }"""
			.formatted(contentType, name),
				aConnector().withPagination(pagination)
					.withPublicItem("mediaType", "application/x-www-form-urlencoded")
					.withRequest(new Request("POST", "{url}/items", List.of(), List.of(),
							new Body("application/x-www-form-urlencoded", "object", null, List.of(startAt), null))),
				aValue(null));

		assertOnlyError(NODE + "/request/body/" + name, NodeErrorCode.WRONG_TYPE, result);
		assertEquals(List.of(37), errorsOf(result).getFirst().round());
		assertEquals(List.of(), requestsAtTheExternalSystem());
	}

	/** Each argument: the field that is the target or has it inside, the media type of the node, and the pagination. */
	static Stream<Arguments> startValuesOfAForm() {
		return Stream.of("application/x-www-form-urlencoded", "{mediaType}")
			.flatMap(contentType -> Stream.of(arguments("after", contentType, cursorIn(null, null, "after")),
					arguments("paging", contentType, cursorIn(null, null, "paging.after")),
					arguments("startAt", contentType, offsetIn(null, null, "startAt"))));
	}

	/** A value of a JSON body accepts each {@code null}, so the start value 0 comes from the invoker. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "application/json", "{mediaType}" })
	void sendStartsAtTheValueOfTheInvokerWhenTheStartValueInAJsonBodyIsNullOfTheRun(String contentType) {
		answerInOrder(PAGES.get("0"), PAGES.get("2"), PAGES.get("4"));

		NodeResult result = execute("{url}/items", """
				"contentType": "%s",
				"request": { "body": { "paging": { "startAt": "{#getTicket_1.rs.body.$.value}" } } }"""
			.formatted(contentType),
				aConnector().withPagination(IN_THE_BODY)
					.withPublicItem("mediaType", "application/json")
					.withRequest(withStartAtInTheBody("integer", BigDecimal.ZERO)),
				aValue(null));

		assertAllItems(result);
		assertEquals(List.of(0, 2, 4), requests().stream().map(request -> fieldOf(request, "paging", "startAt")).toList());
	}

	/** The invoker gives no cursor too, and only the first page can give the next one. */
	@Test
	void sendSendsTheFirstRequestWithoutTheTargetWhenTheCursorOfTheRunIsNull() {
		answerInOrder(page("1, 2", "c2"), page("3", null));

		NodeResult result = execute("{url}/items", """
				"request": { "query": { "cursor": "{#getTicket_1.rs.body.$.start?}" } }""",
				aConnector().withPagination(BY_CURSOR),
				new FakeRunValues().withMissing("{#getTicket_1.rs.body.$.start?}", MissingReason.NO_PLACE));

		assertEquals(List.of(1, 2, 3), itemsOf(result));
		assertEquals(List.of("POST /items", "POST /items?cursor=c2"), requestsAtTheExternalSystem());
	}

	/** The login of the connector gives the item {@code token}. No part of the node needs it. */
	@Test
	void sendSendsTheTextWithoutALoginWhenTheCursorOfTheRunHasTheFormOfAPlaceholder() {
		answerInOrder(page("1, 2", "c2"), page("3", null));

		NodeResult result = execute("{url}/items", """
				"request": { "query": { "cursor": "{#getTicket_1.rs.body.$.value}" } }""",
				aConnector().withPagination(BY_CURSOR), aValue("{token}"));

		assertEquals(List.of(1, 2, 3), itemsOf(result));
		assertEquals(List.of("POST /items?cursor=%7Btoken%7D", "POST /items?cursor=c2"),
				requestsAtTheExternalSystem());
	}

	/** The login of the connector gives the item {@code token}. No part of the node needs it. */
	@Test
	void sendSendsTheTextWithoutALoginWhenTheCursorOfTheRunInTheBodyHasTheFormOfAPlaceholder() {
		answerInOrder(page("1, 2", "c2"), page("3", null));

		NodeResult result = execute("{url}/items", """
				"request": { "body": { "variables": { "after": "{#getTicket_1.rs.body.$.value}" } } }""",
				aConnector().withPagination(cursorIn(null, null, "variables.after")), aValue("{token}"));

		assertEquals(List.of(1, 2, 3), itemsOf(result));
		assertEquals(List.of("POST /items", "POST /items"), requestsAtTheExternalSystem());
		assertEquals(List.of("{token}", "c2"),
				requests().stream().map(request -> fieldOf(request, "variables", "after")).toList());
	}

	/** The start value of the invoker is 0. */
	@Test
	void sendStartsAtTheValueOfTheNodeWhenTheInvokerHasAnotherStartValue() {
		answerStart("3", json(200, "{ \"items\": [ 4 ], \"total\": 5 }"));
		answerStart("4", json(200, "{ \"items\": [ 5 ], \"total\": 5 }"));

		NodeResult result = execute("""
				"request": { "query": { "startAt": 3, "maxResults": 2 } }""",
				aConnector().withRequest(withStartAtInTheQuery(BigDecimal.ZERO)));

		assertEquals(List.of(4, 5), itemsOf(result));
		assertEquals(List.of("GET /items?startAt=3&maxResults=2", THIRD), requestsAtTheExternalSystem());
	}

	/** The next value has 16 digits, and it is a JSON number without a fraction and without an exponent. */
	@Test
	void sendSendsTheNextValueWithEachDigitWhenTheStartValueIsTheHighestOne() {
		answerInOrder("{ \"items\": [ 1, 2 ] }", "{ \"items\": [] }");
		PreparedNode prepared = preparedOperation(action, node(ALIAS, operationOf("POST", systemUrl() + "/items", """
				"request": { "body": { "startAt": 999999999999999 } }"""),
				aConnector().withPagination(offsetIn(null, null, "startAt")).build()));

		NodeResult result = send(action, prepared, List.of(), kept, secrets);

		assertEquals(List.of(1, 2), itemsOf(result));
		assertEquals(List.of("{\"startAt\":999999999999999}", "{\"startAt\":1000000000000001}"),
				requests().stream().map(request -> textOf(request).replace(" ", "")).toList());
	}

	/** The field is fixed, so the preparation finds the error. */
	@ParameterizedTest(name = "{0} is {1}")
	@MethodSource("incorrectStartValues")
	void prepareGivesTheErrorOfTheFieldWhenTheStartValueIsIncorrect(StartField field, String value,
			NodeErrorCode code) {
		NodePreparationResult result = action.prepare(node(ALIAS,
				operationOf("POST", systemUrl() + "/items", field.fieldsWith(value)),
				aConnector().withPagination(field.pagination()).build()));

		assertOnlyError(NODE + "/request/" + field.path(), code, result);
		assertEquals(List.of(), requestsAtTheExternalSystem());
	}

	/** Each argument: the place of the start value, its JSON value and the code. */
	static Stream<Arguments> incorrectStartValues() {
		return START_FIELDS.stream()
			.flatMap(field -> Stream.of(arguments(field, "\"abc\"", NodeErrorCode.INCORRECT_VALUE),
					arguments(field, "\"hidden4711\"", NodeErrorCode.INCORRECT_VALUE),
					arguments(field, "\"\"", NodeErrorCode.INCORRECT_VALUE),
					arguments(field, "-1", NodeErrorCode.INCORRECT_VALUE),
					arguments(field, "\"-1\"", NodeErrorCode.INCORRECT_VALUE),
					arguments(field, "1.5", NodeErrorCode.INCORRECT_VALUE),
					arguments(field, "\"1.5\"", NodeErrorCode.INCORRECT_VALUE),
					arguments(field, "1000000000000000", NodeErrorCode.INCORRECT_VALUE),
					arguments(field, "\"1000000000000000\"", NodeErrorCode.INCORRECT_VALUE),
					arguments(field, "1E15", NodeErrorCode.INCORRECT_VALUE),
					arguments(field, "1E+999999999", NodeErrorCode.INCORRECT_VALUE),
					arguments(field, "\"1.0\"", NodeErrorCode.INCORRECT_VALUE),
					arguments(field, "\"1E1\"", NodeErrorCode.INCORRECT_VALUE),
					arguments(field, "\"+5\"", NodeErrorCode.INCORRECT_VALUE),
					arguments(field, "\" 5\"", NodeErrorCode.INCORRECT_VALUE),
					arguments(field, "true", NodeErrorCode.WRONG_TYPE),
					arguments(field, "[ 0 ]", NodeErrorCode.WRONG_TYPE),
					arguments(field, "{ \"value\": \"hidden4711\" }", NodeErrorCode.WRONG_TYPE)));
	}

	/** Only the send knows the value of the item {@code first}. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("startFields")
	void sendGivesTheErrorOfTheFieldAndSendsNoRequestWhenTheItemOfTheStartValueIsNoNumber(StartField field) {
		PreparedNode prepared = preparedOperation(action, node(ALIAS,
				operationOf("POST", systemUrl() + "/items", field.fieldsWith("\"{first}\"")),
				aConnector().withPagination(field.pagination()).withPublicItem("first", "hidden4711").build()));

		NodeResult result = send(action, prepared, List.of(), kept, secrets);

		assertOnlyError(NODE + "/request/" + field.path(), NodeErrorCode.INCORRECT_VALUE,
				assertInstanceOf(IncorrectNode.class, result));
		assertEquals(List.of(), requestsAtTheExternalSystem());
	}

	static Stream<StartField> startFields() {
		return START_FIELDS.stream();
	}

	/** Some external systems do not accept {@code 1.0} as a whole number, so the first request has digits only too. */
	@ParameterizedTest(name = "{0} is {1}")
	@MethodSource("otherFormsOfAStartValue")
	void sendPutsDigitsOnlyIntoEachRequestWhenTheStartValueHasAnotherForm(StartField field, String value,
			String first, String next) {
		answerInOrder("{ \"items\": [ 1, 2 ] }", "{ \"items\": [] }");

		NodeResult result = execute("{url}/items", field.fieldsWith(value),
				aConnector().withPagination(field.pagination()));

		assertEquals(List.of(1, 2), itemsOf(result));
		assertEquals(List.of(first, next), requests().stream().map(field.reader()).toList());
	}

	/** Each argument: the place of the start value, its JSON value, and the target in the 2 requests. */
	static Stream<Arguments> otherFormsOfAStartValue() {
		return Stream.concat(
				START_FIELDS.stream()
					.flatMap(field -> Stream.of(arguments(field, "1.0", "1", "3"), arguments(field, "1E1", "10", "12"))),
				Stream.of(arguments(QUERY_FIELD, "\"007\"", "7", "9"),
						arguments(JSON_FIELD, "\"007\"", "\"7\"", "\"9\"")));
	}

	/** The value has 16 digits, and the node has no such field. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("invokersWithTooManyDigits")
	void prepareGivesIncorrectValueAtTheTargetWhenTheStartValueOfTheInvokerHasTooManyDigits(String place,
			Pagination pagination, Request request) {
		NodePreparationResult result = prepare("{url}/items", "\"request\": {}",
				aConnector().withPagination(pagination).withRequest(request));

		assertOnlyError(NODE + "/request/" + place, NodeErrorCode.INCORRECT_VALUE, result);
		assertEquals(List.of(), requestsAtTheExternalSystem());
	}

	/** Each argument: the path of the target in the node, the pagination, and the request of the invoker. */
	static Stream<Arguments> invokersWithTooManyDigits() {
		return Stream.of(
				arguments("query/startAt", offsetIn("startAt", null, null),
						withStartAtInTheQuery(new BigDecimal("1000000000000000"))),
				arguments("header/X-Start-At", offsetIn(null, "X-Start-At", null), new Request("POST", "{url}/items",
						List.of(), List.of(new Header("X-Start-At", null, "1000000000000000")), null)),
				arguments("body/paging/startAt", IN_THE_BODY,
						withStartAtInTheBody("integer", new BigDecimal("1000000000000000"))));
	}

	/**
	 * The start value 0 comes from the invoker. A body without a media type of the node is JSON, also a body that the
	 * engine adds.
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("nodesWithoutAParentOfTheTarget")
	void sendAddsTheBodyAndTheParentFieldToEachRequestWhenTheNodeDoesNotHaveThem(String description, String fields,
			List<Map<String, ?>> expected) {
		answerInOrder(PAGES.get("0"), PAGES.get("2"), PAGES.get("4"));

		NodeResult result = execute("{url}/items", fields, aConnector().withPagination(IN_THE_BODY)
			.withRequest(withStartAtInTheBody("integer", BigDecimal.ZERO)));

		assertAllItems(result);
		assertEquals(expected, requests().stream().map(request -> JsonFixture.valueOf(textOf(request))).toList());
		assertEquals(List.of("application/json", "application/json", "application/json"),
				requests().stream().map(request -> valuesOf(request.header("Content-Type"))).toList());
	}

	/** Each argument: a description, the other fields of the node, and the body of each request. */
	static Stream<Arguments> nodesWithoutAParentOfTheTarget() {
		List<Map<String, ?>> onlyTheTarget = List.of(Map.of("paging", Map.of("startAt", 0)),
				Map.of("paging", Map.of("startAt", 2)), Map.of("paging", Map.of("startAt", 4)));
		return Stream.of(arguments("no body", "\"request\": {}", onlyTheTarget),
				arguments("null as the body", "\"request\": { \"body\": null }", onlyTheTarget),
				arguments("an empty body", "\"request\": { \"body\": {} }", onlyTheTarget),
				arguments("null as the parent field", """
						"request": { "body": { "paging": null, "filter": "new" } }""",
						List.of(Map.of("paging", Map.of("startAt", 0), "filter", "new"),
								Map.of("paging", Map.of("startAt", 2), "filter", "new"),
								Map.of("paging", Map.of("startAt", 4), "filter", "new"))));
	}

	/** The start value 0 comes from the invoker. The fill knows the object, so only then the target has its place. */
	@ParameterizedTest(name = "{0} with the value {1}")
	@MethodSource("parentsFromTheRun")
	void sendPutsTheTargetIntoTheValueOfTheRunWhenTheParentOfTheTargetIsOnly1ReferenceOr1Expression(String body,
			String value, String expected) {
		answerInOrder(PAGES.get("0"), PAGES.get("2"), PAGES.get("4"));

		NodeResult result = execute("{url}/items", "\"request\": { \"body\": " + body + " }", aConnector()
			.withPagination(IN_THE_BODY)
			.withRequest(withStartAtInTheBody("integer", BigDecimal.ZERO)), aValue(JsonFixture.valueOf(value)));

		assertAllItems(result);
		assertEquals(Stream.of("0", "2", "4").map(start -> JsonFixture.valueOf(expected.replace("START", start))).toList(),
				requests().stream().map(request -> JsonFixture.valueOf(textOf(request))).toList());
	}

	/** Each argument: the body of the node, the value of the run as JSON, and the body of each request. */
	static Stream<Arguments> parentsFromTheRun() {
		String onlyTheTarget = "{ \"paging\": { \"startAt\": START } }";
		return PLACES_OF_THE_VALUE.stream()
			.flatMap(place -> Stream.of(
					arguments(place, "{ \"filter\": \"new\" }",
							"{ \"filter\": \"new\", \"paging\": { \"startAt\": START } }"),
					arguments(place, "{ \"filter\": \"new\", \"paging\": { \"count\": 2 } }",
							"{ \"filter\": \"new\", \"paging\": { \"count\": 2, \"startAt\": START } }"),
					arguments(place, "null", onlyTheTarget),
					arguments("{ \"id\": 7, \"paging\": " + place + " }", "{ \"count\": 2 }",
							"{ \"id\": 7, \"paging\": { \"count\": 2, \"startAt\": START } }"),
					arguments("{ \"id\": 7, \"paging\": " + place + " }", "null",
							"{ \"id\": 7, \"paging\": { \"startAt\": START } }")));
	}

	/** The pagination opens the object of the run, but its names stay values of an external system. */
	@Test
	void fillGivesTheErrorAtTheBodyWithoutTheNameWhenAFieldNextToTheTargetIsIncorrect() {
		NodeResult result = execute("{url}/items", """
				"contentType": "application/x-www-form-urlencoded",
				"request": { "body": "{#getTicket_1.rs.body.$.value}" }""",
				aConnector().withPagination(offsetIn(null, null, "startAt")),
				aValue(Map.of("startAt", 0, "hidden4711", Map.of("id", 7))));

		assertOnlyError(NODE + "/request/body", NodeErrorCode.WRONG_TYPE, result);
		assertEquals(List.of(), requestsAtTheExternalSystem());
	}

	/** A later node reads the request of the workflow, and the start value 0 comes from the invoker. */
	@Test
	void sendGivesTheFilledRequestWithoutTheStartValueWhenItComesFromTheInvoker() {
		answerInOrder(PAGES.get("0"), PAGES.get("2"), PAGES.get("4"));

		NodeResult result = execute("{url}/items", "\"request\": { \"query\": { \"state\": \"new\" } }",
				aConnector().withRequest(withStartAtInTheQuery(BigDecimal.ZERO)));

		assertAllItems(result);
		assertEquals(Map.of("query", Map.of("state", "new")),
				assertInstanceOf(NodeResult.Done.class, result).filledRequest().parts());
	}

	/** The body of the run is a value of the node, so its start value comes before the 0 of the invoker. */
	@Test
	void sendStartsAtTheValueOfTheRunWhenTheFullBodyOfTheRunHasTheStartValue() {
		answerInOrder(PAGES.get("2"), PAGES.get("4"));

		NodeResult result = execute("{url}/items", """
				"request": { "body": "{#getTicket_1.rs.body.$.value}" }""", aConnector().withPagination(IN_THE_BODY)
			.withRequest(withStartAtInTheBody("integer", BigDecimal.ZERO)),
				aValue(Map.of("paging", Map.of("startAt", 2))));

		assertEquals(List.of(3, 4, 5), idsOf(result));
		assertEquals(List.of(Map.of("paging", Map.of("startAt", 2)), Map.of("paging", Map.of("startAt", 4))),
				requests().stream().map(request -> JsonFixture.valueOf(textOf(request))).toList());
	}

	/** The target has no place in a list, whatever the elements are. */
	@ParameterizedTest(name = "{1}")
	@MethodSource("parentsThatAreAListInTheRun")
	void fillGivesWrongTypeAtTheParentOfTheTargetWhenTheRunGivesAList(String place, String body) {
		NodeResult result = execute("{url}/items", "\"request\": { \"body\": " + body + " }", aConnector()
			.withPagination(IN_THE_BODY)
			.withRequest(withStartAtInTheBody("integer", BigDecimal.ZERO)),
				aValue(List.of(Map.of("startAt", "hidden4711"))));

		assertOnlyError(NODE + "/request/" + place, NodeErrorCode.WRONG_TYPE, result);
		assertEquals(List.of(37), errorsOf(result).getFirst().round());
		assertEquals(List.of(), requestsAtTheExternalSystem());
	}

	/** Each argument: the path of the incorrect field, and the body of the node. */
	static Stream<Arguments> parentsThatAreAListInTheRun() {
		return PLACES_OF_THE_VALUE.stream()
			.flatMap(place -> Stream.of(arguments("body", place),
					arguments("body/paging", "{ \"id\": 7, \"paging\": " + place + " }")));
	}

	/** The target has no place in a value that is no object. */
	@ParameterizedTest(name = "{1}")
	@MethodSource("parentsThatAreNoObject")
	void prepareGivesWrongTypeAtTheParentOfTheTargetWhenItIsNoObject(String place, String body) {
		NodePreparationResult result = prepare("{url}/items", "\"request\": { \"body\": " + body + " }", aConnector()
			.withPagination(IN_THE_BODY)
			.withRequest(withStartAtInTheBody("integer", BigDecimal.ZERO)));

		assertOnlyError(NODE + "/request/" + place, NodeErrorCode.WRONG_TYPE, result);
		assertEquals(List.of(), requestsAtTheExternalSystem());
	}

	/** Each argument: the path of the incorrect field, and the body of the node. */
	static Stream<Arguments> parentsThatAreNoObject() {
		return Stream.of(arguments("body/paging", "{ \"paging\": 7 }"),
				arguments("body/paging", "{ \"paging\": \"hidden4711\" }"),
				arguments("body/paging", "{ \"paging\": [ { \"startAt\": \"hidden4711\" } ] }"),
				arguments("body", "[ { \"paging\": { \"startAt\": \"hidden4711\" } } ]"),
				arguments("body", "\"hidden4711\""), arguments("body", "7"));
	}

	/**
	 * The external system could read the value of the URL for each page, and the list would repeat its elements. The item
	 * {@code name} has the value {@code startAt}.
	 */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "{url}/items?startAt=0", "{url}/items?start%41t=0", "{url}/items?maxResults=2&startAt=0",
			"{url}/items?startAt", "{url}/items?{name}=0" })
	void sendGivesIncorrectValueAtTheUrlAndSendsNoRequestWhenTheQueryOfTheUrlHasTheTarget(String url) {
		NodeResult result = execute(url, QUERY_FIELD.fieldsWith("0"),
				aConnector().withPagination(QUERY_FIELD.pagination()).withPublicItem("name", "startAt"));

		assertOnlyError(NODE + "/url", NodeErrorCode.INCORRECT_VALUE, assertInstanceOf(IncorrectNode.class, result));
		assertEquals(List.of(), requestsAtTheExternalSystem());
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "startAt=0", "start%41t=0", "maxResults=2&startAt=0" })
	void sendGivesIncorrectValueAtTheUrlAndSendsNoRequestWhenAValueOfTheRunGivesTheUrlTheTarget(String value) {
		NodeResult result = execute("{url}/items?{#getTicket_1.rs.body.$.value}", QUERY_FIELD.fieldsWith("0"),
				aConnector().withPagination(QUERY_FIELD.pagination()), aValue(value));

		assertOnlyError(NODE + "/url", NodeErrorCode.INCORRECT_VALUE, result);
		assertEquals(List.of(37), errorsOf(result).getFirst().round());
		assertEquals(List.of(), requestsAtTheExternalSystem());
	}

	/** This URL has no placeholder, so the preparation finds the error. */
	@Test
	void prepareGivesIncorrectValueAtTheUrlWhenTheQueryOfAFixedUrlHasTheTarget() {
		NodePreparationResult result = prepare(systemUrl() + "/items?startAt=0", QUERY_FIELD.fieldsWith("0"),
				aConnector().withPagination(QUERY_FIELD.pagination()));

		assertOnlyError(NODE + "/url", NodeErrorCode.INCORRECT_VALUE, result);
		assertEquals(List.of(), requestsAtTheExternalSystem());
	}

	@ParameterizedTest(name = "{0} with the target {1}")
	@MethodSource("urlsWithAnotherParameter")
	void sendGivesAllPagesWhenTheQueryOfTheUrlHasNoTarget(String url, StartField field, List<String> expected) {
		answerInOrder(PAGES.get("0"), PAGES.get("2"), PAGES.get("4"));

		NodeResult result = execute(url, field.fieldsWith("0"), aConnector().withPagination(field.pagination()));

		assertAllItems(result);
		assertEquals(expected, requestsAtTheExternalSystem());
		assertEquals(List.of("0", "2", "4"), requests().stream().map(field.reader()).toList());
	}

	/** Each argument: the URL of the node, the place of the start value, and the requests. */
	static Stream<Arguments> urlsWithAnotherParameter() {
		return Stream.concat(
				Stream.of(arguments("{url}/items?maxResults=2", QUERY_FIELD,
						List.of("POST /items?maxResults=2&startAt=0", "POST /items?maxResults=2&startAt=2",
								"POST /items?maxResults=2&startAt=4"))),
				START_FIELDS.stream()
					.filter(field -> field != QUERY_FIELD)
					.map(field -> arguments("{url}/items?startAt=7&x-start-at=7", field,
							List.of("POST /items?startAt=7&x-start-at=7", "POST /items?startAt=7&x-start-at=7",
									"POST /items?startAt=7&x-start-at=7"))));
	}

	/**
	 * The header {@code Content-Type} and the form have 10,485,760 characters in the first request, the most that a request
	 * can have. The next offset 10 has 1 digit more than 8. No login goes out before the first page.
	 */
	@Test
	void sendGivesAFailedRequestWithIncorrectValueWhenOnlyTheNextValueMakesTheRequestTooLarge() {
		answerInOrder("{ \"items\": [ 1, 2 ] }", "{ \"items\": [] }");

		NodeResult result = execute("{url}/items", """
				"contentType": "application/x-www-form-urlencoded",
				"request": { "body": { "startAt": 8, "text": "%s" } }""".formatted("a".repeat(10_485_703)),
				aConnector().withPagination(offsetIn(null, null, "startAt")));

		assertEquals(List.of("POST /items"), requestsAtTheExternalSystem());
		NodeResult.FailedRequest failed = assertInstanceOf(NodeResult.FailedRequest.class, result);
		assertAll(() -> assertEquals(NodeErrorCode.INCORRECT_VALUE, failed.code()),
				() -> assertEquals(ALIAS, failed.alias()), () -> assertEquals(NODE, failed.path()),
				() -> assertNull(failed.step(), "the authentication step"),
				() -> assertNull(failed.statusCode(), "the status code"),
				() -> assertNull(failed.response(), "the response"));
		assertMessageWithoutAValue(failed);
	}

	@Test
	void sendGivesDoneWhenTheListHasAsManyPagesAsTheLimit() {
		assertAllItems(execute(FROM_0, aConnector(), RunFixture.DEFAULT_LIMITS, 3));

		assertEquals(List.of(FIRST, SECOND, THIRD), requestsAtTheExternalSystem());
	}

	/** The failed request has the last page as the external system sent it, without the elements of the other pages. */
	@ParameterizedTest(name = "the limit {0}")
	@MethodSource("limitsBelowTheNumberOfThePages")
	void sendGivesTooManyPagesAndTheLastPageAndSendsNoRequestForTheNextPageWhenTheListHasMorePagesThanTheLimit(
			int maxPages, int statusCode, String requestId, String body, List<String> requests) {
		answerStart("0", json(206, "{ \"items\": [ \"hidden4711\", 2 ], \"total\": 5 }")
			.withHeader("X-Request-Id", "r-1"));
		answerStart("2", json(200, "{ \"items\": [ \"hidden4711\", 4 ], \"total\": 5 }")
			.withHeader("X-Request-Id", "r-2"));
		PreparedNode prepared = prepared(FROM_0, aConnector(), RunFixture.DEFAULT_LIMITS, maxPages);

		NodeResult.FailedRequest failed = assertInstanceOf(NodeResult.FailedRequest.class,
				send(action, prepared, List.of(37, 2), kept, secrets));

		assertEquals(requests, requestsAtTheExternalSystem());
		assertAll(() -> assertEquals(NodeErrorCode.TOO_MANY_PAGES, failed.code()),
				() -> assertEquals(ALIAS, failed.alias()), () -> assertEquals(List.of(37, 2), failed.round()),
				() -> assertEquals(NODE, failed.path()), () -> assertNull(failed.step(), "the authentication step"),
				() -> assertEquals(statusCode, failed.statusCode()),
				() -> assertEquals(statusCode, failed.response().statusCode()),
				() -> assertEquals(List.of(requestId), failed.response().headers().get("X-Request-Id")),
				() -> assertEquals(body, failed.response().body()),
				() -> assertEquals("The list of the node getItems_1 has more pages than the limit " + maxPages
						+ ". Use larger pages in the workflow, or a higher value for the setting runs.max-pages.",
						failed.message()));
	}

	/** Each argument: the limit, then the status code, the request ID and the body of the last page, and the requests. */
	static Stream<Arguments> limitsBelowTheNumberOfThePages() {
		return Stream.of(
				arguments(1, 206, "r-1", "{ \"items\": [ \"hidden4711\", 2 ], \"total\": 5 }", List.of(FIRST)),
				arguments(2, 200, "r-2", "{ \"items\": [ \"hidden4711\", 4 ], \"total\": 5 }", List.of(FIRST, SECOND)));
	}

	/** The engine finds the end of this list only with the request of the empty page, so the empty page counts too. */
	@Test
	void sendCountsTheEmptyLastPageWhenOnlyThisPageEndsTheList() {
		answer4PagesOfWhichTheLastIsEmpty();
		NodeConnectorFixture connector = aConnector().withPagination(BY_PAGE);

		NodeResult withALimitOf4 = execute(FROM_PAGE_1, connector, RunFixture.DEFAULT_LIMITS, 4);
		assertEquals(List.of(1, 2, 3, 4, 5), itemsOf(withALimitOf4));
		externalSystem.resetRequests();

		NodeResult withALimitOf3 = execute(FROM_PAGE_1, connector, RunFixture.DEFAULT_LIMITS, 3);
		assertEquals(NodeErrorCode.TOO_MANY_PAGES,
				assertInstanceOf(NodeResult.FailedRequest.class, withALimitOf3).code());
		assertEquals(List.of("GET /items?page=1", "GET /items?page=2", "GET /items?page=3"),
				requestsAtTheExternalSystem());
	}

	/** The limit is 1 MB, and the 2 bodies have 1 MB together. */
	@Test
	void sendGivesDoneWhenTheBodiesOfAllPagesTogetherAreAsLargeAsTheSizeLimit() {
		answerStart("0", json(200, pageOfBytes(600_000, 1, 2)));
		answerStart("1", json(200, pageOfBytes(ResponseFixture.MB - 600_000, 2, 2)));

		NodeResult result = execute(FROM_0, aConnector(), new PathLimits(1, 5, 1000), DEFAULT_MAX_PAGES);

		assertEquals(List.of(1, 2), idsOf(result));
	}

	/** Each body is below the limit of 1 MB, and the first 2 of the 3 bodies are 1 byte above it together. */
	@Test
	void sendGivesTooLargeAndNoResponseWhenTheBodiesOfAllPagesTogetherAreAboveTheSizeLimit() {
		answerStart("0", json(200, pageOfBytes(600_000, 1, 3)));
		answerStart("1", json(200, pageOfBytes(ResponseFixture.MB - 600_000 + 1, 2, 3)));
		answerStart("2", json(200, pageOfBytes(1_000, 3, 3)));

		NodeResult.FailedRequest failed = assertInstanceOf(NodeResult.FailedRequest.class,
				execute(FROM_0, aConnector(), new PathLimits(1, 5, 1000), DEFAULT_MAX_PAGES));

		assertAll(() -> assertEquals(NodeErrorCode.TOO_LARGE, failed.code()),
				() -> assertEquals(200, failed.statusCode()), () -> assertNull(failed.response(), "the response"),
				() -> assertEquals(List.of(FIRST, "GET /items?startAt=1&maxResults=2"), requestsAtTheExternalSystem()));
		assertMessageWithoutAValue(failed);
	}

	/** The status code tells more about the cause than the size. */
	@Test
	void sendGivesStatusCodeWhenALaterPageHasAnErrorStatusAndIsAboveTheSizeLimitToo() {
		answerStart("0", json(200, pageOfBytes(600_000, 1, 3)));
		answerStart("1", json(500, pageOfBytes(ResponseFixture.MB - 600_000 + 1, 2, 3)));

		NodeResult.FailedRequest failed = assertInstanceOf(NodeResult.FailedRequest.class,
				execute(FROM_0, aConnector(), new PathLimits(1, 5, 1000), DEFAULT_MAX_PAGES));

		assertAll(() -> assertEquals(NodeErrorCode.STATUS_CODE, failed.code()),
				() -> assertEquals(500, failed.statusCode()));
	}

	/** The node names no step item, so the status code 401 gives no repeat. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("pagesThatFail")
	void sendGivesTheReasonAndTheResponseOfTheSecondPageAndSendsNoOtherRequestWhenThatPageFails(String description,
			ResponseDefinitionBuilder answer, NodeErrorCode code, Integer statusCode, String body) {
		answerStart("0", json(200, "{ \"items\": [ \"hidden4711\", 2 ], \"total\": 5 }"));
		answerStart("2", answer);
		NodeConnectorFixture connector = aConnector().withResponses(response("200", exists("body.$.error")));

		NodeResult.FailedRequest failed = assertInstanceOf(NodeResult.FailedRequest.class, execute(FROM_0, connector));

		assertEquals(List.of(FIRST, SECOND), requestsAtTheExternalSystem());
		assertAll(() -> assertEquals(code, failed.code()), () -> assertEquals(statusCode, failed.statusCode()),
				() -> assertNull(failed.step(), "the authentication step"),
				() -> assertEquals(body, failed.response() == null ? null : failed.response().body()));
		assertMessageWithoutAValue(failed);
	}

	/**
	 * Each argument: a description, the answer to the second page, the reason, and the status code and the body of the
	 * result. A connection that breaks gives no response.
	 */
	static Stream<Arguments> pagesThatFail() {
		String notFound = "{ \"error\": \"hidden4711\" }";
		String locked = "{ \"error\": \"hidden4711\", \"items\": [ 3 ], \"total\": 5 }";
		String xml = "<items><id>hidden4711</id></items>";
		String cut = "{ \"items\": [ \"hidden4711\", ";
		String deep = ResponseFixture.jsonOfLevels(1_001).body();
		return Stream.of(
				arguments("the status code 404", json(404, notFound), NodeErrorCode.STATUS_CODE, 404, notFound),
				arguments("the status code 401", json(401, notFound), NodeErrorCode.STATUS_CODE, 401, notFound),
				arguments("an error condition", json(200, locked), NodeErrorCode.ERROR_CONDITION, 200, locked),
				arguments("an XML body", aResponse().withHeader("Content-Type", "application/xml").withBody(xml),
						NodeErrorCode.UNKNOWN_FORMAT, 200, xml),
				arguments("a text body", aResponse().withHeader("Content-Type", "text/plain").withBody("hidden4711"),
						NodeErrorCode.UNKNOWN_FORMAT, 200, "hidden4711"),
				arguments("incorrect JSON", json(200, cut), NodeErrorCode.UNKNOWN_FORMAT, 200, cut),
				arguments("a body with 1,001 levels", json(200, deep), NodeErrorCode.ABOVE_LIMIT, 200, deep),
				arguments("a connection that breaks", aResponse().withFault(Fault.EMPTY_RESPONSE),
						NodeErrorCode.NO_CONNECTION, null, null));
	}

	/** The operation has no error condition, so only the pagination reads the page. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("pagesThatThePaginationCannotRead")
	void sendGivesTheCauseAndTheRepairWhenThePaginationCannotReadAPage(String description,
			ResponseDefinitionBuilder answer, NodeErrorCode code, String message) {
		answerStart("2", answer);

		NodeResult.FailedRequest failed = assertInstanceOf(NodeResult.FailedRequest.class,
				execute(FROM_0, aConnector().withResponses(response("200"))));

		assertAll(() -> assertEquals(code, failed.code()), () -> assertEquals(message, failed.message()));
	}

	/** Each argument: a description, the answer to the second page, the code and the full message. */
	static Stream<Arguments> pagesThatThePaginationCannotRead() {
		String noJson = "The pagination cannot read the response to the request of the node getItems_1, because it is not"
				+ " JSON. A list in pages must be JSON. Examine the request in the workflow and the pagination in the"
				+ " invoker.";
		return Stream.of(
				arguments("an XML body",
						aResponse().withHeader("Content-Type", "application/xml").withBody("<items><id>3</id></items>"),
						NodeErrorCode.UNKNOWN_FORMAT, noJson),
				arguments("a text body", aResponse().withHeader("Content-Type", "text/plain").withBody("[ 3 ]"),
						NodeErrorCode.UNKNOWN_FORMAT, noJson),
				arguments("a body with 1,001 levels", json(200, ResponseFixture.jsonOfLevels(1_001).body()),
						NodeErrorCode.ABOVE_LIMIT,
						"The pagination cannot read the response to the request of the node getItems_1, because it is"
								+ " above a limit. Examine the request in the workflow and the pagination in the"
								+ " invoker."));
	}

	/** The request client zeroes the proxy password after each send, so each page needs a new one. */
	@Test
	void sendSendsEachPageThroughTheProxyWithItsPasswordWhenTheConnectorHasAProxy() {
		String proxyPassword = "Proxy-" + UUID.randomUUID();
		try (TestProxy proxy = new TestProxy()) {
			proxy.requireCredentials("oc-proxy", proxyPassword);
			FakeNodeSecrets withAProxy = FakeNodeSecrets
				.withProxy(() -> Optional.of(new RequestProxy(new ProxyAddress("127.0.0.1", proxy.port()), "oc-proxy",
						proxyPassword.getBytes(StandardCharsets.UTF_8), List.of())));

			NodeResult result = send(action,
					prepared(FROM_0, aConnector(), RunFixture.DEFAULT_LIMITS, DEFAULT_MAX_PAGES), List.of(), kept,
					withAProxy);

			assertAllItems(result);
			String authorization = TestProxy.basicAuthorization("oc-proxy", proxyPassword);
			assertEquals(Stream.of("0", "2", "4")
				.map(start -> new ProxyRequest("GET", systemUrl() + "/items?startAt=" + start + "&maxResults=2",
						authorization))
				.toList(), proxy.requests());
		}
	}

	@Test
	void sendSends1LoginForAllPagesWhenTheStepItemHasNoLifetime() {
		answerTheLoginsWith(token);
		acceptOnly(token, "0", "2", "4");

		assertAllItems(execute(FROM_0_WITH_THE_TOKEN, aConnector()));

		assertEquals(List.of(LOGIN, FIRST, SECOND, THIRD), requestsAtTheExternalSystem());
	}

	/** The value without a lifetime is only for the pages of 1 node. */
	@Test
	void sendSendsTheLoginAgainForTheNextNodeOfTheRunWhenTheStepItemHasNoLifetime() {
		answerTheLoginsWith(token, secondToken);
		acceptOnly(token, "0", "2", "4");
		assertAllItems(execute(FROM_0_WITH_THE_TOKEN, aConnector()));
		acceptOnly(secondToken, "0", "2", "4");
		externalSystem.resetRequests();

		assertAllItems(execute(FROM_0_WITH_THE_TOKEN, aConnector()));

		assertEquals(List.of(LOGIN, FIRST, SECOND, THIRD), requestsAtTheExternalSystem());
	}

	/** The external system ends the first token after the first page. */
	@ParameterizedTest(name = "with a lifetime: {0}")
	@ValueSource(booleans = { true, false })
	void sendSendsTheLoginAgainAndRepeatsOnlyThePageWhenAPageInTheMiddleGets401(boolean withALifetime) {
		answerTheLoginsWith(token, secondToken);
		acceptOnly(token, "0");
		accept(secondToken, "2", "4");
		NodeConnectorFixture connector = withALifetime ? aConnector().withLifetime("token", 3600) : aConnector();

		assertAllItems(execute(FROM_0_WITH_THE_TOKEN, connector));

		assertEquals(List.of(LOGIN, FIRST, SECOND, LOGIN, SECOND, THIRD), requestsAtTheExternalSystem());
	}

	/** Each token is valid for 1 page only. */
	@Test
	void sendRepeatsEachPage1TimeWhen2PagesGet401() {
		answerTheLoginsWith(token, secondToken, thirdToken);
		acceptOnly(token, "0");
		accept(secondToken, "2");
		accept(thirdToken, "4");

		assertAllItems(execute(FROM_0_WITH_THE_TOKEN, aConnector()));

		assertEquals(List.of(LOGIN, FIRST, SECOND, LOGIN, SECOND, THIRD, LOGIN, THIRD), requestsAtTheExternalSystem());
	}

	@Test
	void sendGivesDoneWhenOnlyTheRepeatOfAPageMakesTheRequestsMoreThanTheLimitOfThePages() {
		answerTheLoginsWith(token, secondToken);
		acceptOnly(token, "0");
		accept(secondToken, "2", "4");

		assertAllItems(execute(FROM_0_WITH_THE_TOKEN, aConnector(), RunFixture.DEFAULT_LIMITS, 3));

		assertEquals(List.of(LOGIN, FIRST, SECOND, LOGIN, SECOND, THIRD), requestsAtTheExternalSystem());
	}

	@Test
	void sendGivesStatusCodeWithTheResponseAndNoSecondRepeatWhenTheRepeatedPageGets401Too() {
		answerTheLoginsWith(token, secondToken);
		acceptOnly(token, "0");

		assertRefused(execute(FROM_0_WITH_THE_TOKEN, aConnector()));

		assertEquals(List.of(LOGIN, FIRST, SECOND, LOGIN, SECOND), requestsAtTheExternalSystem());
	}

	/** The token came directly before the first page, so it is no value from before that page. */
	@Test
	void sendGivesStatusCodeAndNoRepeatWhenTheFirstPageGets401ForTheTokenOfTheLoginBeforeIt() {
		answerTheLoginsWith(token, secondToken);
		acceptOnly(secondToken, "0", "2", "4");

		assertRefused(execute(FROM_0_WITH_THE_TOKEN, aConnector()));

		assertEquals(List.of(LOGIN, FIRST), requestsAtTheExternalSystem());
	}

	@Test
	void sendRepeatsTheFirstPageWhenItGets401ForTheKeptTokenOfAnotherNode() {
		answerTheLoginsWith(token, secondToken);
		acceptOnly(token, "0", "2", "4");
		NodeConnectorFixture connector = aConnector().withLifetime("token", 3600);
		assertAllItems(execute(FROM_0_WITH_THE_TOKEN, connector));
		acceptOnly(secondToken, "0", "2", "4");
		externalSystem.resetRequests();

		assertAllItems(execute(FROM_0_WITH_THE_TOKEN, connector));

		assertEquals(List.of(FIRST, LOGIN, FIRST, SECOND, THIRD), requestsAtTheExternalSystem());
	}

	/** The run keeps the token of the second login, so the next node needs no login. */
	@Test
	void sendUsesTheNewTokenForTheNextNodeWhenAPageInTheMiddleGot401AndTheItemHasALifetime() {
		answerTheLoginsWith(token, secondToken);
		acceptOnly(token, "0");
		accept(secondToken, "2", "4");
		NodeConnectorFixture connector = aConnector().withLifetime("token", 3600);
		assertAllItems(execute(FROM_0_WITH_THE_TOKEN, connector));
		acceptOnly(secondToken, "0", "2", "4");
		externalSystem.resetRequests();

		assertAllItems(execute(FROM_0_WITH_THE_TOKEN, connector));

		assertEquals(List.of(FIRST, SECOND, THIRD), requestsAtTheExternalSystem());
	}

	/** The lifetime is 60 seconds. The first page is the second request, after the login. */
	@Test
	void sendSendsTheLoginAgainBeforeTheNextPageWhenTheLifetimeEndsBetween2Pages() {
		answerTheLoginsWith(token, secondToken);
		acceptOnly(token, "0");
		accept(secondToken, "2", "4");

		NodeResult result = send(action, prepared(FROM_0_WITH_THE_TOKEN, aConnector().withLifetime("token", 60),
				RunFixture.DEFAULT_LIMITS, DEFAULT_MAX_PAGES), List.of(), kept, secretsUntilTheFirstPage());

		assertAllItems(result);
		assertEquals(List.of(LOGIN, FIRST, LOGIN, SECOND, THIRD), requestsAtTheExternalSystem());
	}

	/** The second login gets the status code 500. */
	@Test
	void sendGivesTheStepAndItsReasonWhenTheLoginAfterThe401OfAPageFails() {
		answerTheLoginsWith(token);
		externalSystem.stubFor(post("/login").inScenario("login")
			.whenScenarioStateIs(token)
			.willReturn(json(500, "{ \"error\": \"hidden4711\" }")));
		acceptOnly(token, "0");

		NodeResult.FailedRequest failed = assertInstanceOf(NodeResult.FailedRequest.class,
				execute(FROM_0_WITH_THE_TOKEN, aConnector()));

		assertEquals(List.of(LOGIN, FIRST, SECOND, LOGIN), requestsAtTheExternalSystem());
		assertAll(() -> assertEquals("login", failed.step()),
				() -> assertEquals(NodeErrorCode.STATUS_CODE, failed.code()),
				() -> assertEquals(500, failed.statusCode()), () -> assertNull(failed.response(), "the response"),
				() -> assertFalse(failed.message().contains(HIDDEN), "a value in " + failed.message()));
	}

	/**
	 * The login fails after the first page. Before the second page, the lifetime of 60 seconds ends, and only the first page
	 * then gave a response. Without this end, the second page gets the status code 401 for the first token, so this is the
	 * last response of the node.
	 */
	@ParameterizedTest(name = "the lifetime ends: {0}")
	@CsvSource({ "true, 200, POST /login;GET /items?startAt=0&maxResults=2;POST /login",
			"false, 401, POST /login;GET /items?startAt=0&maxResults=2;GET /items?startAt=2&maxResults=2;POST /login" })
	void sendGivesTheStatusCodeOfTheLastPageForTheNodeWhenALaterLoginFails(boolean lifetimeEnds, int lastStatusCode,
			String requests) {
		answerTheLoginsWith(token);
		externalSystem.stubFor(post("/login").inScenario("login").whenScenarioStateIs(token).willReturn(json(500, "{}")));
		acceptOnly(token, "0");

		NodeResult.FailedRequest failed = assertInstanceOf(NodeResult.FailedRequest.class,
				send(action, prepared(FROM_0_WITH_THE_TOKEN, aConnector().withLifetime("token", 60),
						RunFixture.DEFAULT_LIMITS, DEFAULT_MAX_PAGES), List.of(), kept,
						lifetimeEnds ? secretsUntilTheFirstPage() : secrets));

		assertEquals(List.of(requests.split(";")), requestsAtTheExternalSystem());
		assertAll(() -> assertEquals(lastStatusCode, failed.lastStatusCode(), "the status code of the node"),
				() -> assertEquals("login", failed.step()),
				() -> assertEquals(500, failed.statusCode(), "the status code of the step"));
	}

	/** A line break is not possible in a header, so the second page cannot go out again. */
	@Test
	void sendGivesAFailedRequestWithIncorrectValueWhenTheNewTokenMakesTheHeaderOfAPageIncorrect() {
		answerTheLoginsWith(token, "hidden4711\r\nX-Admin: 1");
		acceptOnly(token, "0");

		NodeResult.FailedRequest failed = assertInstanceOf(NodeResult.FailedRequest.class,
				execute(FROM_0_WITH_THE_TOKEN, aConnector()));

		assertEquals(List.of(LOGIN, FIRST, SECOND, LOGIN), requestsAtTheExternalSystem());
		assertAll(() -> assertEquals(NodeErrorCode.INCORRECT_VALUE, failed.code()),
				() -> assertNull(failed.step(), "the authentication step"),
				() -> assertNull(failed.statusCode(), "the status code"),
				() -> assertNull(failed.response(), "the response"));
		assertMessageWithoutAValue(failed);
	}

	/** The request of the first page has no value in the target, because neither the node nor the invoker gives one. */
	@Test
	void sendGives1ResponseWithTheElementsOfAllPagesWhenThePagingKindIsCursor() {
		answerInOrder(page("1, 2", "c2"), page("3, 4", "c3"), page("5", null));

		NodeResult result = execute("""
				"request": { "query": { "maxResults": 2 } }""", aConnector().withPagination(BY_CURSOR));

		assertEquals(List.of(1, 2, 3, 4, 5), itemsOf(result));
		assertResponse(200, "application/json", result);
		assertEquals(List.of(NO_TARGET, "c2", "c3"),
				requests().stream().map(request -> valuesOf(request.queryParameter("cursor"))).toList());
		assertEquals(List.of("2", "2", "2"),
				requests().stream().map(request -> valuesOf(request.queryParameter("maxResults"))).toList());
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("targetsOfACursor")
	void sendPutsEachCursorIntoTheTargetWhenTheFirstRequestHasAStartValueOrNone(String description,
			Pagination pagination, Request request, String fields, Function<LoggedRequest, ?> target,
			List<?> expected) {
		answerInOrder(page("1, 2", "c2"), page("3, 4", "c3"), page("5", null));

		NodeResult result = execute("{url}/items", fields,
				aConnector().withPagination(pagination).withRequest(request));

		assertEquals(List.of(1, 2, 3, 4, 5), itemsOf(result));
		assertEquals(expected, requests().stream().map(target).toList());
	}

	/**
	 * Each argument: a description, the pagination, the request of the operation of the invoker, the other fields of the
	 * node, the reader of the target, and the target in each request.
	 */
	static Stream<Arguments> targetsOfACursor() {
		Request without = new Request("POST", "{url}/items", List.of(), List.of(), null);
		Pagination header = cursorIn(null, "X-Continuation", null);
		Function<LoggedRequest, String> ofTheParameter = request -> valuesOf(request.queryParameter("cursor"));
		Function<LoggedRequest, String> ofTheHeader = request -> valuesOf(request.header("X-Continuation"));
		Function<LoggedRequest, Object> ofTheBody = request -> JsonFixture.valueOf(textOf(request));
		Function<LoggedRequest, String> ofTheForm = request -> valuesOf(request.formParameter("after"));
		return Stream.of(
				arguments("a query parameter with a start value", BY_CURSOR, without, """
						"request": { "query": { "cursor": "c1" } }""", ofTheParameter, List.of("c1", "c2", "c3")),
				arguments("a query parameter with the start value of the invoker", BY_CURSOR,
						new Request("POST", "{url}/items",
								List.of(new Parameter("cursor", "query", "string", null, null, null, null, null, "c1")),
								List.of(), null),
						WITHOUT_VALUES, ofTheParameter, List.of("c1", "c2", "c3")),
				arguments("a query parameter that is null in the node", BY_CURSOR, without, """
						"request": { "query": { "cursor": null } }""", ofTheParameter, List.of(NO_TARGET, "c2", "c3")),
				arguments("a header without a start value", header, without, WITHOUT_VALUES, ofTheHeader,
						List.of(NO_TARGET, "c2", "c3")),
				arguments("a header with a start value, whose name has another case", header, without, """
						"request": { "header": { "x-continuation": "c1" } }""", ofTheHeader,
						List.of("c1", "c2", "c3")),
				arguments("a field in another field of the body without a start value",
						cursorIn(null, null, "variables.after"), without, """
						"request": { "body": { "filter": "new", "variables": { "count": 2 } } }""", ofTheBody,
						List.of(Map.of("filter", "new", "variables", Map.of("count", 2)),
								Map.of("filter", "new", "variables", Map.of("count", 2, "after", "c2")),
								Map.of("filter", "new", "variables", Map.of("count", 2, "after", "c3")))),
				arguments("a field of a form without a start value", cursorIn(null, null, "after"), without, """
						"contentType": "application/x-www-form-urlencoded",
						"request": { "body": { "state": "new" } }""", ofTheForm, List.of(NO_TARGET, "c2", "c3")));
	}

	/** Without a start value, the first request has no body. Each later request has the body for its cursor. */
	@Test
	void sendAddsTheBodyAndTheParentFieldForTheCursorWhenTheNodeDoesNotHaveThem() {
		answerInOrder(page("1, 2", "c2"), page("3, 4", "c3"), page("5", null));

		NodeResult result = execute("{url}/items", WITHOUT_VALUES,
				aConnector().withPagination(cursorIn(null, null, "variables.after")));

		assertEquals(List.of(1, 2, 3, 4, 5), itemsOf(result));
		assertEquals("", textOf(requests().getFirst()));
		List<LoggedRequest> withACursor = requests().subList(1, 3);
		assertEquals(List.of(Map.of("variables", Map.of("after", "c2")), Map.of("variables", Map.of("after", "c3"))),
				withACursor.stream().map(request -> JsonFixture.valueOf(textOf(request))).toList());
		assertEquals(List.of("application/json", "application/json"),
				withACursor.stream().map(request -> valuesOf(request.header("Content-Type"))).toList());
	}

	/** Neither the node nor the invoker gives a start value. A {@code null} of the node is a value of its body. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("bodiesWithoutAStartValue")
	void sendSendsTheBodyOfTheNodeWithoutAChangeInTheFirstRequestWhenTheCursorHasNoStartValue(String body,
			String withTheCursor) {
		answerInOrder(page("1, 2", "c2"), page("3", null));

		NodeResult result = execute("{url}/items", "\"request\": { \"body\": " + body + " }",
				aConnector().withPagination(cursorIn(null, null, "variables.after")));

		assertEquals(List.of(1, 2, 3), itemsOf(result));
		assertEquals(JsonFixture.valueOf(body), JsonFixture.valueOf(textOf(requests().getFirst())));
		assertEquals(JsonFixture.valueOf(withTheCursor), JsonFixture.valueOf(textOf(requests().getLast())));
	}

	/** Each argument: the body of the node, and the body of the second request. */
	static Stream<Arguments> bodiesWithoutAStartValue() {
		return Stream.of(
				arguments("{ \"variables\": { \"after\": null, \"count\": 2 } }",
						"{ \"variables\": { \"after\": \"c2\", \"count\": 2 } }"),
				arguments("{ \"filter\": \"new\", \"variables\": null }",
						"{ \"filter\": \"new\", \"variables\": { \"after\": \"c2\" } }"),
				arguments("{ \"filter\": \"new\" }",
						"{ \"filter\": \"new\", \"variables\": { \"after\": \"c2\" } }"),
				arguments("null", "{ \"variables\": { \"after\": \"c2\" } }"));
	}

	/**
	 * The cursor is a full value of its place. A JSON body keeps its JSON type. A query has a number without an
	 * exponent, and 1 parameter for each element of a list. Some search systems give a list as the cursor.
	 */
	@ParameterizedTest(name = "{0}: {1}")
	@MethodSource("cursorsThatAreNoText")
	void sendPutsTheCursorIntoTheTargetAsAFullValueWhenItIsNoText(String place, String next, Pagination pagination,
			Function<LoggedRequest, String> target, String expected) {
		answerInOrder(pageWithJson("1, 2", next), page("3", null));

		NodeResult result = execute("{url}/items", """
				"request": { "body": { "variables": { "count": 2 } } }""", aConnector().withPagination(pagination));

		assertEquals(List.of(1, 2, 3), itemsOf(result));
		assertEquals(expected, target.apply(requests().getLast()));
	}

	/** Each argument: the place, the JSON text of the cursor, the pagination, the reader and the target. */
	static Stream<Arguments> cursorsThatAreNoText() {
		Pagination field = cursorIn(null, null, "variables.after");
		Function<LoggedRequest, String> ofTheUrl = LoggedRequest::getUrl;
		Function<LoggedRequest, String> ofTheBody = request -> jsonOf(fieldOf(request, "variables", "after"));
		return Stream.of(arguments("query", "4711", BY_CURSOR, ofTheUrl, "/items?cursor=4711"),
				arguments("query", "1E+3", BY_CURSOR, ofTheUrl, "/items?cursor=1000"),
				arguments("query", "true", BY_CURSOR, ofTheUrl, "/items?cursor=true"),
				arguments("query", "[ 1463538857, \"a7\" ]", BY_CURSOR, ofTheUrl,
						"/items?cursor=1463538857&cursor=a7"),
				arguments("body", "4711", field, ofTheBody, "4711"),
				arguments("body", "\"4711\"", field, ofTheBody, "\"4711\""),
				arguments("body", "true", field, ofTheBody, "true"),
				arguments("body", "[ 1463538857, \"a7\" ]", field, ofTheBody, "[1463538857,\"a7\"]"),
				arguments("body", "[ \"{team}\", { \"$oc_expr\": \"{#login.body.$.token}\" } ]", field, ofTheBody,
						"[\"{team}\",{\"$oc_expr\":\"{#login.body.$.token}\"}]"));
	}

	/**
	 * The connector has the items {@code token}, {@code team} and {@code password}. Only the placeholder in the header
	 * {@code Authorization} is a part of the node.
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("placesOfACursor")
	void sendKeepsTheTextOfTheCursorAndFillsThePlaceholderOfTheNodeWhenTheCursorHasTheFormOfAPlaceholder(
			String place, Pagination pagination, String fields, Function<LoggedRequest, String> target) {
		String cursor = "{token} \\{token} {team} {password} {#login.body.$.token} :id";
		answerTheLoginsWith(token);
		answerInOrder(page("1, 2", cursor), page("3", null));

		NodeResult result = execute("{url}/items", fields, aConnector().withPagination(pagination));

		assertEquals(List.of(1, 2, 3), itemsOf(result));
		assertEquals(List.of(NO_TARGET, cursor), requestsForPages().stream().map(target).toList());
		assertEquals(List.of("Bearer " + token, "Bearer " + token), authorizationsOfThePages());
	}

	/** Each argument: the place, the pagination, the other fields of the node, and the reader of the target. */
	static Stream<Arguments> placesOfACursor() {
		Function<LoggedRequest, String> ofTheParameter = request -> valuesOf(request.queryParameter("cursor"));
		Function<LoggedRequest, String> ofTheHeader = request -> valuesOf(request.header("X-Continuation"));
		Function<LoggedRequest, String> ofTheBody = request -> Objects
			.toString(fieldOf(request, "variables", "after"), NO_TARGET);
		Function<LoggedRequest, String> ofTheForm = request -> valuesOf(request.formParameter("after"));
		return Stream.of(arguments("query", BY_CURSOR, WITH_THE_TOKEN, ofTheParameter),
				arguments("header", cursorIn(null, "X-Continuation", null), WITH_THE_TOKEN, ofTheHeader),
				arguments("JSON body", cursorIn(null, null, "variables.after"), """
						"request": {
						  "header": { "Authorization": "Bearer {token}" }, "body": { "variables": { "count": 2 } }
						}""", ofTheBody),
				arguments("form", cursorIn(null, null, "after"), """
						"contentType": "application/x-www-form-urlencoded",
						"request": {
						  "header": { "Authorization": "Bearer {token}" }, "body": { "state": "new" }
						}""", ofTheForm));
	}

	/** The item {@code first} has the text of another placeholder as its value. */
	@Test
	void sendReplacesOnlyThePlaceholderOfTheNodeWhenTheStartValueIsAnItemAndTheCursorLooksLikeIt() {
		answerInOrder(page("1, 2", "{first}"), page("3", null));

		NodeResult result = execute("""
				"request": { "query": { "cursor": "{first}" } }""",
				aConnector().withPagination(BY_CURSOR).withPublicItem("first", "{team}"));

		assertEquals(List.of(1, 2, 3), itemsOf(result));
		assertEquals(List.of("{team}", "{first}"),
				requests().stream().map(request -> valuesOf(request.queryParameter("cursor"))).toList());
	}

	/** A URL permits no brace, so each brace is encoded. The external system decodes it and gets the same text. */
	@Test
	void sendKeepsTheTextOfTheNextUrlAndFillsThePlaceholderOfTheNodeWhenTheUrlHasTheFormOfAPlaceholder() {
		answerTheLoginsWith(token);
		answerInOrder(page("1, 2", "/items/{team}/:id?after={token}"), page("3", null));

		NodeResult result = execute(WITH_THE_TOKEN, aConnector().withPagination(BY_LINK));

		assertEquals(List.of(1, 2, 3), itemsOf(result));
		assertEquals(List.of(LOGIN, "GET /items", "GET /items/%7Bteam%7D/:id?after=%7Btoken%7D"),
				requestsAtTheExternalSystem());
		assertEquals("{token}", valuesOf(requests().getLast().queryParameter("after")));
		assertEquals(List.of("Bearer " + token, "Bearer " + token), authorizationsOfThePages());
	}

	/** The next URL replaces the URL and the query parameters. The method, the headers and the body stay. */
	@Test
	void sendSendsEachRequestToTheNextUrlWithoutTheQueryParametersOfTheNodeWhenThePagingKindIsLink() {
		answerInOrder(page("1", "?page=2"), page("2", "/items/archive?page=3&maxResults=1"),
				page("3", systemUrl() + "/items/archive?after=a%2Bb%3D%3D"), page("4", "more?page=5"), page("5", null));

		NodeResult result = execute("{url}/items/list", """
				"request": {
				  "query": { "maxResults": 2 }, "header": { "X-Team": "{team}" }, "body": { "filter": "new" }
				}""", aConnector().withPagination(BY_LINK));

		assertEquals(List.of(1, 2, 3, 4, 5), itemsOf(result));
		assertEquals(List.of("POST /items/list?maxResults=2", "POST /items/list?page=2",
				"POST /items/archive?page=3&maxResults=1", "POST /items/archive?after=a%2Bb%3D%3D",
				"POST /items/more?page=5"), requestsAtTheExternalSystem());
		assertEquals(Collections.nCopies(5, "blue"),
				requests().stream().map(request -> valuesOf(request.header("X-Team"))).toList());
		assertEquals(Collections.nCopies(5, Map.of("filter", "new")),
				requests().stream().map(request -> JsonFixture.valueOf(textOf(request))).toList());
	}

	@Test
	void sendFollowsTheLinkWithTheRelationTypeNextWhenThePathReadsTheLinkHeaders() {
		answerInOrder(
				json(200, "[ 1, 2 ]")
					.withHeader("Link", "</items?page=2>; rel=\"next\", </items?page=3>; rel=\"last\""),
				json(200, "[ 3, 4 ]")
					.withHeader("Link", "</items?page=1>; rel=\"prev\", </items?page=3>; rel=\"next\""),
				json(200, "[ 5 ]").withHeader("Link", "</items?page=2>; rel=\"prev\""));

		NodeResult.Done done = assertInstanceOf(NodeResult.Done.class, execute(WITHOUT_VALUES, aConnector()
			.withPagination(new Pagination("link", null, null, null, "header.$.link.next", "body.$", null, null))));

		assertEquals(List.of(1, 2, 3, 4, 5), JsonFixture.valueOf(done.response().body()));
		assertEquals(List.of("GET /items", "GET /items?page=2", "GET /items?page=3"), requestsAtTheExternalSystem());
	}

	/** The cursors of an execution have no effect on the next one. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("listsThatFollowTheResponse")
	void sendGivesTheSameResponseWhenAPreparedNodeOfAListThatFollowsTheResponseExecutes2Times(String kind,
			Pagination pagination, String second, String third, List<String> requests) {
		answerInOrder(page("1, 2", second), page("3, 4", third), page("5", null), page("1, 2", second),
				page("3, 4", third), page("5", null));
		PreparedNode prepared = prepared(WITHOUT_VALUES, aConnector().withPagination(pagination),
				RunFixture.DEFAULT_LIMITS, DEFAULT_MAX_PAGES);

		assertEquals(List.of(1, 2, 3, 4, 5), itemsOf(send(action, prepared, List.of(0), kept, secrets)));
		assertEquals(requests, requestsAtTheExternalSystem());
		externalSystem.resetRequests();
		assertEquals(List.of(1, 2, 3, 4, 5), itemsOf(send(action, prepared, List.of(1), kept, secrets)));
		assertEquals(requests, requestsAtTheExternalSystem());
	}

	/** The repeat asks for the same page again, which is no error. The first token ends after the first page. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("listsThatFollowTheResponse")
	void sendRepeatsOnlyThePageWithANewTokenWhenAPageThatFollowsTheResponseGets401(String kind,
			Pagination pagination, String second, String third, List<String> requests) {
		answerTheLoginsWith(token, secondToken);
		answerInOrder(json(200, page("1, 2", second)), json(401, REFUSED_BODY), json(200, page("3, 4", third)),
				json(200, page("5", null)));

		NodeResult result = execute(WITH_THE_TOKEN, aConnector().withPagination(pagination));

		assertEquals(List.of(1, 2, 3, 4, 5), itemsOf(result));
		assertEquals(List.of(LOGIN, requests.get(0), requests.get(1), LOGIN, requests.get(1), requests.get(2)),
				requestsAtTheExternalSystem());
		assertEquals(List.of("Bearer " + token, "Bearer " + token, "Bearer " + secondToken, "Bearer " + secondToken),
				authorizationsOfThePages());
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("listsThatFollowTheResponse")
	void sendGivesTooManyPagesAndTheLastPageWhenAListThatFollowsTheResponseHasMorePagesThanTheLimit(String kind,
			Pagination pagination, String second, String third, List<String> requests) {
		answerInOrder(page("1, 2", second), page("3, 4", third), page("5", null));

		NodeResult.FailedRequest failed = assertInstanceOf(NodeResult.FailedRequest.class,
				execute(WITHOUT_VALUES, aConnector().withPagination(pagination), RunFixture.DEFAULT_LIMITS, 2));

		assertEquals(requests.subList(0, 2), requestsAtTheExternalSystem());
		assertAll(() -> assertEquals(NodeErrorCode.TOO_MANY_PAGES, failed.code()),
				() -> assertEquals(page("3, 4", third), failed.response().body()));
	}

	/** Each argument: the paging kind, the pagination, the next values of the first 2 pages, and the 3 requests. */
	static Stream<Arguments> listsThatFollowTheResponse() {
		return Stream.of(
				arguments("cursor", BY_CURSOR, "c2", "c3",
						List.of("GET /items", "GET /items?cursor=c2", "GET /items?cursor=c3")),
				arguments("link", BY_LINK, "/items?page=2", "?page=3",
						List.of("GET /items", "GET /items?page=2", "GET /items?page=3")));
	}

	/**
	 * The failed request has the page that gave the repeated value, as the external system sent it. The start value and
	 * the URL of the first request are values that a request already used.
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("repeatedPages")
	void sendGivesRepeatedPageAndSendsNoOtherRequestWhenANextValueOccurs2Times(String description,
			Pagination pagination, Request request, String fields, List<String> next, List<String> requests) {
		answerInOrder(next.stream().map(value -> pageWithJson("7", value)).toArray(String[]::new));
		PreparedNode prepared = assertInstanceOf(PreparedNode.class,
				prepare("{url}/items", fields, aConnector().withPagination(pagination).withRequest(request)));

		NodeResult.FailedRequest failed = assertInstanceOf(NodeResult.FailedRequest.class,
				send(action, prepared, List.of(37, 2), kept, secrets));

		assertEquals(requests, requestsAtTheExternalSystem());
		assertPageThatEndsTheList(NodeErrorCode.REPEATED_PAGE, pageWithJson("7", next.getLast()), failed);
		assertEquals("The list of the node getItems_1 gives a next value that a request already used, so its pages"
				+ " would repeat. Examine the request in the workflow and the pagination in the invoker.",
				failed.message());
	}

	/**
	 * Each argument: a description, the pagination, the request of the operation of the invoker, the other fields of
	 * the node, the JSON text of the next value of each page, and the requests.
	 */
	static Stream<Arguments> repeatedPages() {
		Request without = new Request("POST", "{url}/items", List.of(), List.of(), null);
		return Stream.of(
				arguments("the cursor of the page before", BY_CURSOR, without, WITHOUT_VALUES,
						List.of("\"hidden4711\"", "\"hidden4711\""),
						List.of("POST /items", "POST /items?cursor=hidden4711")),
				arguments("the cursor of an earlier page", BY_CURSOR, without, WITHOUT_VALUES,
						List.of("\"hidden4711\"", "\"c3\"", "\"hidden4711\""),
						List.of("POST /items", "POST /items?cursor=hidden4711", "POST /items?cursor=c3")),
				arguments("the start value of the node", BY_CURSOR, without, """
						"request": { "query": { "cursor": "c1" } }""", List.of("\"c1\""),
						List.of("POST /items?cursor=c1")),
				arguments("the start value of the invoker", BY_CURSOR,
						new Request("POST", "{url}/items",
								List.of(new Parameter("cursor", "query", "string", null, null, null, null, null, "c1")),
								List.of(), null),
						WITHOUT_VALUES, List.of("\"c1\""), List.of("POST /items?cursor=c1")),
				arguments("a number as the start value in the body", cursorIn(null, null, "variables.after"),
						without, """
						"request": { "body": { "variables": { "after": 7 } } }""", List.of("7"),
						List.of("POST /items")),
				arguments("the next URL of an earlier page", BY_LINK, without, WITHOUT_VALUES,
						List.of("\"/items?page=hidden4711\"", "\"?page=3\"", "\"?page=hidden4711\""),
						List.of("POST /items", "POST /items?page=hidden4711", "POST /items?page=3")),
				arguments("the URL of the first request", BY_LINK, without, WITHOUT_VALUES, List.of("\"/items\""),
						List.of("POST /items")));
	}

	/**
	 * The connector accepts each of these addresses, so only the rule of the pagination refuses them. The host
	 * {@code localhost} is the same server as the external system. The text before an at sign is no host.
	 */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "http://127.0.0.1:OTHER/items?key=hidden4711", "//127.0.0.1:OTHER/items?key=hidden4711",
			"http://127.0.0.1:SYSTEM@127.0.0.1:OTHER/items?key=hidden4711",
			"http://localhost:SYSTEM/items?key=hidden4711" })
	void sendGivesNextAddressAndSendsNoRequestThereWhenTheNextUrlHasAnotherAddress(String next) {
		WireMockServer other = new WireMockServer(options().bindAddress("127.0.0.1").dynamicPort());
		other.start();
		try {
			String system = String.valueOf(externalSystem.port());
			String page = page("1, 2", next.replace("OTHER", String.valueOf(other.port())).replace("SYSTEM", system));
			answerInOrder(page, page("3", null));
			PreparedNode prepared = prepared(WITHOUT_VALUES,
					aConnector().withPagination(BY_LINK)
						.withAcceptedAddresses(systemUrl(), "http://localhost:" + system,
								"http://127.0.0.1:" + other.port()),
					RunFixture.DEFAULT_LIMITS, DEFAULT_MAX_PAGES);

			NodeResult.FailedRequest failed = assertInstanceOf(NodeResult.FailedRequest.class,
					send(action, prepared, List.of(37, 2), kept, secrets));

			assertEquals(List.of("GET /items"), requestsAtTheExternalSystem());
			assertEquals(List.of(), other.getAllServeEvents());
			assertPageThatEndsTheList(NodeErrorCode.NEXT_ADDRESS, page, failed);
			assertEquals("The list of the node getItems_1 gives a next URL with another address than the first request."
					+ " Examine the request in the workflow and the pagination in the invoker.", failed.message());
		}
		finally {
			other.stop();
		}
	}

	/** A line break ends a header, and the full text of the number needs 1 GB. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("cursorsThatTheTargetDoesNotAccept")
	void sendGivesAFailedRequestAndSendsNoOtherRequestWhenTheTargetDoesNotAcceptTheCursor(String description,
			Pagination pagination, String next, NodeErrorCode code) {
		answerInOrder(pageWithJson("1, 2", next), page("3", null));

		NodeResult.FailedRequest failed = assertInstanceOf(NodeResult.FailedRequest.class,
				execute(WITHOUT_VALUES, aConnector().withPagination(pagination)));

		assertEquals(List.of("GET /items"), requestsAtTheExternalSystem());
		assertAll(() -> assertEquals(code, failed.code()),
				() -> assertNull(failed.step(), "the authentication step"),
				() -> assertNull(failed.statusCode(), "the status code"),
				() -> assertNull(failed.response(), "the response"),
				() -> assertEquals(NOT_ACCEPTED, failed.message()));
	}

	/** Each argument: a description, the pagination, the JSON text of the cursor, and the code. */
	static Stream<Arguments> cursorsThatTheTargetDoesNotAccept() {
		Pagination header = cursorIn(null, "X-Continuation", null);
		return Stream.of(
				arguments("a line break in a header", header, "\"hidden4711\\r\\nX-Admin: 1\"",
						NodeErrorCode.INCORRECT_VALUE),
				arguments("a number with too many digits in a query parameter", BY_CURSOR, "1E+999999999",
						NodeErrorCode.INCORRECT_VALUE),
				arguments("an object in a query parameter", BY_CURSOR, "{ \"id\": \"hidden4711\" }",
						NodeErrorCode.WRONG_TYPE),
				arguments("an object in a header", header, "{ \"id\": \"hidden4711\" }", NodeErrorCode.WRONG_TYPE),
				arguments("a list in a header", header, "[ \"hidden4711\" ]", NodeErrorCode.WRONG_TYPE));
	}

	/** The cursor is correct. A line break of the new token ends the header, so the message names the header. */
	@Test
	void sendGivesTheMessageOfTheHeaderWhenTheNewTokenMakesTheHeaderOfAPageWithACursorIncorrect() {
		answerTheLoginsWith(token, "hidden4711\r\nX-Admin: 1");
		answerInOrder(json(200, page("1, 2", "c2")), json(401, REFUSED_BODY));

		NodeResult.FailedRequest failed = assertInstanceOf(NodeResult.FailedRequest.class,
				execute(WITH_THE_TOKEN, aConnector().withPagination(BY_CURSOR)));

		assertEquals(List.of(LOGIN, "GET /items", "GET /items?cursor=c2", LOGIN), requestsAtTheExternalSystem());
		assertAll(() -> assertEquals(NodeErrorCode.INCORRECT_VALUE, failed.code()),
				() -> assertEquals("The header Authorization of the node getItems_1 has a character that a header cannot"
						+ " have, for example a line break. Remove the character in the workflow.", failed.message()));
	}

	/**
	 * A next value has 65,536 characters or less, and each of these values has 1 more. The euro sign has 9 encoded
	 * characters in a URL, so the text of the next URL is much shorter. A JSON body accepts each cursor, so only this limit
	 * refuses the one here.
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("nextValuesAboveTheLimit")
	void sendGivesIncorrectValueAndSendsNoOtherRequestWhenTheNextValueIs1CharacterAboveTheLimit(String description,
			Pagination pagination, String next) {
		answerInOrder(page("1, 2", next), page("3", null));

		NodeResult.FailedRequest failed = assertInstanceOf(NodeResult.FailedRequest.class,
				execute(WITHOUT_VALUES, aConnector().withPagination(pagination)));

		assertEquals(List.of("GET /items"), requestsAtTheExternalSystem());
		assertAll(() -> assertEquals(NodeErrorCode.INCORRECT_VALUE, failed.code()),
				() -> assertNull(failed.step(), "the authentication step"),
				() -> assertNull(failed.statusCode(), "the status code"),
				() -> assertNull(failed.response(), "the response"),
				() -> assertEquals(NOT_ACCEPTED, failed.message()));
	}

	/** Each argument: a description, the pagination, and the text of the next value. */
	static Stream<Arguments> nextValuesAboveTheLimit() {
		return Stream.of(
				arguments("the encoded path and query of a next URL", BY_LINK,
						"/items?after=hidden4711" + "\u20ac".repeat(7_279) + "aaa"),
				arguments("the JSON text of a cursor, with its quotes", cursorIn(null, null, "variables.after"),
						"hidden4711" + "a".repeat(65_525)));
	}

	/**
	 * The first request has no cursor and no body, but the second one would have a body for its cursor. So the format is an
	 * error of the node before the first request.
	 */
	@ParameterizedTest(name = "{0}")
	@CsvSource({ "application/xml, /contentType, UNKNOWN_FORMAT", "text/plain, /request/body, WRONG_TYPE" })
	void prepareGivesTheErrorOfTheFormatWhenOnlyTheCursorOfALaterPageNeedsTheBody(String contentType, String field,
			NodeErrorCode code) {
		NodePreparationResult result = prepare("{url}/items",
				"\"contentType\": \"" + contentType + "\", " + WITHOUT_VALUES,
				aConnector().withPagination(cursorIn(null, null, "variables.after")));

		assertOnlyError(NODE + field, code, result);
		assertEquals(List.of(), requestsAtTheExternalSystem());
	}

	/** Without the token, the second request would have an incorrect media type and give no error. */
	@Test
	void sendPutsTheStepItemIntoTheMediaTypeWhenOnlyTheCursorOfALaterPageNeedsTheBody() {
		answerTheLoginsWith(token);
		answerInOrder(page("1, 2", "c2"), page("3", null));

		NodeResult result = execute("\"contentType\": \"application/{token}+json\", " + WITHOUT_VALUES,
				aConnector().withPagination(cursorIn(null, null, "variables.after")));

		assertEquals(List.of(1, 2, 3), itemsOf(result));
		assertEquals(List.of(NO_TARGET, "application/" + token + "+json"),
				requestsForPages().stream().map(request -> valuesOf(request.header("Content-Type"))).toList());
	}

	/**
	 * The path of the URL has the token. The first page gets the status code 401 for the token that the node before it
	 * kept, so the repeat of the page goes to the path with the new token.
	 */
	@Test
	void sendResolvesARelativeNextUrlAgainstTheUrlOfTheRepeatWhenTheFirstPageGot401() {
		answerTheLoginsWith(token, secondToken);
		answerInOrder(json(200, page("9", null)), json(401, REFUSED_BODY), json(200, page("1, 2", "?page=2")),
				json(200, page("3", null)));
		NodeConnectorFixture connector = aConnector().withPagination(BY_LINK).withLifetime("token", 3600);
		assertEquals(List.of(9), itemsOf(execute("{url}/items/{token}/list", WITHOUT_VALUES, connector)));
		externalSystem.resetRequests();

		NodeResult result = execute("{url}/items/{token}/list", WITHOUT_VALUES, connector);

		assertEquals(List.of(1, 2, 3), itemsOf(result));
		assertEquals(List.of("POST /items/" + token + "/list", LOGIN, "POST /items/" + secondToken + "/list",
				"POST /items/" + secondToken + "/list?page=2"), requestsAtTheExternalSystem());
	}

	/** The path of the URL has the token, and the external system gives relative URLs. */
	@Test
	void sendSendsTheRepeatAndEachLaterPageToTheUrlWithTheNewTokenWhenAPageInTheMiddleGets401() {
		answerTheLoginsWith(token, secondToken);
		answerInOrder(json(200, page("1, 2", "?page=2")), json(401, REFUSED_BODY), json(200, page("3, 4", "?page=3")),
				json(200, page("5", null)));

		NodeResult result = execute("{url}/items/{token}/list", WITHOUT_VALUES, aConnector().withPagination(BY_LINK));

		assertEquals(List.of(1, 2, 3, 4, 5), itemsOf(result));
		assertEquals(List.of(LOGIN, "POST /items/" + token + "/list", "POST /items/" + token + "/list?page=2", LOGIN,
				"POST /items/" + secondToken + "/list?page=2", "POST /items/" + secondToken + "/list?page=3"),
				requestsAtTheExternalSystem());
	}

	/** The first request has no such limit for its URL, but the encoded path and query of a next URL have it. */
	@Test
	void sendGivesIncorrectValueAndSendsNoRepeatWhenTheNewTokenMakesTheNextUrlTooLong() {
		answerTheLoginsWith(token, "hidden4711" + "a".repeat(65_526));
		answerInOrder(json(200, page("1, 2", "?page=2")), json(401, REFUSED_BODY));

		NodeResult.FailedRequest failed = assertInstanceOf(NodeResult.FailedRequest.class,
				execute("{url}/items/{token}/list", WITHOUT_VALUES, aConnector().withPagination(BY_LINK)));

		assertEquals(List.of(LOGIN, "POST /items/" + token + "/list", "POST /items/" + token + "/list?page=2", LOGIN),
				requestsAtTheExternalSystem());
		assertAll(() -> assertEquals(NodeErrorCode.INCORRECT_VALUE, failed.code()),
				() -> assertNull(failed.response(), "the response"),
				() -> assertEquals(NOT_ACCEPTED, failed.message()));
	}

	/** The external system could read the cursor of the URL for each page. */
	@Test
	void prepareGivesIncorrectValueAtTheUrlWhenTheQueryOfTheUrlHasTheTargetOfTheCursor() {
		NodePreparationResult result = prepare(systemUrl() + "/items?cursor=hidden4711", WITHOUT_VALUES,
				aConnector().withPagination(BY_CURSOR));

		assertOnlyError(NODE + "/url", NodeErrorCode.INCORRECT_VALUE, result);
		assertEquals(List.of(), requestsAtTheExternalSystem());
	}

	/** Also the first request, which has no cursor, does not go out. */
	@Test
	void prepareGivesWrongTypeAtTheParentOfTheTargetOfTheCursorWhenItIsNoObject() {
		NodePreparationResult result = prepare("{url}/items", """
				"request": { "body": { "variables": "hidden4711" } }""",
				aConnector().withPagination(cursorIn(null, null, "variables.after")));

		assertOnlyError(NODE + "/request/body/variables", NodeErrorCode.WRONG_TYPE, result);
		assertEquals(List.of(), requestsAtTheExternalSystem());
	}

	/** Executes the node {@code GET /items} 1 time, outside a LOOP and without a proxy. */
	private NodeResult execute(String fields, NodeConnectorFixture connector) {
		return execute(fields, connector, RunFixture.DEFAULT_LIMITS, DEFAULT_MAX_PAGES);
	}

	private NodeResult execute(String fields, NodeConnectorFixture connector, PathLimits limits, int maxPages) {
		return send(action, prepared(fields, connector, limits, maxPages), List.of(), kept, secrets);
	}

	/** Prepares a node with the method {@code POST}. */
	private NodePreparationResult prepare(String url, String fields, NodeConnectorFixture connector) {
		return action.prepare(node(ALIAS, operationOf("POST", url, fields), connector.build()));
	}

	/** Executes a node with the method {@code POST} 1 time. The preparation of the node finds no error. */
	private NodeResult execute(String url, String fields, NodeConnectorFixture connector) {
		return send(action, assertInstanceOf(PreparedNode.class, prepare(url, fields, connector)), List.of(), kept,
				secrets);
	}

	/** Executes a node with the method {@code POST} in the round 37, with the values of the run. */
	private NodeResult execute(String url, String fields, NodeConnectorFixture connector, RunValues values) {
		return send(action, preparedOperation(action, node(ALIAS, operationOf("POST", url, fields), connector.build())),
				List.of(37), values, kept, secrets);
	}

	/** @param value the JSON value at <code>{#getTicket_1.rs.body.$.value}</code> */
	private static FakeRunValues aValue(Object value) {
		return new FakeRunValues().withValue("{#getTicket_1.rs.body.$.value}", value);
	}

	private PreparedNode prepared(String fields, NodeConnectorFixture connector, PathLimits limits, int maxPages) {
		return preparedOperation(action,
				node(ALIAS, operationOf("GET", systemUrl() + "/items", fields), limits, maxPages, connector.build()));
	}

	/** The clock goes 61 seconds forward at the send of the first page, which is the second request, after the login. */
	private FakeNodeSecrets secretsUntilTheFirstPage() {
		AtomicInteger requests = new AtomicInteger();
		return FakeNodeSecrets.withProxy(() -> {
			if (requests.incrementAndGet() == 2) {
				now.set(START.plusSeconds(61));
			}
			return Optional.empty();
		});
	}

	private static NodeConnectorFixture aConnector() {
		return NodeConnectorFixture.aConnector(systemUrl()).withPagination(BY_OFFSET);
	}

	/** @return the pagination {@link #BY_OFFSET} with 1 of the 3 targets */
	private static Pagination offsetIn(String param, String header, String field) {
		return new Pagination("offset", param, header, field, null, "body.$.items", "body.$.total", null);
	}

	/** @return the pagination {@link #BY_CURSOR} with 1 of the 3 targets */
	private static Pagination cursorIn(String param, String header, String field) {
		return new Pagination("cursor", param, header, field, "body.$.next", "body.$.items", null, null);
	}

	/** @param start the default value of the query parameter {@code startAt} */
	private static Request withStartAtInTheQuery(BigDecimal start) {
		return new Request("POST", "{url}/items",
				List.of(new Parameter("startAt", "query", "integer", null, null, null, null, null, start)), List.of(),
				null);
	}

	/**
	 * @param type  the type of the field {@code paging.startAt} in the body of the invoker; {@code null} for no type
	 * @param start the default value of the field
	 */
	private static Request withStartAtInTheBody(String type, Object start) {
		Field startAt = new Field("startAt", null, type, null, null, null, null, null, start);
		return new Request("POST", "{url}/items", List.of(), List.of(), new Body("application/json", "object", null,
				List.of(new Field("paging", null, "object", null, null, null, List.of(startAt), null, null)), null));
	}

	private static void assertResponse(int statusCode, String contentType, NodeResult result) {
		NodeResult.Done done = assertInstanceOf(NodeResult.Done.class, result);
		assertAll(() -> assertEquals(statusCode, done.response().statusCode()),
				() -> assertEquals(List.of(contentType), done.response().headers().get("Content-Type")));
	}

	private static void assertAllItems(NodeResult result) {
		assertEquals(JsonFixture.valueOf(ALL_PAGES),
				JsonFixture.valueOf(assertInstanceOf(NodeResult.Done.class, result).response().body()));
	}

	private static void assertRefused(NodeResult result) {
		NodeResult.FailedRequest failed = assertInstanceOf(NodeResult.FailedRequest.class, result);
		assertAll(() -> assertEquals(NodeErrorCode.STATUS_CODE, failed.code()),
				() -> assertEquals(401, failed.statusCode()),
				() -> assertNull(failed.step(), "the authentication step"),
				() -> assertEquals(REFUSED_BODY, failed.response().body()));
	}

	/** The message names the node. It shows no text of a page and not the host. */
	private static void assertMessageWithoutAValue(NodeResult.FailedRequest failed) {
		assertAll(() -> assertTrue(failed.message().contains(ALIAS), "the alias in " + failed.message()),
				() -> assertFalse(failed.message().contains(HIDDEN), "a value in " + failed.message()),
				() -> assertFalse(failed.message().contains("127.0.0.1"), "the host in " + failed.message()));
	}

	/** The page came, and it ends the list. The node executed in the rounds 37 and 2. */
	private static void assertPageThatEndsTheList(NodeErrorCode code, String body, NodeResult.FailedRequest failed) {
		assertAll(() -> assertEquals(code, failed.code()), () -> assertEquals(ALIAS, failed.alias()),
				() -> assertEquals(List.of(37, 2), failed.round()), () -> assertEquals(NODE, failed.path()),
				() -> assertNull(failed.step(), "the authentication step"),
				() -> assertEquals(200, failed.statusCode()), () -> assertEquals(body, failed.response().body()));
	}

	/** @return the header {@code Authorization} of each request of the node, without the authentication steps */
	private static List<String> authorizationsOfThePages() {
		return requestsForPages().stream().map(request -> valuesOf(request.header("Authorization"))).toList();
	}

	private static List<?> itemsOf(NodeResult result) {
		String body = assertInstanceOf(NodeResult.Done.class, result).response().body();
		return (List<?>) ((Map<?, ?>) JsonFixture.valueOf(body)).get("items");
	}

	private static List<?> idsOf(NodeResult result) {
		return itemsOf(result).stream().map(item -> ((Map<?, ?>) item).get("id")).toList();
	}

	/**
	 * @param items the JSON texts of the array elements with a comma between them
	 * @param next  the text of the next value; {@code null} for the last page
	 */
	private static String page(String items, String next) {
		return pageWithJson(items, jsonOf(next));
	}

	/** @param next the JSON text of the next value */
	private static String pageWithJson(String items, String next) {
		return "{ \"items\": [ " + items + " ], \"next\": " + next + " }";
	}

	/** @return a page with 1 array element, whose body has this number of bytes */
	private static String pageOfBytes(int bytes, int id, int total) {
		String start = "{ \"items\": [ { \"id\": " + id + ", \"text\": \"";
		String end = "\" } ], \"total\": " + total + " }";
		return start + "x".repeat(bytes - start.length() - end.length()) + end;
	}

	/** The pages 1 to 4 of a list with 5 elements in pages of 2. They have no total number. */
	private static void answer4PagesOfWhichTheLastIsEmpty() {
		answerPage("1", json(200, "{ \"items\": [ 1, 2 ] }"));
		answerPage("2", json(200, "{ \"items\": [ 3, 4 ] }"));
		answerPage("3", json(200, "{ \"items\": [ 5 ] }"));
		answerPage("4", json(200, "{ \"items\": [] }"));
	}

	private static void answerPage(String page, ResponseDefinitionBuilder response) {
		externalSystem
			.stubFor(get(urlPathEqualTo("/items")).withQueryParam("page", equalTo(page)).willReturn(response));
	}

	private static void answerStart(String start, ResponseDefinitionBuilder response) {
		externalSystem.stubFor(itemsFrom(start).willReturn(response));
	}

	private static MappingBuilder itemsFrom(String start) {
		return get(urlPathEqualTo("/items")).withQueryParam("startAt", equalTo(start));
	}

	/** Each next request to {@code /items} or below it gets the next body, whatever the request has. */
	private static void answerInOrder(String... bodies) {
		answerInOrder(Stream.of(bodies).map(body -> json(200, body)).toArray(ResponseDefinitionBuilder[]::new));
	}

	private static void answerInOrder(ResponseDefinitionBuilder... responses) {
		String before = Scenario.STARTED;
		for (int i = 0; i < responses.length; i++) {
			String after = "after the response " + i;
			externalSystem.stubFor(any(urlPathMatching("/items(/.*)?")).inScenario("pages")
				.whenScenarioStateIs(before)
				.willSetStateTo(after)
				.willReturn(responses[i]));
			before = after;
		}
	}

	/** Each login gives the next token. The state of the external system is the last token that it gave. */
	private static void answerTheLoginsWith(String... tokens) {
		String before = Scenario.STARTED;
		for (String next : tokens) {
			externalSystem.stubFor(post("/login").inScenario("login")
				.whenScenarioStateIs(before)
				.willSetStateTo(next)
				.willReturn(json(200, "{ \"token\": " + jsonOf(next) + " }")));
			before = next;
		}
	}

	/** From now on, {@code GET /items} gives the status code 401, but for these start values with this token. */
	private static void acceptOnly(String accepted, String... starts) {
		externalSystem.stubFor(get(urlPathEqualTo("/items")).willReturn(json(401, REFUSED_BODY)));
		accept(accepted, starts);
	}

	private static void accept(String accepted, String... starts) {
		for (String start : starts) {
			externalSystem.stubFor(itemsFrom(start).withHeader("Authorization", equalTo("Bearer " + accepted))
				.willReturn(json(200, PAGES.get(start))));
		}
	}

	private static ResponseDefinitionBuilder json(int statusCode, String body) {
		return aResponse().withStatus(statusCode).withHeader("Content-Type", "application/json").withBody(body);
	}

	/** @return the method, the path and the query of each request, in the order of arrival */
	private static List<String> requestsAtTheExternalSystem() {
		return requests().stream().map(request -> request.getMethod() + " " + request.getUrl()).toList();
	}

	/** @return the requests of the node, without the ones of the authentication steps */
	private static List<LoggedRequest> requestsForPages() {
		return externalSystem.findAll(anyRequestedFor(urlPathMatching("/items(/.*)?")));
	}

	private static List<LoggedRequest> requests() {
		return externalSystem.findAll(anyRequestedFor(anyUrl()));
	}

	/** @return the values with a comma between them, so a target that a request has 2 times is visible */
	private static String valuesOf(MultiValue target) {
		return target.isPresent() ? String.join(",", target.values()) : NO_TARGET;
	}

	private static String textOf(LoggedRequest request) {
		return new String(request.getBody(), StandardCharsets.UTF_8);
	}

	/** @return the value of the field in another field of the JSON body of the request */
	private static Object fieldOf(LoggedRequest request, String parent, String name) {
		return ((Map<?, ?>) ((Map<?, ?>) JsonFixture.valueOf(textOf(request))).get(parent)).get(name);
	}

	private static String systemUrl() {
		return "http://127.0.0.1:" + externalSystem.port();
	}

	/**
	 * A place of the start value.
	 *
	 * @param path       the path of the field below the field {@code request} of the node
	 * @param pagination the pagination whose target is the field
	 * @param fields     the other fields of the node, with the text {@code START} in place of the JSON value
	 * @param reader     gives the value of the field in a request; the JSON text for a field of a JSON body
	 */
	private record StartField(String path, Pagination pagination, String fields,
			Function<LoggedRequest, String> reader) {

		String fieldsWith(String value) {
			return fields.replace("START", value);
		}

		/** The name of a test shows the place. */
		@Override
		public String toString() {
			return path;
		}

	}

}
