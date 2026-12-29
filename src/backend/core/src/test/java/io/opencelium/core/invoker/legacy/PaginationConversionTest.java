package io.opencelium.core.invoker.legacy;

import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import com.sun.management.ThreadMXBean;

import org.assertj.core.groups.Tuple;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.ThrowingSupplier;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.common.invoker.Invoker;
import io.opencelium.common.invoker.Operation;
import io.opencelium.core.invoker.check.InvokerCheckRun;
import io.opencelium.core.invoker.check.InvokerCheckService;
import io.opencelium.core.invoker.model.CheckError;
import io.opencelium.core.invoker.model.CheckResult;
import io.opencelium.core.invoker.model.InvokerConfig;
import io.opencelium.core.invoker.model.InvokerWarning;
import io.opencelium.core.invoker.model.XmlElement;
import io.opencelium.core.settings.SettingReader;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.params.provider.Arguments.arguments;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

/**
 * The converter makes the pagination of an operation of format version 1 from an old element {@code pagination}:
 * <ul>
 * <li>Only an operation with {@code type="page"} gets a pagination: its own old {@code pagination}, else the old
 * {@code pagination} of the root element. The old {@code pagination} of another operation goes away with the warning
 * {@code pagination-removed}.</li>
 * <li>The element {@code offset}, {@code page}, {@code cursor} or {@code link} gives the paging kind. The place of its
 * placeholder <code>@{kind}</code> in the request, a pair of the query string, a header item or a field of the body,
 * gives the target {@code param}, {@code header} or {@code field}. The text of the element gives the start value, the
 * default value of the target, and an empty {@code offset} or {@code page} gives 0.</li>
 * <li>{@code ref} of {@code result}, {@code size} and {@code has_more} gives {@code items}, {@code total} and
 * {@code more}, and {@code ref} of {@code cursor} or {@code link} gives {@code next}: {@code response.body.$.x} becomes
 * {@code body.$.x}, and {@code response.header.$.X} becomes {@code header.$.X}.</li>
 * <li>Each other element whose placeholder <code>@{x}</code> is in the request gives the parameter, the header or the
 * field at that place, with the text of the element as its default value. An empty {@code limit} gives 0, and another
 * empty element gives no default value. Each other element without its placeholder goes away with the warning
 * {@code pagination-part-removed}. The attribute {@code action} of each part of the pagination goes away without a
 * warning.</li>
 * <li>A converted pagination that breaks a rule of the pagination goes away with the warning
 * {@code pagination-removed}, and the converted invoker has no error.</li>
 * <li>Each text that the pagination rules add counts against the size limit of the conversion, and a converted invoker
 * above the limit gets the error about the whole file.</li>
 * </ul>
 * The tests read each old file through the check, so that the result is the converted invoker as the check gives it,
 * after each rule that needs the check. A converted invoker is compared with the invoker model of its expected file of
 * format version 1. A warning has the line number and the element path of its old part: the old {@code pagination} of
 * an operation is a child element of the operation, and each part of the pagination is a child element of it, without
 * a position, because a pagination has 1 element of each name. The position of an old operation counts among the
 * operations of the old file, from 1.
 */
class PaginationConversionTest {

	/** The check with the size limit of 1 MB, so that the converted invoker of each test file is below it. */
	private static final InvokerCheckService CHECK = InvokerCheckRun.checkService(oneMegabyte());

	private static final String OPERATION_1 = "/invoker/operations/operation[1]";

	private static final String OPERATION_2 = "/invoker/operations/operation[2]";

	/** A size limit of the XML form that no conversion of a test file passes. */
	private static final long NO_LIMIT = Long.MAX_VALUE;

	/** The limit of 1 MB of the check in bytes. */
	private static final int ONE_MEGABYTE = 1_048_576;

	/** The number of places that the text of 1 pagination element goes into, in the old files above the size limit. */
	private static final int PLACES = 40;

	/** The number of characters of that text. */
	private static final int LONG_TEXT = 30_000;

	private static final String LONG_TEXT_VALUE = "a".repeat(LONG_TEXT);

	/**
	 * The size limit of the conversion in bytes. Each old file above the size limit has fewer bytes, and the texts that
	 * the pagination rules add have more.
	 */
	private static final long PAGINATION_LIMIT = 100_000;

	/** The responses of each old operation: the {@code success} status 200 and the {@code fail} status 401. */
	private static final String RESPONSES = "<responses><response status=\"200\"/><response status=\"401\"/></responses>";

	/**
	 * The parts of an old pagination of the paging kind {@code offset}: an empty {@code offset} and the {@code limit} 5,
	 * each with its placeholder in a pair of {@link #EXAMPLE_ENDPOINT}, and {@code size} and {@code result}.
	 */
	private static final String EXAMPLE_PARTS = """
			<offset/>
			<limit>5</limit>
			<size ref="response.body.$.total"/>
			<result ref="response.body.$.items"/>""";

	private static final String EXAMPLE_ENDPOINT = "{url}/items?offset=@{offset}&amp;limit=@{limit}";

	/** The converted operation {@code ListItems} with {@link #EXAMPLE_ENDPOINT} and {@link #EXAMPLE_PARTS}. */
	private static final String EXAMPLE_CONVERTED = operation("ListItems",
			request("GET", "{url}/items", params(queryParam("offset", "0") + queryParam("limit", "5"))),
			"<pagination kind=\"offset\" param=\"offset\" items=\"body.$.items\" total=\"body.$.total\"/>");

	/** The time bound of the bound tests in seconds. */
	private static final int BOUND_SECONDS = 5;

	/** The size limit in MB of the check of the first 2 bound tests. */
	private static final int BOUND_LIMIT_MB = 10;

	private static final InvokerCheckService BOUND_CHECK = InvokerCheckRun.checkService(megabytes(BOUND_LIMIT_MB));

	/** The number of elements without a place in the pagination of the root element of the first bound test. */
	private static final int ROOT_PARTS = 40_000;

	/** The number of operations with {@code type="page"} of the first bound test. */
	private static final int ROOT_PAGE_OPERATIONS = 40_000;

	/** The largest number of MB that the check of the first bound test allocates. */
	private static final long MAX_ROOT_ALLOCATED_MB = 512;

	/** The number of elements with 1 name and a place in the pagination of the root element of the fourth bound test. */
	private static final int PLACED_PARTS = 160_000;

	/** The number of operations with {@code type="page"} and a request of the fourth bound test. */
	private static final int PLACED_PAGE_OPERATIONS = 40_000;

	/** The largest number of MB that the check of the fourth bound test allocates. */
	private static final long MAX_PLACED_ALLOCATED_MB = 768;

	/** The number of characters of the name of the parent field of the second bound test. */
	private static final int LONG_FIELD_NAME = 2_000_000;

	/** The number of child fields of that field. */
	private static final int CHILD_FIELDS = 200_000;

