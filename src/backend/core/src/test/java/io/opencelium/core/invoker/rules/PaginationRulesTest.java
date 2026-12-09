package io.opencelium.core.invoker.rules;

import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import io.opencelium.core.invoker.check.InvokerCheckRun.Found;
import io.opencelium.core.testsupport.fixture.InvokerFiles;

import static io.opencelium.core.invoker.check.InvokerCheckRun.changed;
import static io.opencelium.core.invoker.check.InvokerCheckRun.errorsOf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The check names each error of the paging kind, of the target and of the paths of a pagination, at the pagination:
 * an attribute that the paging kind does not permit, a necessary attribute that is not there, each target after the
 * first, a target that the request does not have, a {@code param} target that is not a query parameter, an incorrect
 * start value, a path outside the dialect, a path that is not a definite path, and an {@code items} path that is not a
 * {@code body.$} path.
 * <p>
 * The paging kind gives the attributes: {@code offset} and {@code page} need a target and permit no {@code next};
 * {@code cursor} needs a target and {@code next}; {@code link} needs {@code next} and permits no target. A target is
 * 1 of {@code param}, {@code header} and {@code field}. A {@code param} target names a query parameter with the same
 * name in the same case, a {@code header} target names a header in any case, and a {@code field} target names a field
 * of the request body, with the names of its parent fields before it and {@code .} between them. A field with
 * {@code .} in its name and a field below {@code items} is never a target. An {@code offset} or {@code page} target has
 * the type {@code integer} or no type, and a whole number of 0 or more as its default value; a {@code cursor} target
 * can have no default value.
 * <p>
 * The paths of a pagination are {@code items}, {@code next}, {@code total} and {@code more}. Each is a definite path:
 * it names 1 place, so it has no wildcard, no deep scan, no filter, no slice, no list of names or indexes and no
 * function. A quoted name, a negative index and the URL of a link in the {@code Link} headers,
 * {@code header.$.link.NAME}, name 1 place. A path outside the dialect has only the error of the dialect at its
 * attribute. A path in an attribute that the paging kind does not permit has only the error of that attribute, as a
 * target that the kind does not permit has.
 * <p>
 * Each test changes the example file of the paging, so that the file has exactly the errors of the changed parts. An
 * error of an attribute has the path of that attribute of the pagination; an error of the pagination as a whole, for
 * example a target that is not there, has the path of the pagination. A test of a correct pagination also gives the
 * second operation a pagination without {@code next}, so that the file has exactly 1 known error and the check result
 * shows that the rule set has run. A test of a correct path gives another path of the pagination 1 indefinite path, so
 * that the check result shows that the path rules have run.
 */
class PaginationRulesTest {

	private static final String PAGINATION = "/invoker/operations/operation[1]/pagination";

	/** The pagination of the operation {@code searchIssues}, on the line 14. */
	private static final String PAGINATION_1 = "      <pagination kind=\"offset\" param=\"startAt\""
			+ " items=\"body.$.issues\" total=\"body.$.total\"/>";

	/** The query parameter {@code startAt}, the target of the example, on the line 10. */
	private static final String START_AT = "          <param name=\"startAt\" in=\"query\" type=\"integer\">0</param>";

	/** The end of the parameters of the first request, on the line 12; it occurs once in the file. */
	private static final String PARAMS_END = "        </params>";

	/** The request of the operation {@code listProjects}, on the line 20; it has no parameter. */
	private static final String REQUEST_2 = "      <request method=\"GET\" url=\"{url}/rest/api/3/project\"/>";

	/** The request of the operation {@code searchIssues}, on the line 8. */
	private static final String REQUEST_1 = "      <request method=\"GET\" url=\"{url}/rest/api/3/search\">";

	/** The item of the config, on the line 4. */
	private static final String URL_ITEM = "    <item name=\"url\" access=\"public\" required=\"true\">"
			+ "https://tracker.example.com</item>";

