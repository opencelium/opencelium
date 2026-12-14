package io.opencelium.core.invoker.legacy;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;

import io.opencelium.common.invoker.Operation;
import io.opencelium.core.invoker.check.InvokerCheckRun;
import io.opencelium.core.invoker.check.InvokerCheckService;
import io.opencelium.core.invoker.model.CheckResult;
import io.opencelium.core.invoker.model.InvokerConfig;
import io.opencelium.core.invoker.model.InvokerWarning;
import io.opencelium.core.settings.SettingReader;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

/**
 * The converter removes an old {@code pagination} that the invoker format cannot hold, with the warning
 * {@code pagination-removed} at the old {@code pagination}, so that the converted invoker has no error:
 * <ul>
 * <li>An operation has 1 pagination at most, so the first old {@code pagination} of an operation with
 * {@code type="page"} converts, and each later one is removed.</li>
 * <li>An authentication step has no pagination, so its old {@code pagination} is removed, also when the step has
 * {@code type="page"}.</li>
 * <li>The second pass of the conversion gives the warning of a removed pagination, and the warning of the old test
 * operation that became a step, their place in the order of the file, also when the 2 come before any other
 * warning.</li>
 * </ul>
 * The tests read each old file through the check. A warning has the line number and the element path of its old part.
 */
class PaginationRemovalTest {

	/** The check with the size limit of 1 MB, so that the converted invoker of each test file is below it. */
	private static final InvokerCheckService CHECK = InvokerCheckRun.checkService(oneMegabyte());

	/** An old {@code pagination} that the invoker format holds, with its placeholders in {@link #PAGE_REQUEST}. */
	private static final String PAGINATION = "      <pagination>\n"
			+ "        <offset/>\n"
			+ "        <result ref=\"response.body.$.items\"/>\n"
			+ "      </pagination>\n";

	/** An old {@code pagination} with a {@code result} that is no definite path, which the rules of the check refuse. */
	private static final String BROKEN_PAGINATION = "      <pagination>\n"
			+ "        <offset/>\n"
			+ "        <result ref=\"response.body.$.items[*]\"/>\n"
			+ "      </pagination>\n";

	private static final String PAGE_REQUEST = "{url}/items?offset=@{offset}";

	/** The private item {@code token}: it names the operation {@code login}, which becomes an authentication step. */
	private static final String TOKEN_ITEM = "    <item name=\"token\" type=\"string\" visibility=\"private\">"
			+ "%{login.body.token}</item>\n";

	@Test
	void checkRemovesTheSecondPaginationWithPaginationRemovedWhenAPageOperationHasMoreThanOnePagination() {
		String oldFile = oldFile("", oldOperation("ListItems", "page", PAGE_REQUEST, PAGINATION + PAGINATION));

		CheckResult result = check(oldFile);

		assertThat(result.errors()).as("the errors of the converted invoker").isEmpty();
		assertThat(result.invoker().operations()).as("the operations")
			.singleElement()
			.extracting(Operation::pagination)
			.as("the pagination of the operation")
			.isNotNull();
		assertThat(result.warnings()).as("the conversion warnings")
			.extracting(InvokerWarning::line, InvokerWarning::path, warning -> warning.code().code())
			.containsExactly(tuple(linesOf(oldFile, "<pagination>").get(1), "/invoker/operations/operation[1]/pagination",
					"pagination-removed"));
	}

	@Test
	void checkRemovesThePaginationWithPaginationRemovedWhenTheOldOperationIsAnAuthenticationStep() {
		String oldFile = oldFile(TOKEN_ITEM, oldOperation("login", "page", PAGE_REQUEST, PAGINATION)
				+ oldOperation("ListItems", "", "{url}/items", ""));

		CheckResult result = check(oldFile);

		assertThat(result.errors()).as("the errors of the converted invoker").isEmpty();
		assertThat(result.invoker().authentication()).as("the authentication steps").hasSize(1);
		assertThat(result.warnings()).as("the conversion warnings")
			.extracting(InvokerWarning::line, InvokerWarning::path, warning -> warning.code().code())
			.containsExactly(tuple(linesOf(oldFile, "<pagination>").getFirst(),
					"/invoker/operations/operation[1]/pagination", "pagination-removed"));
	}