	/** The largest number of MB that the check of the second bound test allocates. */
	private static final long MAX_FIELDS_ALLOCATED_MB = 1_024;

	/** The number of characters of the text of the pagination element of the third bound test. */
	private static final int PLACE_TEXT = 4_000_000;

	/** The number of fields with the placeholder of that element. */
	private static final int PLACE_FIELDS = 80_000;

	/** The size limit in MB of the conversion and of the check of the third bound test. */
	private static final int PLACE_LIMIT_MB = 8;

	private static final InvokerCheckService PLACE_CHECK = InvokerCheckRun.checkService(megabytes(PLACE_LIMIT_MB));

	/** The largest number of MB that the conversion and the check of the third bound test each allocate. */
	private static final long MAX_PLACES_ALLOCATED_MB = 1_024;

	private final LegacyInvokerConverter converter = new LegacyInvokerConverter();

	@ParameterizedTest(name = "{0}")
	@MethodSource("paginationRules")
	void checkGivesThePaginationOfTheOperationWithoutAWarningWhenTheOldOperationHasAPaginationWithARule(String rule,
			String oldOperation, String convertedOperation) {
		CheckResult result = assertConvertedTo(oldFile("", oldOperation), convertedFile(convertedOperation));

		assertThat(result.warnings()).as("the conversion warnings").isEmpty();
	}

	static Stream<Arguments> paginationRules() {
		return Stream.of(
				arguments("an empty offset and a limit in the query string",
						pageOperation("ListItems", get(EXAMPLE_ENDPOINT), pagination(EXAMPLE_PARTS)), EXAMPLE_CONVERTED),
				arguments("an offset with a text in a pair with another name",
						pageOperation("SearchIssues",
								get("{url}/rest/api/3/search?startAt=@{offset}&amp;maxResults=@{limit}"),
								pagination("""
										<offset>10</offset>
										<limit>50</limit>
										<size ref="response.body.$.total"/>
										<result ref="response.body.$.issues"/>""")),
						operation("SearchIssues",
								request("GET", "{url}/rest/api/3/search",
										params(queryParam("startAt", "10") + queryParam("maxResults", "50"))),
								"<pagination kind=\"offset\" param=\"startAt\" items=\"body.$.issues\" "
										+ "total=\"body.$.total\"/>")),
				arguments("an offset in a pair with an encoded name",
						pageOperation("ListOrders", get("{url}/Orders?%24skip=@{offset}&amp;%24top=@{limit}"),
								pagination(EXAMPLE_PARTS)),
						operation("ListOrders",
								request("GET", "{url}/Orders", params(queryParam("$skip", "0") + queryParam("$top", "5"))),
								"<pagination kind=\"offset\" param=\"$skip\" items=\"body.$.items\" "
										+ "total=\"body.$.total\"/>")),
				arguments("a page with a text in a header item, and has_more in the headers",
						pageOperation("ListProjects",
								get("{url}/projects", "<item name=\"X-Page\" type=\"string\">@{page}</item>"),
								pagination("""
										<page>1</page>
										<result ref="response.body.$.values"/>
										<has_more ref="response.header.$.X-Has-More"/>""")),
						operation("ListProjects",
								request("GET", "{url}/projects", "<headers><header name=\"X-Page\">1</header></headers>"),
								"<pagination kind=\"page\" header=\"X-Page\" items=\"body.$.values\" "
										+ "more=\"header.$.X-Has-More\"/>")),
				arguments("an empty page in a field of the body, and size in the headers",
						pageOperation("SearchProjects",
								post("{url}/projects/search", "<field name=\"query\" type=\"string\">open</field>"
										+ "<field name=\"page\" type=\"integer\">@{page}</field>"),
								pagination("""
										<page/>
										<size ref="response.header.$.X-Total-Count"/>
										<result ref="response.body.$.projects"/>""")),
						operation("SearchProjects",
								request("POST", "{url}/projects/search",
										jsonBody("<field name=\"query\" type=\"string\">open</field>"
												+ "<field name=\"page\" type=\"integer\">0</field>")),
								"<pagination kind=\"page\" field=\"page\" items=\"body.$.projects\" "
										+ "total=\"header.$.X-Total-Count\"/>")),
				arguments("an empty cursor in a child field of the body",
						pageOperation("ListRepositories",
								post("{url}/graphql", "<field name=\"variables\" type=\"object\">"
										+ "<field name=\"after\" type=\"string\">@{cursor}</field></field>"),
								pagination("""
										<cursor ref="response.body.$.data.pageInfo.endCursor"/>
										<has_more ref="response.body.$.data.pageInfo.hasNextPage"/>
										<result ref="response.body.$.data.nodes"/>""")),
						operation("ListRepositories",
								request("POST", "{url}/graphql", jsonBody("<field name=\"variables\" type=\"object\">"
										+ "<field name=\"after\" type=\"string\"/></field>")),
								"<pagination kind=\"cursor\" field=\"variables.after\" "
										+ "next=\"body.$.data.pageInfo.endCursor\" items=\"body.$.data.nodes\" "
										+ "more=\"body.$.data.pageInfo.hasNextPage\"/>")),
				arguments("a cursor with a text in the query string",
						pageOperation("ListChannels", get("{url}/conversations.list?cursor=@{cursor}"),
								pagination("""
										<cursor ref="response.body.$.response_metadata.next_cursor">first</cursor>
										<result ref="response.body.$.channels"/>""")),
						operation("ListChannels",
								request("GET", "{url}/conversations.list", params(queryParam("cursor", "first"))),
								"<pagination kind=\"cursor\" param=\"cursor\" "
										+ "next=\"body.$.response_metadata.next_cursor\" items=\"body.$.channels\"/>")),
				arguments("an empty cursor in the query string",
						pageOperation("ListChannels", get("{url}/conversations.list?cursor=@{cursor}"),
								pagination("""
										<cursor ref="response.body.$.response_metadata.next_cursor"/>
										<result ref="response.body.$.channels"/>""")),
						operation("ListChannels",
								request("GET", "{url}/conversations.list", params(queryParam("cursor", ""))),
								"<pagination kind=\"cursor\" param=\"cursor\" "
										+ "next=\"body.$.response_metadata.next_cursor\" items=\"body.$.channels\"/>")),
				arguments("a link in the body",
						pageOperation("ListUsers", get("{url}/users"), pagination("""
								<link ref="response.body.$.links.next"/>
								<result ref="response.body.$.value"/>""")),
						operation("ListUsers", request("GET", "{url}/users", ""),
								"<pagination kind=\"link\" next=\"body.$.links.next\" items=\"body.$.value\"/>")),
				arguments("a link in the headers",
						pageOperation("ListUsers", get("{url}/users"), pagination("""
								<link ref="response.header.$.link.next"/>
								<result ref="response.body.$.users"/>""")),
						operation("ListUsers", request("GET", "{url}/users", ""),
								"<pagination kind=\"link\" next=\"header.$.link.next\" items=\"body.$.users\"/>")),
				arguments("another element in a header item",
						pageOperation("ListItems",
								get("{url}/items?offset=@{offset}",
										"<item name=\"X-Page-Size\" type=\"string\">@{limit}</item>"),
								pagination("""
										<offset/>
										<limit>20</limit>
										<result ref="response.body.$.items"/>""")),
						operation("ListItems",
								request("GET", "{url}/items", params(queryParam("offset", "0"))
										+ "<headers><header name=\"X-Page-Size\">20</header></headers>"),
								"<pagination kind=\"offset\" param=\"offset\" items=\"body.$.items\"/>")),
				arguments("another element in a field of the body",
						pageOperation("SearchItems",
								post("{url}/items/search", "<field name=\"offset\" type=\"integer\">@{offset}</field>"
										+ "<field name=\"pageSize\" type=\"integer\">@{pageSize}</field>"),
								pagination("""
										<offset/>
										<pageSize>50</pageSize>
										<result ref="response.body.$.items"/>""")),
						operation("SearchItems",
								request("POST", "{url}/items/search",
										jsonBody("<field name=\"offset\" type=\"integer\">0</field>"
												+ "<field name=\"pageSize\" type=\"integer\">50</field>")),
								"<pagination kind=\"offset\" field=\"offset\" items=\"body.$.items\"/>")),
				arguments("an empty limit",
						pageOperation("ListItems", get(EXAMPLE_ENDPOINT), pagination("""
								<offset/>
								<limit/>
								<result ref="response.body.$.items"/>""")),
						operation("ListItems",
								request("GET", "{url}/items",
										params(queryParam("offset", "0") + queryParam("limit", "0"))),
								"<pagination kind=\"offset\" param=\"offset\" items=\"body.$.items\"/>")),
				arguments("another element with a text in the query string",
						pageOperation("ListIssues", get("{url}/issues?page=@{page}&amp;sort=@{sort}"),
								pagination("""
										<page>1</page>
										<sort>created</sort>
										<result ref="response.body.$.issues"/>""")),
						operation("ListIssues",
								request("GET", "{url}/issues",
										params(queryParam("page", "1") + queryParam("sort", "created"))),
								"<pagination kind=\"page\" param=\"page\" items=\"body.$.issues\"/>")),
				arguments("another empty element in the query string",
						pageOperation("ListIssues", get("{url}/issues?page=@{page}&amp;sort=@{sort}"),
								pagination("""
										<page>1</page>
										<sort/>
										<result ref="response.body.$.issues"/>""")),
						operation("ListIssues",
								request("GET", "{url}/issues", params(queryParam("page", "1") + queryParam("sort", ""))),
								"<pagination kind=\"page\" param=\"page\" items=\"body.$.issues\"/>")),
				arguments("a brace that starts no placeholder and the placeholder of an item, in the query string and in "
						+ "a header item",
						pageOperation("ListIssues",
								get("{url}/issues?page=@{page}&amp;filter=@{filter}&amp;callback=@{callback}",
										"<item name=\"X-Filter\" type=\"string\">@{filter}</item>"),
								pagination("""
										<page>1</page>
										<filter>{"state":"open"}</filter>
										<callback>{url}/hooks</callback>
										<result ref="response.body.$.issues"/>""")),
						operation("ListIssues",
								request("GET", "{url}/issues",
										params(queryParam("page", "1") + queryParam("filter", "\\{\"state\":\"open\"}")
												+ queryParam("callback", "{url}/hooks"))
												+ "<headers><header name=\"X-Filter\">\\{\"state\":\"open\"}</header>"
												+ "</headers>"),
								"<pagination kind=\"page\" param=\"page\" items=\"body.$.issues\"/>")),
				arguments("a brace that starts no placeholder and the placeholder of an item, in fields of the body",
						pageOperation("SearchItems",
								post("{url}/items/search", "<field name=\"offset\" type=\"integer\">@{offset}</field>"
										+ "<field name=\"filter\" type=\"string\">@{filter}</field>"
										+ "<field name=\"callback\" type=\"string\">@{callback}</field>"),
								pagination("""
										<offset/>
										<filter>{"state":"open"}</filter>
										<callback>{url}/hooks</callback>
										<result ref="response.body.$.items"/>""")),
						operation("SearchItems",
								request("POST", "{url}/items/search",
										jsonBody("<field name=\"offset\" type=\"integer\">0</field>"
												+ "<field name=\"filter\" type=\"string\">\\{\"state\":\"open\"}</field>"
												+ "<field name=\"callback\" type=\"string\">{url}/hooks</field>")),
								"<pagination kind=\"offset\" field=\"offset\" items=\"body.$.items\"/>")),
				arguments("the attribute action of each part",
						pageOperation("ListItems", get(EXAMPLE_ENDPOINT), pagination("""
								<offset action="write"/>
								<limit action="read">5</limit>
								<size action="read" ref="response.body.$.total"/>
								<result action="collect" ref="response.body.$.items"/>""")),
						EXAMPLE_CONVERTED));
	}