	/** The 1 known error of {@link #withKnownErrorInListProjects(String)}. */
	private static final Found KNOWN_ERROR = new Found(20, "/invoker/operations/operation[2]/pagination/@next",
			"missing-next");

	// An attribute that the paging kind does not permit

	@ParameterizedTest(name = "{0}")
	@MethodSource("attributesThatTheKindDoesNotPermit")
	void checkGivesPaginationAttributeNotAllowedAtTheAttributeWhenThePagingKindDoesNotPermitIt(String form,
			String requestParts, String pagination, String attribute) {
		String file = withPagination(withRequestParts(requestParts), pagination);

		assertThat(errorsOf(file))
			.containsExactly(new Found(14, PAGINATION + "/@" + attribute, "pagination-attribute-not-allowed"));
	}

	static Stream<Arguments> attributesThatTheKindDoesNotPermit() {
		return Stream.of(
				arguments("offset with next", "",
						"<pagination kind=\"offset\" param=\"startAt\" next=\"body.$.next\" items=\"body.$.issues\""
								+ " total=\"body.$.total\"/>",
						"next"),
				arguments("page with next", "",
						"<pagination kind=\"page\" param=\"startAt\" next=\"body.$.next\" items=\"body.$.issues\"/>",
						"next"),
				arguments("link with a param target", "",
						"<pagination kind=\"link\" param=\"startAt\" next=\"header.$.link.next\""
								+ " items=\"body.$.issues\"/>",
						"param"),
				arguments("link with a header target", "<headers><header name=\"X-Start\">0</header></headers>",
						"<pagination kind=\"link\" header=\"X-Start\" next=\"header.$.link.next\""
								+ " items=\"body.$.issues\"/>",
						"header"),
				arguments("link with a field target",
						"<body contentType=\"application/json\">"
								+ "<field name=\"start\" type=\"integer\">0</field></body>",
						"<pagination kind=\"link\" field=\"start\" next=\"header.$.link.next\""
								+ " items=\"body.$.issues\"/>",
						"field"));
	}

	// No necessary attribute of the paging kind

	@ParameterizedTest(name = "{0}")
	@MethodSource("paginationsWithoutATarget")
	void checkGivesMissingTargetAtThePaginationWhenThePagingKindNeedsATargetAndThePaginationHasNone(String form,
			String pagination) {
		String file = withPagination(InvokerFiles.paginationExample(), pagination);

		assertThat(errorsOf(file)).containsExactly(new Found(14, PAGINATION, "missing-target"));
	}