	/**
	 * The old test operation {@code login} is the first operation and becomes a step, and the operation 2 has a
	 * pagination that the rules of the check refuse. No other warning stands between the 2 parts, so the warnings come
	 * with the same place in the list, and they keep the order of the file.
	 */
	@Test
	void checkGivesTheWarningsInTheOrderOfTheFileWhenAStepIsTheOldTestOperationBeforeARemovedPagination() {
		String oldFile = oldFile(TOKEN_ITEM, oldOperation("login", "test", "{url}/login", "")
				+ oldOperation("ListItems", "page", PAGE_REQUEST, BROKEN_PAGINATION));

		CheckResult result = check(oldFile);

		assertThat(result.errors()).as("the errors of the converted invoker").isEmpty();
		assertThat(result.warnings()).as("the conversion warnings")
			.extracting(InvokerWarning::path, warning -> warning.code().code())
			.containsExactly(tuple("/invoker/operations/operation[1]", "test-operation-changed"),
					tuple("/invoker/operations/operation[2]/pagination", "pagination-removed"));
	}

	@Test
	void checkGivesTheWarningsInTheOrderOfTheFileWhenARemovedPaginationIsBeforeAStepThatIsTheOldTestOperation() {
		String oldFile = oldFile(TOKEN_ITEM, oldOperation("ListItems", "page", PAGE_REQUEST, BROKEN_PAGINATION)
				+ oldOperation("login", "test", "{url}/login", ""));

		CheckResult result = check(oldFile);

		assertThat(result.errors()).as("the errors of the converted invoker").isEmpty();
		assertThat(result.warnings()).as("the conversion warnings")
			.extracting(InvokerWarning::path, warning -> warning.code().code())
			.containsExactly(tuple("/invoker/operations/operation[1]/pagination", "pagination-removed"),
					tuple("/invoker/operations/operation[2]", "test-operation-changed"));
	}

	/**
	 * The old test operation is a step, and the 100 operations after it have {@code type="test"}, so each gives the
	 * warning {@code extra-test-operation}. The last operation has a broken pagination. The warning of that pagination is
	 * not among the first 100 warnings, but the converted invoker has no pagination.
	 */
	@Test
	void checkRemovesThePaginationWithoutItsWarningWhenTheWarningComesAfterThe100thWarning() {
		String extraTests = IntStream.rangeClosed(1, 100)
			.mapToObj(number -> oldOperation("extra" + number, "test", "{url}/extra" + number, ""))
			.reduce("", String::concat);
		String oldFile = oldFile(TOKEN_ITEM, oldOperation("login", "test", "{url}/login", "") + extraTests
				+ oldOperation("ListItems", "page", PAGE_REQUEST, BROKEN_PAGINATION));

		CheckResult result = check(oldFile);

		assertThat(result.errors()).as("the errors of the converted invoker").isEmpty();
		assertThat(result.invoker().operations().getLast().pagination()).as("the pagination of the last operation")
			.isNull();
		assertThat(result.warnings()).as("the conversion warnings")
			.hasSize(100)
			.extracting(warning -> warning.code().code())
			.doesNotContain("pagination-removed");
	}

	private static CheckResult check(String oldFile) {
		return CHECK.check(oldFile.getBytes(StandardCharsets.UTF_8));
	}

	private static SettingReader oneMegabyte() {
		SettingReader settings = mock(SettingReader.class);
		given(settings.integer(InvokerConfig.MAX_SIZE_MB)).willReturn(1);
		return settings;
	}

	/** @return the lines, from 1, of each line of the file that holds the part, in their order */
	private static List<Integer> linesOf(String file, String part) {
		List<String> lines = file.lines().toList();
		return IntStream.range(0, lines.size()).filter(i -> lines.get(i).contains(part)).mapToObj(i -> i + 1).toList();
	}

	/**
	 * @param items      the old items after the public item {@code url}
	 * @param operations the old operations
	 * @return an old file with the public item {@code url}, the items and the operations
	 */
	private static String oldFile(String items, String operations) {
		return "<invoker>\n"
				+ "  <name>Legacy Issue Desk</name>\n"
				+ "  <requiredData>\n"
				+ "    <item name=\"url\" type=\"string\" visibility=\"public\"/>\n"
				+ items
				+ "  </requiredData>\n"
				+ "  <operations>\n"
				+ operations
				+ "  </operations>\n"
				+ "</invoker>\n";
	}

	/**
	 * @param type       the value of the attribute {@code type}; empty for the type of an operation without a special
	 *                   meaning
	 * @param endpoint   the old endpoint of the GET request
	 * @param pagination the old {@code pagination} of the operation; empty for an operation without one
	 */
	private static String oldOperation(String name, String type, String endpoint, String pagination) {
		return "    <operation name=\"" + name + "\" type=\"" + type + "\">\n"
				+ "      <request>\n"
				+ "        <method>GET</method>\n"
				+ "        <endpoint>" + endpoint + "</endpoint>\n"
				+ "      </request>\n"
				+ pagination
				+ "      <response>\n"
				+ "        <success status=\"200\"/>\n"
				+ "        <fail status=\"401\"/>\n"
				+ "      </response>\n"
				+ "    </operation>\n";
	}

}