	/**
	 * The old root element has a pagination, and the old operations are: 2 operations with {@code type="page"} and
	 * without their own pagination, whose pairs of the query string have other names; 1 operation with
	 * {@code type="page"} and its own pagination of the kind {@code cursor}; and 1 operation without
	 * {@code type="page"}. The pagination of the root element goes into the first 2, with the target of each, and the
	 * converted invoker has no pagination outside an operation.
	 */
	@Test
	void checkGivesEachPageOperationWithoutItsOwnPaginationThePaginationOfTheRootWhenTheOldRootHasAPagination() {
		String rootPagination = "  <pagination>\n"
				+ "    <offset/>\n"
				+ "    <limit>25</limit>\n"
				+ "    <size ref=\"response.body.$.total\"/>\n"
				+ "    <result ref=\"response.body.$.items\"/>\n"
				+ "  </pagination>\n";
		String oldFile = oldFile(rootPagination,
				pageOperation("ListIssues", get("{url}/issues?offset=@{offset}&amp;limit=@{limit}"), "")
						+ pageOperation("ListProjects", get("{url}/projects?start=@{offset}&amp;max=@{limit}"), "")
						+ pageOperation("ListUsers", get("{url}/users?cursor=@{cursor}"), pagination("""
								<cursor ref="response.body.$.next"/>
								<result ref="response.body.$.users"/>"""))
						+ oldOperation("name=\"GetStatus\" type=\"\"", get("{url}/status"), ""));

		CheckResult result = assertConvertedTo(oldFile, convertedFile(
				operation("ListIssues",
						request("GET", "{url}/issues", params(queryParam("offset", "0") + queryParam("limit", "25"))),
						"<pagination kind=\"offset\" param=\"offset\" items=\"body.$.items\" total=\"body.$.total\"/>")
						+ operation("ListProjects",
								request("GET", "{url}/projects",
										params(queryParam("start", "0") + queryParam("max", "25"))),
								"<pagination kind=\"offset\" param=\"start\" items=\"body.$.items\" "
										+ "total=\"body.$.total\"/>")
						+ operation("ListUsers", request("GET", "{url}/users", params(queryParam("cursor", ""))),
								"<pagination kind=\"cursor\" param=\"cursor\" next=\"body.$.next\" "
										+ "items=\"body.$.users\"/>")
						+ operation("GetStatus", request("GET", "{url}/status", ""), "")));

		assertThat(result.warnings()).as("the conversion warnings").isEmpty();
	}

