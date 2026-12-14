package io.opencelium.core.invoker.legacy;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;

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
 * The second pass of the conversion gives the warning of the old test operation that became an authentication step its
 * place in the order of the file, and the result keeps the first 100 warnings of the merged list. The old test
 * operation {@code login} gives the value of the private item {@code token}, so it becomes a step. The converted
 * invoker has the test operation also when its warning is not among the first 100.
 */
class TestOperationChoiceTest {

	/** The check with the size limit of 1 MB, so that the converted invoker of each test file is below it. */
	private static final InvokerCheckService CHECK = InvokerCheckRun.checkService(oneMegabyte());

	private static final int EXTRA_TEST_OPERATIONS = 109;

	/**
	 * The old test operation is the first of 110 operations with {@code type="test"}, so the 109 later ones give the
	 * warning {@code extra-test-operation}, and the converter keeps 100 of them. The warning of the old test operation
	 * comes before all of them, so it takes the first place, and the warning of the operation 100 is the last one of
	 * the result. The first operation after the step is the test operation.
	 */
	@Test
	void checkGivesTheFirst100WarningsInTheOrderOfTheFileWhenTheWarningOfTheOldTestOperationComesBeforeThem() {
		String operations = oldOperation("login", "test")
				+ IntStream.rangeClosed(1, EXTRA_TEST_OPERATIONS)
					.mapToObj(number -> oldOperation("test" + number, "test"))
					.reduce("", String::concat);

		CheckResult result = check(oldFile("", operations));

		assertThat(result.errors()).as("the errors of the converted invoker").isEmpty();
		assertThat(result.invoker().test()).as("the test operation").isEqualTo("test1");
		List<InvokerWarning> warnings = result.warnings();
		assertThat(warnings).as("the conversion warnings").hasSize(100);
		assertThat(warnings.getFirst()).as("the first warning")
			.extracting(warning -> warning.path(), warning -> warning.code().code())
			.containsExactly("/invoker/operations/operation[1]", "test-operation-changed");
		assertThat(warnings.subList(1, 100)).as("the other warnings")
			.extracting(warning -> warning.path(), warning -> warning.code().code())
			.containsExactlyElementsOf(IntStream.rangeClosed(2, 100)
				.mapToObj(position -> tuple("/invoker/operations/operation[" + position + "]", "extra-test-operation"))
				.toList());
	}

	/**
	 * The old file has 101 elements {@code icon} before the operations, and each gives the warning {@code icon-removed},
	 * so the first 100 warnings are the warnings of the icons. The warning of the old test operation comes after them:
	 * it is not among the first 100, and the result does not have it. The first operation after the step is still the
	 * test operation.
	 */
	@Test
	void checkGivesTheTestOperationAndNoWarningOfTheOldTestOperationWhenItsWarningComesAfterThe100thWarning() {
		String icons = "  <icon>desk.png</icon>\n".repeat(101);

		CheckResult result = check(oldFile(icons, oldOperation("login", "test") + oldOperation("GetVM", "")));

		assertThat(result.errors()).as("the errors of the converted invoker").isEmpty();
		assertThat(result.invoker().test()).as("the test operation").isEqualTo("GetVM");
		assertThat(result.warnings()).as("the conversion warnings")
			.hasSize(100)
			.extracting(warning -> warning.code().code())
			.containsOnly("icon-removed");
	}

	private static CheckResult check(String oldFile) {
		return CHECK.check(oldFile.getBytes(StandardCharsets.UTF_8));
	}

	/**
	 * @param parts      the lines between the name and the element {@code requiredData}
	 * @param operations the old operations
	 * @return an old file with the public item {@code url}, the private item {@code token} that names the operation
	 *         {@code login}, and the operations
	 */
	private static String oldFile(String parts, String operations) {
		return "<invoker>\n"
				+ "  <name>Legacy VM Desk</name>\n"
				+ parts
				+ "  <requiredData>\n"
				+ "    <item name=\"url\" type=\"string\" visibility=\"public\"/>\n"
				+ "    <item name=\"token\" type=\"string\" visibility=\"private\">%{login.body.token}</item>\n"
				+ "  </requiredData>\n"
				+ "  <operations>\n"
				+ operations
				+ "  </operations>\n"
				+ "</invoker>\n";
	}

	/** @return an old operation with a method, an endpoint without a parameter, and the success and the fail status */
	private static String oldOperation(String name, String type) {
		return "    <operation name=\"" + name + "\" type=\"" + type + "\">\n"
				+ "      <request>\n"
				+ "        <method>GET</method>\n"
				+ "        <endpoint>{url}/api/" + name + "</endpoint>\n"
				+ "      </request>\n"
				+ "      <response>\n"
				+ "        <success status=\"200\"/>\n"
				+ "        <fail status=\"401\"/>\n"
				+ "      </response>\n"
				+ "    </operation>\n";
	}

	private static SettingReader oneMegabyte() {
		SettingReader settings = mock(SettingReader.class);
		given(settings.integer(InvokerConfig.MAX_SIZE_MB)).willReturn(1);
		return settings;
	}

}