	static Stream<Arguments> paginationsWithoutATarget() {
		return Stream.of(
				arguments("offset", "<pagination kind=\"offset\" items=\"body.$.issues\" total=\"body.$.total\"/>"),
				arguments("page", "<pagination kind=\"page\" items=\"body.$.issues\"/>"),
				arguments("cursor", "<pagination kind=\"cursor\" next=\"body.$.next\" items=\"body.$.issues\"/>"));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("paginationsWithoutNext")
	void checkGivesMissingNextAtTheAttributeNextWhenThePagingKindNeedsNextAndThePaginationHasNone(String form,
			String pagination) {
		String file = withPagination(InvokerFiles.paginationExample(), pagination);

		assertThat(errorsOf(file)).containsExactly(new Found(14, PAGINATION + "/@next", "missing-next"));
	}

	static Stream<Arguments> paginationsWithoutNext() {
		return Stream.of(
				arguments("cursor with a target",
						"<pagination kind=\"cursor\" param=\"startAt\" items=\"body.$.issues\"/>"),
				arguments("link", "<pagination kind=\"link\" items=\"body.$.issues\"/>"));
	}

	@Test
	void checkGivesMissingTargetAndMissingNextWhenACursorPaginationHasNeitherATargetNorNext() {
		String file = withPagination(InvokerFiles.paginationExample(),
				"<pagination kind=\"cursor\" items=\"body.$.issues\" more=\"body.$.hasMore\"/>");

		assertThat(errorsOf(file)).containsExactlyInAnyOrder(new Found(14, PAGINATION, "missing-target"),
				new Found(14, PAGINATION + "/@next", "missing-next"));
	}

	// More than 1 target

	@Test
	void checkGivesExtraTargetAtTheSecondTargetWhenAPaginationHasTwoTargets() {
		String file = withPagination(withRequestParts("<headers><header name=\"X-Cursor\"/></headers>"),
				"<pagination kind=\"cursor\" param=\"startAt\" header=\"X-Cursor\" next=\"body.$.next\""
						+ " items=\"body.$.issues\"/>");

		assertThat(errorsOf(file)).containsExactly(new Found(14, PAGINATION + "/@header", "extra-target"));
	}

	@Test
	void checkGivesExtraTargetAtTheFieldTargetWhenAPaginationHasAHeaderAndAFieldTarget() {
		String file = withPagination(
				withRequestParts("<headers><header name=\"X-Cursor\"/></headers>"
						+ "<body contentType=\"application/json\"><field name=\"cursor\" type=\"string\"/></body>"),
				"<pagination kind=\"cursor\" header=\"X-Cursor\" field=\"cursor\" next=\"body.$.next\""
						+ " items=\"body.$.issues\"/>");

		assertThat(errorsOf(file)).containsExactly(new Found(14, PAGINATION + "/@field", "extra-target"));
	}

	@Test
	void checkGivesExtraTargetAtEachTargetAfterTheFirstWhenAPaginationHasThreeTargets() {
		String file = withPagination(
				withRequestParts("<headers><header name=\"X-Cursor\"/></headers>"
						+ "<body contentType=\"application/json\"><field name=\"cursor\" type=\"string\"/></body>"),
				"<pagination kind=\"cursor\" param=\"startAt\" header=\"X-Cursor\" field=\"cursor\""
						+ " next=\"body.$.next\" items=\"body.$.issues\"/>");

		assertThat(errorsOf(file)).containsExactlyInAnyOrder(new Found(14, PAGINATION + "/@header", "extra-target"),
				new Found(14, PAGINATION + "/@field", "extra-target"));
	}

	// A target that the request does not have

	@ParameterizedTest(name = "{0}")
	@MethodSource("targetsThatTheRequestDoesNotHave")
	void checkGivesUnknownTargetAtTheTargetWhenTheRequestDoesNotHaveIt(String form, String requestParts,
			String pagination, String attribute) {
		String file = withPagination(withRequestParts(requestParts), pagination);

		assertThat(errorsOf(file)).containsExactly(new Found(14, PAGINATION + "/@" + attribute, "unknown-target"));
	}

	static Stream<Arguments> targetsThatTheRequestDoesNotHave() {
		String variables = "<body contentType=\"application/json\"><field name=\"variables\" type=\"object\">"
				+ "<field name=\"after\" type=\"string\"/></field></body>";
		return Stream.of(
				arguments("an unknown parameter", "",
						"<pagination kind=\"offset\" param=\"start\" items=\"body.$.issues\" total=\"body.$.total\"/>",
						"param"),
				arguments("a param target in another case than its parameter", "",
						"<pagination kind=\"cursor\" param=\"StartAt\" next=\"body.$.next\" items=\"body.$.issues\"/>",
						"param"),
				arguments("an unknown header", "<headers><header name=\"X-Page\"/></headers>",
						"<pagination kind=\"cursor\" header=\"X-Cursor\" next=\"body.$.next\""
								+ " items=\"body.$.issues\"/>",
						"header"),
				arguments("a header name as a param target", "<headers><header name=\"X-Cursor\"/></headers>",
						"<pagination kind=\"cursor\" param=\"X-Cursor\" next=\"body.$.next\" items=\"body.$.issues\"/>",
						"param"),
				arguments("an unknown child field", variables,
						"<pagination kind=\"cursor\" field=\"variables.before\" next=\"body.$.next\""
								+ " items=\"body.$.issues\"/>",
						"field"),
				arguments("an unknown top-level field", variables,
						"<pagination kind=\"cursor\" field=\"after\" next=\"body.$.next\" items=\"body.$.issues\"/>",
						"field"),
				arguments("a field target of a request without a body", "",
						"<pagination kind=\"cursor\" field=\"cursor\" next=\"body.$.next\" items=\"body.$.issues\"/>",
						"field"),
				arguments("a field with a dot in its name",
						"<body contentType=\"application/json\"><field name=\"page.after\" type=\"string\"/></body>",
						"<pagination kind=\"cursor\" field=\"page.after\" next=\"body.$.next\""
								+ " items=\"body.$.issues\"/>",
						"field"),
				arguments("a field below items",
						"<body contentType=\"application/json\"><field name=\"filters\" type=\"array\">"
								+ "<items type=\"object\"><field name=\"after\" type=\"string\"/></items>"
								+ "</field></body>",
						"<pagination kind=\"cursor\" field=\"filters.after\" next=\"body.$.next\""
								+ " items=\"body.$.issues\"/>",
						"field"));
	}

	// A param target that is not a query parameter

	@Test
	void checkGivesTargetNotQueryAtTheParamTargetWhenItNamesAPathParameter() {
		String file = withPagination(
				changed(withParameter(
						"<param name=\"scope\" in=\"path\" type=\"string\" required=\"true\">all</param>"),
						REQUEST_1, "      <request method=\"GET\" url=\"{url}/rest/api/3/search/:scope\">"),
				"<pagination kind=\"cursor\" param=\"scope\" next=\"body.$.next\" items=\"body.$.issues\"/>");

		assertThat(errorsOf(file)).containsExactly(new Found(14, PAGINATION + "/@param", "target-not-query"));
	}

	// An incorrect type or default value of an offset or page target

	@ParameterizedTest(name = "{0} {1}")
	@MethodSource("incorrectStartValuesOfAParameter")
	void checkGivesInvalidStartValueAtTheParamTargetWhenTheOffsetOrPageParameterHasAnIncorrectTypeOrDefault(
			String kind, String form, String parameter) {
		String file = withPagination(withStartAt(parameter),
				"<pagination kind=\"" + kind + "\" param=\"startAt\" items=\"body.$.issues\"/>");

		assertThat(errorsOf(file)).containsExactly(new Found(14, PAGINATION + "/@param", "invalid-start-value"));
	}

	static Stream<Arguments> incorrectStartValuesOfAParameter() {
		return Stream.of("offset", "page")
			.flatMap(kind -> Stream.of(
					arguments(kind, "the type string",
							"<param name=\"startAt\" in=\"query\" type=\"string\">0</param>"),
					arguments(kind, "the type number",
							"<param name=\"startAt\" in=\"query\" type=\"number\">0</param>"),
					arguments(kind, "the default value -1",
							"<param name=\"startAt\" in=\"query\" type=\"integer\">-1</param>"),
					arguments(kind, "the default value 1.5 without a type",
							"<param name=\"startAt\" in=\"query\">1.5</param>"),
					arguments(kind, "the default value -1 without a type",
							"<param name=\"startAt\" in=\"query\">-1</param>"),
					arguments(kind, "the default value {start}",
							"<param name=\"startAt\" in=\"query\" type=\"integer\">{start}</param>"),
					arguments(kind, "no default value", "<param name=\"startAt\" in=\"query\" type=\"integer\"/>")));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("incorrectStartValuesOfAHeaderOrField")
	void checkGivesInvalidStartValueAtTheTargetWhenTheOffsetOrPageHeaderOrFieldHasAnIncorrectTypeOrDefault(String form,
			String requestParts, String pagination, String attribute) {
		String file = withPagination(withRequestParts(requestParts), pagination);

		assertThat(errorsOf(file))
			.containsExactly(new Found(14, PAGINATION + "/@" + attribute, "invalid-start-value"));
	}

	static Stream<Arguments> incorrectStartValuesOfAHeaderOrField() {
		return Stream.of(
				arguments("a header without a value", "<headers><header name=\"X-Start\"/></headers>",
						"<pagination kind=\"offset\" header=\"X-Start\" items=\"body.$.issues\"/>", "header"),
				arguments("a header with the value -1", "<headers><header name=\"X-Start\">-1</header></headers>",
						"<pagination kind=\"offset\" header=\"X-Start\" items=\"body.$.issues\"/>", "header"),
				arguments("a field of the type string",
						"<body contentType=\"application/json\"><field name=\"start\" type=\"string\">0</field></body>",
						"<pagination kind=\"page\" field=\"start\" items=\"body.$.issues\"/>", "field"));
	}

	// Correct paginations: only the known error of the second operation

	@ParameterizedTest(name = "{0}")
	@MethodSource("correctPaginations")
	void checkGivesNoErrorAtThePaginationWhenThePaginationIsCorrect(String form, String requestParts,
			String pagination) {
		String file = withKnownErrorInListProjects(withPagination(withRequestParts(requestParts), pagination));

		assertThat(errorsOf(file)).containsExactly(KNOWN_ERROR);
	}

	static Stream<Arguments> correctPaginations() {
		return Stream.of(
				arguments("the example: offset with an integer parameter, items and total", "", PAGINATION_1.strip()),
				arguments("a header target in a different case",
						"<headers><header name=\"x-ms-continuation\"/></headers>",
						"<pagination kind=\"cursor\" header=\"X-MS-Continuation\" next=\"header.$.x-ms-continuation\""
								+ " items=\"body.$.issues\"/>"),
				arguments("the target variables.after of a GraphQL body",
						"<body contentType=\"application/json\" graphql=\"true\">"
								+ "<field name=\"query\" type=\"string\"/>"
								+ "<field name=\"variables\" type=\"object\"><field name=\"after\" type=\"string\"/>"
								+ "</field></body>",
						"<pagination kind=\"cursor\" field=\"variables.after\" next=\"body.$.data.pageInfo.endCursor\""
								+ " more=\"body.$.data.pageInfo.hasNextPage\" items=\"body.$.data.nodes\"/>"),
				arguments("a page header target with the value 0",
						"<headers><header name=\"X-Page\">0</header></headers>",
						"<pagination kind=\"page\" header=\"X-Page\" items=\"body.$.issues\"/>"),
				arguments("an offset field target of the type integer with the default value 0",
						"<body contentType=\"application/json\">"
								+ "<field name=\"start\" type=\"integer\">0</field></body>",
						"<pagination kind=\"offset\" field=\"start\" items=\"body.$.issues\" more=\"body.$.more\"/>"));
	}

	@Test
	void checkGivesNoErrorAtThePaginationWhenACursorParamTargetHasTheTypeStringAndNoDefaultValue() {
		String file = withKnownErrorInListProjects(
				withPagination(withParameter("<param name=\"cursor\" in=\"query\" type=\"string\"/>"),
						"<pagination kind=\"cursor\" param=\"cursor\" next=\"body.$.next\" items=\"body.$.issues\"/>"));

		assertThat(errorsOf(file)).containsExactly(KNOWN_ERROR);
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("correctStartValuesOfAParameter")
	void checkGivesNoErrorAtThePaginationWhenTheOffsetOrPageParameterHasACorrectStartValue(String form,
			String parameter, String kind) {
		String file = withKnownErrorInListProjects(withPagination(withStartAt(parameter),
				"<pagination kind=\"" + kind + "\" param=\"startAt\" items=\"body.$.issues\"/>"));

		assertThat(errorsOf(file)).containsExactly(KNOWN_ERROR);
	}

	static Stream<Arguments> correctStartValuesOfAParameter() {
		return Stream.of(
				arguments("offset, no type, the default value 0", "<param name=\"startAt\" in=\"query\">0</param>",
						"offset"),
				arguments("page, the type integer, the default value 1",
						"<param name=\"startAt\" in=\"query\" type=\"integer\">1</param>", "page"),
				arguments("page, the type integer with the format int64, the default value 120",
						"<param name=\"startAt\" in=\"query\" type=\"integer\" format=\"int64\">120</param>", "page"));
	}

	// A path with an incorrect form or JSONPath

	@ParameterizedTest(name = "{0}")
	@MethodSource("pathsOutsideTheDialect")
	void checkGivesOnlyInvalidPathAtThePathWhenThePathIsOutsideTheDialect(String form, String pagination,
			String attribute) {
		String file = withPagination(InvokerFiles.paginationExample(), pagination);

		assertThat(errorsOf(file)).containsExactly(new Found(14, PAGINATION + "/@" + attribute, "invalid-path"));
	}

	static Stream<Arguments> pathsOutsideTheDialect() {
		return Stream.of(
				arguments("an empty total",
						"<pagination kind=\"offset\" param=\"startAt\" items=\"body.$.issues\" total=\"\"/>", "total"),
				arguments("items with a broken JSONPath",
						"<pagination kind=\"offset\" param=\"startAt\" items=\"body.$.issues[\""
								+ " total=\"body.$.total\"/>",
						"items"),
				arguments("items without body. or header.",
						"<pagination kind=\"offset\" param=\"startAt\" items=\"response.$.issues\"/>", "items"),
				arguments("items of the headers with a broken JSONPath",
						"<pagination kind=\"offset\" param=\"startAt\" items=\"header.$[\"/>", "items"),
				arguments("items with a broken deep scan",
						"<pagination kind=\"page\" param=\"startAt\" items=\"body.$..[\"/>", "items"),
				arguments("total with a JSONPath that ends with a dot",
						"<pagination kind=\"offset\" param=\"startAt\" items=\"body.$.issues\""
								+ " total=\"body.$.total.\"/>",
						"total"),
				arguments("more with the filter =~",
						"<pagination kind=\"offset\" param=\"startAt\" items=\"body.$.issues\""
								+ " more=\"body.$[?(@.more =~ /x/)]\"/>",
						"more"),
				arguments("next of a cursor without $",
						"<pagination kind=\"cursor\" param=\"startAt\" next=\"body.next\" items=\"body.$.issues\"/>",
						"next"),
				arguments("next of a link without body. or header.",
						"<pagination kind=\"link\" next=\"$.next\" items=\"body.$.issues\"/>", "next"));
	}

	// A path that is not a definite path

	@ParameterizedTest(name = "{0}")
	@MethodSource("indefinitePaths")
	void checkGivesIndefinitePathAtThePathWhenThePathIsNotADefinitePath(String form, String pagination,
			String attribute) {
		String file = withPagination(InvokerFiles.paginationExample(), pagination);

		assertThat(errorsOf(file)).containsExactly(new Found(14, PAGINATION + "/@" + attribute, "indefinite-path"));
	}

	static Stream<Arguments> indefinitePaths() {
		return Stream.of(
				arguments("items with a wildcard index",
						"<pagination kind=\"offset\" param=\"startAt\" items=\"body.$.issues[*]\""
								+ " total=\"body.$.total\"/>",
						"items"),
				arguments("items with a slice",
						"<pagination kind=\"page\" param=\"startAt\" items=\"body.$.issues[0:50]\"/>", "items"),
				arguments("total with a deep scan",
						"<pagination kind=\"offset\" param=\"startAt\" items=\"body.$.issues\""
								+ " total=\"body.$..total\"/>",
						"total"),
				arguments("total with a function",
						"<pagination kind=\"offset\" param=\"startAt\" items=\"body.$.issues\""
								+ " total=\"body.$.issues.length()\"/>",
						"total"),
				arguments("more with a filter",
						"<pagination kind=\"offset\" param=\"startAt\" items=\"body.$.issues\""
								+ " more=\"body.$.pages[?(@.last)].more\"/>",
						"more"),
				arguments("more with a wildcard name",
						"<pagination kind=\"offset\" param=\"startAt\" items=\"body.$.issues\" more=\"header.$.*\"/>",
						"more"),
				arguments("next of a cursor with a list of indexes",
						"<pagination kind=\"cursor\" param=\"startAt\" next=\"body.$.cursors[0,1]\""
								+ " items=\"body.$.issues\"/>",
						"next"),
				arguments("next of a link with a list of names",
						"<pagination kind=\"link\" next=\"body.$['next','prev']\" items=\"body.$.issues\"/>", "next"));
	}

	/** A header path is correct for {@code total}, and only the wildcard of {@code items} is an error. */
	@Test
	void checkGivesIndefinitePathAtItemsAndNoErrorAtTotalWhenItemsHasAWildcardAndTotalIsAHeaderPath() {
		String file = withPagination(InvokerFiles.paginationExample(),
				"<pagination kind=\"offset\" param=\"startAt\" items=\"body.$.issues[*]\" total=\"header.$.total\"/>");

		assertThat(errorsOf(file)).containsExactly(new Found(14, PAGINATION + "/@items", "indefinite-path"));
	}

	// An items path that is not a body.$ path

	@ParameterizedTest(name = "{0}")
	@MethodSource("itemsPathsOfTheHeaders")
	void checkGivesItemsNotBodyPathAtItemsWhenTheItemsPathStartsWithHeader(String form, String pagination) {
		String file = withPagination(InvokerFiles.paginationExample(), pagination);

		assertThat(errorsOf(file)).containsExactly(new Found(14, PAGINATION + "/@items", "items-not-body-path"));
	}

	static Stream<Arguments> itemsPathsOfTheHeaders() {
		return Stream.of(
				arguments("offset with a header name",
						"<pagination kind=\"offset\" param=\"startAt\" items=\"header.$.issues\""
								+ " total=\"body.$.total\"/>"),
				arguments("link with the root of the headers",
						"<pagination kind=\"link\" next=\"header.$.link.next\" items=\"header.$\"/>"));
	}

	// A path in an attribute that the paging kind does not permit

	@Test
	void checkGivesOnlyAttributeNotAllowedAtNextAndIndefinitePathAtItemsWhenOffsetNextAndItemsAreIndefinite() {
		String file = withPagination(InvokerFiles.paginationExample(),
				"<pagination kind=\"offset\" param=\"startAt\" next=\"body.$..next\" items=\"body.$.issues[*]\"/>");

		assertThat(errorsOf(file)).containsExactlyInAnyOrder(
				new Found(14, PAGINATION + "/@next", "pagination-attribute-not-allowed"),
				new Found(14, PAGINATION + "/@items", "indefinite-path"));
	}

	// More than 1 path error

	@Test
	void checkGivesIndefinitePathAndItemsNotBodyPathAtItemsWhenTheItemsPathOfTheHeadersHasAWildcard() {
		String file = withPagination(InvokerFiles.paginationExample(),
				"<pagination kind=\"offset\" param=\"startAt\" items=\"header.$.issues[*]\"/>");

		assertThat(errorsOf(file)).containsExactlyInAnyOrder(new Found(14, PAGINATION + "/@items", "indefinite-path"),
				new Found(14, PAGINATION + "/@items", "items-not-body-path"));
	}

	@Test
	void checkGivesAnErrorAtEachPathWhenEachPathOfTheCursorPaginationHasAnError() {
		String file = withPagination(InvokerFiles.paginationExample(),
				"<pagination kind=\"cursor\" param=\"startAt\" next=\"body.$..next\" items=\"header.$.issues\""
						+ " total=\"body.$.total[\" more=\"body.$.more[0:1]\"/>");

		assertThat(errorsOf(file)).containsExactlyInAnyOrder(new Found(14, PAGINATION + "/@next", "indefinite-path"),
				new Found(14, PAGINATION + "/@items", "items-not-body-path"),
				new Found(14, PAGINATION + "/@total", "invalid-path"),
				new Found(14, PAGINATION + "/@more", "indefinite-path"));
	}

	// Correct paths: the 1 indefinite path at another attribute shows that the path rules have run

	@ParameterizedTest(name = "{0}")
	@MethodSource("correctPaths")
	void checkGivesNoErrorAtADefinitePathOfTheDialectWhenAnotherPathOfThePaginationIsIndefinite(String form,
			String pagination, String indefinite) {
		String file = withPagination(InvokerFiles.paginationExample(), pagination);

		assertThat(errorsOf(file)).containsExactly(new Found(14, PAGINATION + "/@" + indefinite, "indefinite-path"));
	}

	/** The last argument is the 1 attribute with an indefinite path; each other path is correct. */
	static Stream<Arguments> correctPaths() {
		return Stream.of(
				arguments("total and more as header paths",
						"<pagination kind=\"offset\" param=\"startAt\" items=\"body.$.issues[*]\""
								+ " total=\"header.$.total\""
								+ " more=\"header.$.x-more\"/>",
						"items"),
				arguments("items at the root of the body",
						"<pagination kind=\"page\" param=\"startAt\" items=\"body.$\" total=\"body.$..total\"/>",
						"total"),
				arguments("items with an index and a negative index",
						"<pagination kind=\"page\" param=\"startAt\" items=\"body.$.pages[0].groups[-1].issues\""
								+ " more=\"body.$.more.*\"/>",
						"more"),
				arguments("next of a cursor in a deep body path",
						"<pagination kind=\"cursor\" param=\"startAt\" next=\"body.$.response_metadata.next_cursor\""
								+ " items=\"body.$.members[*]\"/>",
						"items"),
				arguments("next of a cursor as a header path",
						"<pagination kind=\"cursor\" param=\"startAt\" next=\"header.$.x-ms-continuation\""
								+ " items=\"body.$.Documents\" total=\"body.$.Documents.length()\"/>",
						"total"),
				arguments("next of a link as a quoted name",
						"<pagination kind=\"link\" next=\"body.$['@odata.nextLink']\" items=\"body.$..value\"/>",
						"items"),
				arguments("next of a link as the URL of a link in the Link headers",
						"<pagination kind=\"link\" next=\"header.$.link.next\" items=\"body.$[0:10]\"/>", "items"),
				arguments("items as quoted names with a colon",
						"<pagination kind=\"page\" param=\"startAt\" items=\"body.$['p:receipt']['p:items']\""
								+ " total=\"body.$.counts[*]\"/>",
						"total"));
	}

	/** @return the example file of the paging with another pagination of the operation {@code searchIssues} */
	private static String withPagination(String file, String pagination) {
		return changed(file, PAGINATION_1, "      " + pagination);
	}

	/**
	 * @param parts the parts of the first request after its parameters, on the line 12, for example its headers and
	 *              its body; the parameter {@code startAt} and the item {@code start} of the config stay
	 * @return the example file of the paging with the parts in the first request and the config item {@code start}
	 */
	private static String withRequestParts(String parts) {
		String file = changed(InvokerFiles.paginationExample(), URL_ITEM,
				URL_ITEM + "<item name=\"start\" access=\"public\">0</item>");
		return changed(file, PARAMS_END, PARAMS_END + parts);
	}

	/** @return the example file of the paging with another parameter {@code startAt} on the line 10 */
	private static String withStartAt(String parameter) {
		return changed(withRequestParts(""), START_AT, "          " + parameter);
	}

	/** @return the example file of the paging with 1 more parameter of the first request, after {@code startAt} */
	private static String withParameter(String parameter) {
		return changed(withRequestParts(""), START_AT, START_AT + parameter);
	}

	/** @return the file with a pagination without {@code next} in the operation {@code listProjects}, on the line 20 */
	private static String withKnownErrorInListProjects(String file) {
		return changed(file, REQUEST_2, REQUEST_2 + "<pagination kind=\"link\" items=\"body.$\"/>");
	}

}