	/**
	 * The converted pagination breaks a rule of the pagination, so the converter removes it, and the old
	 * {@code pagination} of the operation 1 gives the warning. The rest of the operation is not a part of this test.
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("paginationsThatBreakARule")
	void checkRemovesThePaginationWithPaginationRemovedWhenTheConvertedPaginationBreaksARule(String rule,
			String oldOperation) {
		String oldFile = oldFile("", oldOperation);

		CheckResult result = check(oldFile);

		assertThat(result.errors()).as("the errors of the converted invoker").isEmpty();
		assertThat(result.converted()).as("the file is converted").isTrue();
		assertThat(result.invoker().operations()).as("the operations")
			.singleElement()
			.extracting(Operation::pagination)
			.as("the pagination of the operation")
			.isNull();
		assertThat(result.warnings()).as("the conversion warnings")
			.extracting(InvokerWarning::line, InvokerWarning::path, warning -> warning.code().code())
			.containsExactly(tuple(lineOf(oldFile, "<pagination>"), OPERATION_1 + "/pagination", "pagination-removed"));
	}

	static Stream<Arguments> paginationsThatBreakARule() {
		return Stream.of(
				arguments("an offset without its placeholder in the request",
						pageOperation("ListItems", get("{url}/items"), pagination("""
								<offset/>
								<result ref="response.body.$.items"/>"""))),
				arguments("an offset in a field of the body with the type string",
						pageOperation("SearchItems",
								post("{url}/items/search", "<field name=\"offset\" type=\"string\">@{offset}</field>"),
								pagination("""
										<offset/>
										<result ref="response.body.$.items"/>"""))),
				arguments("a result that is not a definite path",
						pageOperation("ListItems", get("{url}/items?offset=@{offset}"), pagination("""
								<offset/>
								<result ref="response.body.$.items[*]"/>"""))),
				arguments("a result in the headers",
						pageOperation("ListItems", get("{url}/items?offset=@{offset}"), pagination("""
								<offset/>
								<result ref="response.header.$.X-Items"/>"""))),
				arguments("no result",
						pageOperation("ListItems", get("{url}/items?offset=@{offset}"), pagination("""
								<offset/>
								<size ref="response.body.$.total"/>"""))),
				arguments("2 elements of a paging kind",
						pageOperation("ListItems", get("{url}/items?offset=@{offset}&amp;page=@{page}"), pagination("""
								<offset/>
								<page/>
								<result ref="response.body.$.items"/>"""))),
				arguments("no element of a paging kind",
						pageOperation("ListItems", get("{url}/items"), pagination("""
								<result ref="response.body.$.items"/>"""))),
				arguments("a link without ref",
						pageOperation("ListUsers", get("{url}/users"), pagination("""
								<link/>
								<result ref="response.body.$.value"/>"""))));
	}

	/**
	 * The old {@code pagination} of the operation 1 has an element without its placeholder in the request. The element
	 * goes away with its warning, and the rest of the pagination converts as without the element.
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("elementsWithoutTheirPlaceholder")
	void checkGivesPaginationPartRemovedAtTheOldElementWhenAnElementOfThePaginationHasNoPlaceholderInTheRequest(
			String element, String name) {
		String oldFile = oldFile("", pageOperation("ListItems", get("{url}/items?offset=@{offset}"),
				pagination("<offset/>\n" + element + "\n<result ref=\"response.body.$.items\"/>")));

		CheckResult result = assertConvertedTo(oldFile,
				convertedFile(operation("ListItems", request("GET", "{url}/items", params(queryParam("offset", "0"))),
						"<pagination kind=\"offset\" param=\"offset\" items=\"body.$.items\"/>")));

		assertThat(result.warnings()).as("the conversion warnings")
			.extracting(InvokerWarning::line, InvokerWarning::path, warning -> warning.code().code())
			.containsExactly(
					tuple(lineOf(oldFile, element), OPERATION_1 + "/pagination/" + name, "pagination-part-removed"));
	}

	static Stream<Arguments> elementsWithoutTheirPlaceholder() {
		return Stream.of(arguments("<limit>5</limit>", "limit"), arguments("<limit/>", "limit"),
				arguments("<sort>created</sort>", "sort"));
	}

	/**
	 * The operation 1 has {@code type="page"} and keeps its pagination. The operation 2 has another type or none, and
	 * its own old pagination of the kind {@code link}, which needs no placeholder in the request: the converter removes
	 * it, and the old {@code pagination} of the operation 2 gives the warning.
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("operationsWithoutTypePage")
	void checkRemovesThePaginationWithPaginationRemovedWhenTheOldOperationWithAPaginationHasNoTypePage(
			String attributes) {
		String oldFile = oldFile("", pageOperation("ListItems", get(EXAMPLE_ENDPOINT), pagination(EXAMPLE_PARTS))
				+ oldOperation(attributes, get("{url}/users"), pagination("""
						<link ref="response.body.$.links.next"/>
						<result ref="response.body.$.value"/>""")));

		CheckResult result = assertConvertedTo(oldFile,
				convertedFile(EXAMPLE_CONVERTED + operation("ListUsers", request("GET", "{url}/users", ""), "")));

		assertThat(result.warnings()).as("the conversion warnings")
			.extracting(InvokerWarning::line, InvokerWarning::path, warning -> warning.code().code())
			.containsExactly(
					tuple(linesOf(oldFile, "<pagination>").get(1), OPERATION_2 + "/pagination", "pagination-removed"));
	}

	static Stream<String> operationsWithoutTypePage() {
		return Stream.of("name=\"ListUsers\" type=\"\"", "name=\"ListUsers\"", "name=\"ListUsers\" type=\"list\"");
	}

	/**
	 * A text of {@value #LONG_TEXT} characters of 1 pagination element goes into each of {@value #PLACES} places, so the
	 * pagination rules add at least {@value #PLACES} times {@value #LONG_TEXT} bytes, 1,200,000 bytes, to the XML form:
	 * more than the limit of {@value #PAGINATION_LIMIT} bytes, and the conversion is too large, also when the old file
	 * has fewer bytes than the limit. Without a limit, the same file gives the text at each of the {@value #PLACES}
	 * places.
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("filesAboveTheLimit")
	void convertGivesATooLargeConversionWhenTheTextsThatThePaginationRulesAddPassTheLimit(String rule,
			String oldFile, Function<XmlElement, List<String>> addedTexts, String text) {
		assertThat(oldFile.getBytes(StandardCharsets.UTF_8)).as("the bytes of the old file")
			.hasSizeLessThan((int) PAGINATION_LIMIT);

		Conversion limited = converter.convert(InvokerCheckRun.treeOf(oldFile), PAGINATION_LIMIT);
		Conversion unlimited = converter.convert(InvokerCheckRun.treeOf(oldFile), NO_LIMIT);

		assertThat(limited.tooLarge()).as("the conversion with the limit is too large").isTrue();
		assertThat(unlimited.tooLarge()).as("the conversion without a limit is too large").isFalse();
		assertThat(addedTexts.apply(unlimited.invoker())).as("the texts at the places of the long text")
			.hasSize(PLACES)
			.allMatch(text::equals, "equal to the long text");
	}

	/**
	 * The texts that the pagination rules add to the XML form have more than 1,200,000 bytes, more than the limit of
	 * 1 MB, 1,048,576 bytes, and the old file has fewer bytes than the limit. The check gives the error about the whole
	 * file.
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("filesAboveTheLimit")
	void checkGivesInvokerTooLargeWithoutLineAndPathWhenTheTextsThatThePaginationRulesAddPassTheLimit(String rule,
			String oldFile, Function<XmlElement, List<String>> addedTexts, String text) {
		assertThat(oldFile.getBytes(StandardCharsets.UTF_8)).as("the bytes of the old file")
			.hasSizeLessThan(ONE_MEGABYTE);

		CheckResult result = check(oldFile);

		assertThat(result.converted()).as("the file is converted").isTrue();
		assertThat(result.errors()).as("the errors of the converted invoker")
			.extracting(CheckError::line, CheckError::path, error -> error.code().code())
			.containsExactly(tuple(null, null, "invoker-too-large"));
	}

	/**
	 * @return 3 old files with 1 long text once, each with the reader of the texts at the places of the long text in the
	 *         converted invoker, and the text that each place gets:
	 *         <ul>
	 *         <li>the text {@link #LONG_TEXT_VALUE} of the old element {@code sort} in the pagination of 1 operation
	 *         whose endpoint has {@value #PLACES} pairs with its placeholder: the default values of the parameters
	 *         {@code sort};</li>
	 *         <li>the same element in the pagination of the root element, with {@value #PLACES} operations with
	 *         {@code type="page"}, each with 1 pair with its placeholder: the same default values;</li>
	 *         <li>a {@code ref} of {@code result} with a name of {@value #LONG_TEXT} characters in the pagination of the
	 *         root element, with the same operations: the {@code items} of the pagination of each operation, the path
	 *         {@code body.$.} and the name.</li>
	 *         </ul>
	 */
	static Stream<Arguments> filesAboveTheLimit() {
		String pairs = IntStream.range(0, PLACES)
			.mapToObj(number -> "sort%02d=@{sort}".formatted(number))
			.collect(Collectors.joining("&amp;"));
		String operations = IntStream.range(0, PLACES)
			.mapToObj(number -> pageOperation("List%02d".formatted(number),
					get("{url}/list%02d?offset=@{offset}&amp;sort=@{sort}".formatted(number)), ""))
			.collect(Collectors.joining());
		String offsetOperations = IntStream.range(0, PLACES)
			.mapToObj(number -> pageOperation("List%02d".formatted(number),
					get("{url}/list%02d?offset=@{offset}".formatted(number)), ""))
			.collect(Collectors.joining());
		String parts = "<offset/>\n<sort>" + LONG_TEXT_VALUE + "</sort>\n<result ref=\"response.body.$.items\"/>";
		String longRef = "<offset/>\n<result ref=\"response.body.$." + LONG_TEXT_VALUE + "\"/>";
		Function<XmlElement, List<String>> sortValues = invoker -> sortParameters(invoker).stream()
			.map(XmlElement::text)
			.toList();
		Function<XmlElement, List<String>> itemsPaths = invoker -> invoker.child("operations").children("operation")
			.stream()
			.map(operation -> operation.child("pagination"))
			.map(pagination -> pagination == null ? null : pagination.attribute("items"))
			.toList();
		return Stream.of(
				arguments("1 operation with many places",
						oldFile("", pageOperation("ListItems", get("{url}/items?offset=@{offset}&amp;" + pairs),
								pagination(parts))),
						sortValues, LONG_TEXT_VALUE),
				arguments("the root element and many operations", oldFile(pagination(parts), operations), sortValues,
						LONG_TEXT_VALUE),
				arguments("a long ref of the root element and many operations",
						oldFile(pagination(longRef), offsetOperations), itemsPaths, "body.$." + LONG_TEXT_VALUE));
	}

	/**
	 * The old pagination of the page operation has the element {@code limit} without its placeholder in the request,
	 * which gives {@code pagination-part-removed}, and the request has the header item {@code Content-Type} and no body,
	 * which gives {@code content-type-header-removed}. The pagination stands before or after the request in the old
	 * operation: it converts the same in the 2 places, and the 2 warnings are in the order of the file.
	 */
	@ParameterizedTest(name = "the pagination before the request: {0}")
	@ValueSource(booleans = { true, false })
	void checkGivesTheSamePaginationAndTheWarningsInTheOrderOfTheFileWhenThePaginationStandsBeforeOrAfterTheRequest(
			boolean paginationFirst) {
		String oldFile = oldFile("", operationWithLayout(paginationFirst, """
				<offset/>
				<limit>5</limit>
				<result ref="response.body.$.items"/>"""));

		CheckResult result = assertConvertedTo(oldFile,
				convertedFile(operation("ListItems", request("GET", "{url}/items", params(queryParam("offset", "0"))),
						"<pagination kind=\"offset\" param=\"offset\" items=\"body.$.items\"/>")));

		Tuple paginationWarning = tuple(lineOf(oldFile, "<limit>"), OPERATION_1 + "/pagination/limit",
				"pagination-part-removed");
		Tuple requestWarning = tuple(lineOf(oldFile, "name=\"Content-Type\""), OPERATION_1 + "/request/header/item[1]",
				"content-type-header-removed");
		assertThat(result.warnings()).as("the conversion warnings")
			.extracting(InvokerWarning::line, InvokerWarning::path, warning -> warning.code().code())
			.containsExactly(paginationFirst ? new Tuple[] { paginationWarning, requestWarning }
					: new Tuple[] { requestWarning, paginationWarning });
	}

	/**
	 * The old pagination of the page operation has an {@code items} path that is not a definite path, so the second pass
	 * removes it with {@code pagination-removed}, and the request has the header item {@code Content-Type} and no body,
	 * which gives {@code content-type-header-removed}. The pagination stands before or after the request in the old
	 * operation, and the 2 warnings are in the order of the file.
	 */
	@ParameterizedTest(name = "the pagination before the request: {0}")
	@ValueSource(booleans = { true, false })
	void checkGivesPaginationRemovedInTheOrderOfTheFileWhenTheRemovedPaginationStandsBeforeOrAfterTheRequest(
			boolean paginationFirst) {
		String oldFile = oldFile("", operationWithLayout(paginationFirst, """
				<offset/>
				<result ref="response.body.$.items[*]"/>"""));

		CheckResult result = check(oldFile);

		assertThat(result.errors()).as("the errors of the converted invoker").isEmpty();
		assertThat(result.invoker().operations()).as("the operations")
			.singleElement()
			.extracting(Operation::pagination)
			.as("the pagination of the operation")
			.isNull();
		Tuple paginationWarning = tuple(lineOf(oldFile, "<pagination>"), OPERATION_1 + "/pagination",
				"pagination-removed");
		Tuple requestWarning = tuple(lineOf(oldFile, "name=\"Content-Type\""), OPERATION_1 + "/request/header/item[1]",
				"content-type-header-removed");
		assertThat(result.warnings()).as("the conversion warnings")
			.extracting(InvokerWarning::line, InvokerWarning::path, warning -> warning.code().code())
			.containsExactly(paginationFirst ? new Tuple[] { paginationWarning, requestWarning }
					: new Tuple[] { requestWarning, paginationWarning });
	}

	/**
	 * @param paginationFirst {@code true} for the old pagination before the request, {@code false} for it after the
	 *                        request
	 * @param paginationParts the child elements of the old pagination, 1 on each line
	 * @return the old page operation {@code ListItems}: a GET request with the endpoint
	 *         <code>{url}/items?offset=@{offset}</code> and the header item {@code Content-Type} without a body, the
	 *         pagination, and the {@code success} status 200 and the {@code fail} status 401
	 */
	private static String operationWithLayout(boolean paginationFirst, String paginationParts) {
		String request = "      <request>\n"
				+ get("{url}/items?offset=@{offset}", "<item name=\"Content-Type\" type=\"string\">application/json</item>")
				+ "      </request>\n";
		String pagination = pagination(paginationParts);
		return "    <operation name=\"ListItems\" type=\"page\">\n"
				+ (paginationFirst ? pagination + request : request + pagination)
				+ "      <response>\n"
				+ "        <success status=\"200\"/>\n"
				+ "        <fail status=\"401\"/>\n"
				+ "      </response>\n"
				+ "    </operation>\n";
	}

	/**
	 * The pagination of the operation 1 has an {@code offset} without its placeholder in the request, so the removal
	 * needs the check of the converted invoker, and it is about a part that comes before the endpoint of the operation 2
	 * with the warning {@code path-parameter-renamed}.
	 */
	@Test
	void checkGivesTheWarningsInTheOrderOfTheFileWhenAPaginationIsRemovedBeforeAPathParameterIsRenamed() {
		String oldFile = oldFile("", pageOperation("ListItems", get("{url}/items"), pagination("""
				<offset/>
				<result ref="response.body.$.items"/>"""))
				+ oldOperation("name=\"GetItem\" type=\"\"", get("{url}/items/{item-id}"), ""));

		CheckResult result = check(oldFile);

		assertThat(result.errors()).as("the errors of the converted invoker").isEmpty();
		assertThat(result.warnings()).as("the conversion warnings")
			.extracting(InvokerWarning::line, InvokerWarning::path, warning -> warning.code().code())
			.containsExactly(tuple(lineOf(oldFile, "<pagination>"), OPERATION_1 + "/pagination", "pagination-removed"),
					tuple(lineOf(oldFile, "{item-id}"), OPERATION_2 + "/request/endpoint", "path-parameter-renamed"));
	}

	/**
	 * The pagination of the root element has {@value #ROOT_PARTS} elements without a place, and the old file has
	 * {@value #ROOT_PAGE_OPERATIONS} operations with {@code type="page"} without a request, in an old file of about
	 * 1,700,000 bytes, below the limit of {@value #BOUND_LIMIT_MB} MB. The result has the first 100 warnings or less.
	 * On the machine where the test was written, the check of an old file with only the elements took about 0.03 s and
	 * 11 MB, and of an old file with only the operations about 0.1 s and 98 MB. A conversion that examines each element
	 * again for each operation and writes a path for each of them took about 17 s and 122 GB for this file, and the
	 * bounds of {@value #BOUND_SECONDS} s and {@value #MAX_ROOT_ALLOCATED_MB} MB refuse it. The time bound stops the
	 * check, so the test ends.
	 */
	@Test
	void checkGivesTheConvertedResultWithinTheBoundsWhenTheRootPaginationHasManyPartsWithoutAPlaceForManyOperations() {
		String operations = IntStream.range(0, ROOT_PAGE_OPERATIONS)
			.mapToObj(number -> "    <operation name=\"o%05d\" type=\"page\"/>\n".formatted(number))
			.collect(Collectors.joining());
		byte[] oldFile = oldFile(pagination("<offset/>\n" + "<a/>".repeat(ROOT_PARTS)
				+ "\n<result ref=\"response.body.$.items\"/>"), operations).getBytes(StandardCharsets.UTF_8);
		assertThat(oldFile).as("the bytes of the old file").hasSizeLessThan(BOUND_LIMIT_MB * ONE_MEGABYTE);

		Bounded<CheckResult> check = withinBounds(() -> BOUND_CHECK.check(oldFile));

		assertThat(check.allocatedBytes()).as("the bytes that the check allocated")
			.isLessThan(MAX_ROOT_ALLOCATED_MB * ONE_MEGABYTE);
		assertThat(check.result().converted()).as("the file is converted").isTrue();
		assertThat(check.result().warnings()).as("the conversion warnings").hasSizeLessThanOrEqualTo(100);
	}

	/**
	 * The pagination of the root element has {@value #PLACED_PARTS} elements {@code x}, and each of the
	 * {@value #PLACED_PAGE_OPERATIONS} operations with {@code type="page"} has a request with the placeholder of
	 * {@code x} and no response, in an old file of about 6,400,000 bytes, below the limit of {@value #BOUND_LIMIT_MB} MB. A part with a
	 * place gives no warning, and the value of {@code x} is empty, so neither the first 100 warnings nor the size limit
	 * stops a conversion that visits each part for each operation. On the machine where the test was written, the check
	 * of an old file with only the operations took about 0.2 s and 380 MB, and of an old file with only the elements
	 * about 0.02 s and 6 MB. A conversion that visits each part for each operation took about 6 s already with 40,000
	 * elements, so about 24 s for this file, and the bound of {@value #BOUND_SECONDS} s refuses it; the allocation bound
	 * of {@value #MAX_PLACED_ALLOCATED_MB} MB refuses a conversion that copies the parts for each operation. The time
	 * bound stops the check, so the test ends.
	 */
	@Test
	void checkGivesTheConvertedResultWithinTheBoundsWhenTheRootPaginationHasManyPartsWithAPlaceForManyOperations() {
		String operations = IntStream.range(0, PLACED_PAGE_OPERATIONS)
			.mapToObj(number -> ("<operation name=\"o%05d\" type=\"page\"><request><method>GET</method>"
					+ "<endpoint>{url}/o?offset=@{offset}&amp;a=@{x}</endpoint></request></operation>\n").formatted(number))
			.collect(Collectors.joining());
		byte[] oldFile = oldFile(pagination("<offset/>\n" + "<x/>".repeat(PLACED_PARTS)
				+ "\n<result ref=\"response.body.$.items\"/>"), operations).getBytes(StandardCharsets.UTF_8);
		assertThat(oldFile).as("the bytes of the old file").hasSizeLessThan(BOUND_LIMIT_MB * ONE_MEGABYTE);

		Bounded<CheckResult> check = withinBounds(() -> BOUND_CHECK.check(oldFile));

		assertThat(check.allocatedBytes()).as("the bytes that the check allocated")
			.isLessThan(MAX_PLACED_ALLOCATED_MB * ONE_MEGABYTE);
		assertThat(check.result().converted()).as("the file is converted").isTrue();
		assertThat(check.result().warnings()).as("the conversion warnings").hasSizeLessThanOrEqualTo(100);
	}

	/**
	 * The request body of the page operation has 1 field with a name of {@value #LONG_FIELD_NAME} characters and
	 * {@value #CHILD_FIELDS} child fields, in an old file of about 3,600,000 bytes, below the limit of
	 * {@value #BOUND_LIMIT_MB} MB. On the machine where the test was written, the check of an old file with only the
	 * long name took about 0.03 s and 15 MB, and of an old file with only the child fields about 0.2 s and 338 MB. A
	 * search of the places that writes the name of the parent field into the name of each child field took about 11 s
	 * and 382 GB for this file, and the bounds of {@value #BOUND_SECONDS} s and {@value #MAX_FIELDS_ALLOCATED_MB} MB
	 * refuse it. The time bound stops the check, so the test ends.
	 */
	@Test
	void checkGivesTheConvertedResultWithinTheBoundsWhenAFieldWithALongNameHasManyChildFields() {
		String body = "<field name=\"" + "n".repeat(LONG_FIELD_NAME) + "\" type=\"object\">"
				+ "<field/>".repeat(CHILD_FIELDS) + "</field>";
		byte[] oldFile = oldFile("", pageOperation("SearchItems", post("{url}/items/search?offset=@{offset}", body),
				pagination("<offset/>\n<result ref=\"response.body.$.items\"/>"))).getBytes(StandardCharsets.UTF_8);
		assertThat(oldFile).as("the bytes of the old file").hasSizeLessThan(BOUND_LIMIT_MB * ONE_MEGABYTE);

		Bounded<CheckResult> check = withinBounds(() -> BOUND_CHECK.check(oldFile));

		assertThat(check.allocatedBytes()).as("the bytes that the check allocated")
			.isLessThan(MAX_FIELDS_ALLOCATED_MB * ONE_MEGABYTE);
		assertThat(check.result().converted()).as("the file is converted").isTrue();
	}

	/**
	 * The pagination element {@code x} has a text of {@value #PLACE_TEXT} characters, and the request body has
	 * {@value #PLACE_FIELDS} fields with its placeholder, in an old file of about 6,600,000 bytes, below the limit of
	 * {@value #PLACE_LIMIT_MB} MB. The text at 2 places already passes the limit, so the conversion is too large, and
	 * the check gives the error about the whole file. On the machine where the test was written, the check of an old file
	 * with only the text took about 0.06 s and 27 MB, and of an old file with only the fields about 0.1 s and 331 MB. A
	 * conversion that reads the text at each place, also after the count passed the limit, took about 10 s and 305 GB
	 * for this file, and the bounds of {@value #BOUND_SECONDS} s and {@value #MAX_PLACES_ALLOCATED_MB} MB refuse it. The
	 * time bound stops the conversion, so the test ends.
	 */
	@Test
	void convertGivesATooLargeConversionWithinTheBoundsWhenALongTextHasManyPlacesAfterTheLimit() {
		String fields = IntStream.range(0, PLACE_FIELDS)
			.mapToObj(number -> "<field name=\"f%05d\">@{x}</field>".formatted(number))
			.collect(Collectors.joining());
		String text = oldFile("", pageOperation("SearchItems", post("{url}/items/search?offset=@{offset}", fields),
				pagination("<offset/>\n<x>" + "a".repeat(PLACE_TEXT) + "</x>\n"
						+ "<result ref=\"response.body.$.items\"/>")));
		byte[] oldFile = text.getBytes(StandardCharsets.UTF_8);
		assertThat(oldFile).as("the bytes of the old file").hasSizeLessThan(PLACE_LIMIT_MB * ONE_MEGABYTE);
		XmlElement root = InvokerCheckRun.treeOf(text);

		Bounded<Conversion> conversion = withinBounds(
				() -> converter.convert(root, (long) PLACE_LIMIT_MB * ONE_MEGABYTE));
		Bounded<CheckResult> check = withinBounds(() -> PLACE_CHECK.check(oldFile));

		assertThat(conversion.allocatedBytes()).as("the bytes that the conversion allocated")
			.isLessThan(MAX_PLACES_ALLOCATED_MB * ONE_MEGABYTE);
		assertThat(conversion.result().tooLarge()).as("the conversion is too large").isTrue();
		assertThat(check.allocatedBytes()).as("the bytes that the check allocated")
			.isLessThan(MAX_PLACES_ALLOCATED_MB * ONE_MEGABYTE);
		assertThat(check.result().converted()).as("the file is converted").isTrue();
		assertThat(check.result().errors()).as("the errors of the converted invoker")
			.extracting(CheckError::line, CheckError::path, error -> error.code().code())
			.containsExactly(tuple(null, null, "invoker-too-large"));
	}

	/**
	 * Compares the converted invoker with the invoker model of the expected file. The expected file is read first, so
	 * that an error in it does not look like an error of the converter.
	 *
	 * @return the check result of the old file
	 */
	private static CheckResult assertConvertedTo(String oldFile, String convertedFile) {
		Invoker expected = InvokerCheckRun.modelOf(convertedFile);

		CheckResult result = check(oldFile);

		assertThat(result.errors()).as("the errors of the converted invoker").isEmpty();
		assertThat(result.converted()).as("the file is converted").isTrue();
		assertThat(result.invoker()).as("the converted invoker").usingRecursiveComparison().isEqualTo(expected);
		return result;
	}

	private static CheckResult check(String oldFile) {
		return CHECK.check(oldFile.getBytes(StandardCharsets.UTF_8));
	}

	private static SettingReader oneMegabyte() {
		return megabytes(1);
	}

	/** @return the settings with the size limit of the number of MB */
	private static SettingReader megabytes(int limit) {
		SettingReader settings = mock(SettingReader.class);
		given(settings.integer(InvokerConfig.MAX_SIZE_MB)).willReturn(limit);
		return settings;
	}

	/**
	 * Runs the call in a thread of its own, which the time bound stops, and counts the bytes that the call allocates in
	 * that thread.
	 *
	 * @return the result of the call and the bytes that it allocated
	 */
	private static <T> Bounded<T> withinBounds(ThrowingSupplier<T> call) {
		return assertTimeoutPreemptively(Duration.ofSeconds(BOUND_SECONDS), () -> {
			ThreadMXBean threads = (ThreadMXBean) ManagementFactory.getThreadMXBean();
			assertThat(threads.isThreadAllocatedMemoryEnabled()).as("the count of the allocated bytes of a thread")
				.isTrue();
			long allocatedBefore = threads.getCurrentThreadAllocatedBytes();
			T result = call.get();
			return new Bounded<>(result, threads.getCurrentThreadAllocatedBytes() - allocatedBefore);
		});
	}

	/**
	 * The result of a call within the bounds.
	 *
	 * @param result         the result of the call
	 * @param allocatedBytes the bytes that the call allocated in its thread
	 */
	private record Bounded<T>(T result, long allocatedBytes) {

	}

	/** @return the line, from 1, of the 1 line of the file that holds the part */
	private static int lineOf(String file, String part) {
		List<Integer> found = linesOf(file, part);
		assertThat(found).as("the lines with %s", part).hasSize(1);
		return found.getFirst();
	}

	/**
	 * @param invoker the root element of a converted invoker whose operations each have a request with parameters
	 * @return the parameters of the requests whose name starts with {@code sort}, in the order of the operations
	 */
	private static List<XmlElement> sortParameters(XmlElement invoker) {
		return invoker.child("operations").children("operation").stream()
			.flatMap(operation -> operation.child("request").child("params").children("param").stream())
			.filter(param -> param.attribute("name").startsWith("sort"))
			.toList();
	}

	/** @return the lines, from 1, of each line of the file that holds the part, in their order */
	private static List<Integer> linesOf(String file, String part) {
		List<String> lines = file.lines().toList();
		return IntStream.range(0, lines.size()).filter(i -> lines.get(i).contains(part)).mapToObj(i -> i + 1).toList();
	}

	/**
	 * @param rootParts  the lines between the element {@code requiredData} and the element {@code operations}, for
	 *                   example an old {@code pagination} of the root element
	 * @param operations the old operations
	 * @return an old file with the name {@code Legacy Issue Desk}, the public item {@code url}, the root parts and the
	 *         operations
	 */
	private static String oldFile(String rootParts, String operations) {
		return "<invoker>\n"
				+ "  <name>Legacy Issue Desk</name>\n"
				+ "  <requiredData>\n"
				+ "    <item name=\"url\" type=\"string\" visibility=\"public\"/>\n"
				+ "  </requiredData>\n"
				+ rootParts
				+ "  <operations>\n"
				+ operations
				+ "  </operations>\n"
				+ "</invoker>\n";
	}

	/** @return an old operation with {@code type="page"} */
	private static String pageOperation(String name, String request, String pagination) {
		return oldOperation("name=\"" + name + "\" type=\"page\"", request, pagination);
	}

	/**
	 * @param attributes the attributes of the start tag, for example <code>name="GetStatus" type=""</code>
	 * @param request    the child elements of the old {@code request}
	 * @param pagination the old {@code pagination} of the operation; empty for an operation without one
	 * @return an old operation with the request, the pagination after it, the {@code success} status 200 and the
	 *         {@code fail} status 401
	 */
	private static String oldOperation(String attributes, String request, String pagination) {
		return "    <operation " + attributes + ">\n"
				+ "      <request>\n"
				+ request
				+ "      </request>\n"
				+ pagination
				+ "      <response>\n"
				+ "        <success status=\"200\"/>\n"
				+ "        <fail status=\"401\"/>\n"
				+ "      </response>\n"
				+ "    </operation>\n";
	}

	/** @return the child elements of an old GET request with the endpoint as the file has it */
	private static String get(String endpoint) {
		return "        <method>GET</method>\n"
				+ "        <endpoint>" + endpoint + "</endpoint>\n";
	}

	/** @return the child elements of an old GET request with the endpoint and 1 header item */
	private static String get(String endpoint, String headerItem) {
		return get(endpoint)
				+ "        <header>\n"
				+ "          " + headerItem + "\n"
				+ "        </header>\n";
	}

	/** @return the child elements of an old POST request with the endpoint and a JSON body with the fields */
	private static String post(String endpoint, String fields) {
		return "        <method>POST</method>\n"
				+ "        <endpoint>" + endpoint + "</endpoint>\n"
				+ "        <body data=\"raw\" format=\"json\" type=\"object\">" + fields + "</body>\n";
	}

	/**
	 * @param parts the child elements, 1 on each line
	 * @return an old {@code pagination} of an operation with the parts, each on its own line
	 */
	private static String pagination(String parts) {
		return "      <pagination>\n"
				+ Arrays.stream(parts.split("\n"))
					.map(part -> "        " + part.strip() + "\n")
					.collect(Collectors.joining())
				+ "      </pagination>\n";
	}

	/** @return a file of format version 1 with the name {@code Legacy Issue Desk}, the item {@code url}, the operations */
	private static String convertedFile(String operations) {
		return "<invoker formatVersion=\"1\">\n"
				+ "  <name>Legacy Issue Desk</name>\n"
				+ "  <config>\n"
				+ "    <item name=\"url\" access=\"public\"/>\n"
				+ "  </config>\n"
				+ "  <operations>\n"
				+ operations
				+ "  </operations>\n"
				+ "</invoker>\n";
	}

	/**
	 * @param request    the element {@code request}
	 * @param pagination the element {@code pagination}; empty for an operation without one
	 * @return an operation of format version 1 with the old name as its ID and its name, and the responses 200 and 401
	 */
	private static String operation(String id, String request, String pagination) {
		return "    <operation id=\"" + id + "\" name=\"" + id + "\">\n"
				+ "      " + request + "\n"
				+ (pagination.isEmpty() ? "" : "      " + pagination + "\n")
				+ "      " + RESPONSES + "\n"
				+ "    </operation>\n";
	}

	/** @param parts the child elements of the request; empty for none */
	private static String request(String method, String url, String parts) {
		return "<request method=\"" + method + "\" url=\"" + url + "\">" + parts + "</request>";
	}

	private static String params(String params) {
		return "<params>" + params + "</params>";
	}

	/** @param value the default value; empty for a parameter without one */
	private static String queryParam(String name, String value) {
		return value.isEmpty() ? "<param name=\"" + name + "\" in=\"query\"/>"
				: "<param name=\"" + name + "\" in=\"query\">" + value + "</param>";
	}

	private static String jsonBody(String fields) {
		return "<body contentType=\"application/json\" type=\"object\">" + fields + "</body>";
	}

}
