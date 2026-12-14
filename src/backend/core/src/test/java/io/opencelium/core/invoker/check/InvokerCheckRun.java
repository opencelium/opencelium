package io.opencelium.core.invoker.check;

import java.nio.charset.StandardCharsets;
import java.util.List;

import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import io.opencelium.common.invoker.Invoker;
import io.opencelium.core.invoker.model.CheckResult;
import io.opencelium.core.invoker.model.XmlElement;
import io.opencelium.core.settings.SettingReader;
import io.opencelium.core.testsupport.fixture.InvokerFiles;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * The check of 1 invoker file for the tests of the rules: a changed example file, its errors as the check result gives
 * them, its JSON form, its invoker model, or its element tree as the XML reader gives it. It builds the check service
 * with the XML reader and writes the response of the check endpoint, which are package-private, so the helper is in the
 * package of the check and not in {@code testsupport}.
 */
public final class InvokerCheckRun {

	/** The check of a file reads no setting; the read of the limit is a part of the endpoint. */
	private static final InvokerCheckService CHECK = checkService(mock(SettingReader.class));

	/** Reads each number as a decimal, so that a test sees each digit of the JSON text. */
	private static final JsonMapper EXACT = JsonMapper.builder()
		.enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
		.build();

	private static final JsonMapper JSON = JsonMapper.builder().build();

	/** The body of the response of the first operation of the example file, from the line 19 to the line 22. */
	private static final String RESPONSE_1_BODY = "          <body contentType=\"application/json\">\n"
			+ "            <field name=\"id\" type=\"integer\" format=\"int64\"/>\n"
			+ "            <field name=\"labels\" type=\"array\"><items type=\"string\"/></field>\n"
			+ "          </body>";

	/** The body of the request of the second operation of the example file, from the line 30 to the line 33. */
	private static final String REQUEST_2_BODY = "        <body contentType=\"application/json\">\n"
			+ "          <field name=\"subject\" type=\"string\" required=\"true\"/>\n"
			+ "          <field name=\"priority\" type=\"integer\">3</field>\n"
			+ "        </body>";

	private InvokerCheckRun() {
	}

	/**
	 * @param settings the settings that give the size limit of a file
	 * @return a check service with the XML reader of the check, for a test outside the package of the check
	 */
	public static InvokerCheckService checkService(SettingReader settings) {
		return new InvokerCheckService(settings, new InvokerFileParser());
	}

	/**
	 * @param body the text of the body element in place of the 4 lines of the body of the second request
	 * @return the example file with another body of the second request; the body starts on the line 30
	 */
	public static String withRequestBody(String body) {
		return example(REQUEST_2_BODY, body);
	}

	/**
	 * @param body the text of the body element in place of the 4 lines of the body of the first response
	 * @return the example file with another body of the first response; the body starts on the line 19
	 */
	public static String withResponseBody(String body) {
		return example(RESPONSE_1_BODY, body);
	}

	/**
	 * The body of the request starts 8 lines after the last line of the body of the response: on the line 27 when
	 * the body of the response has 1 line.
	 *
	 * @return the example file with other bodies of the first response and of the second request; the body of the
	 *         response starts on the line 19
	 */
	public static String withBodies(String responseBody, String requestBody) {
		return changed(withResponseBody(responseBody), REQUEST_2_BODY, requestBody);
	}

	/** @return the JSON text read as {@link #invokerOf(String)} reads the JSON form, with each number exact */
	public static JsonNode jsonOf(String text) {
		return EXACT.readTree(text);
	}

	/** @return the errors of the check result of the file, in the order of the check result */
	public static List<Found> errorsOf(String file) {
		return CHECK.check(file.getBytes(StandardCharsets.UTF_8)).errors().stream()
			.map(error -> new Found(error.line(), error.path(), error.code().code()))
			.toList();
	}

	/**
	 * @return the JSON form in the check result of the file, as the check endpoint writes it, with each number read as
	 *         its exact decimal; the file must be valid
	 */
	public static JsonNode invokerOf(String file) {
		CheckResult result = CHECK.check(file.getBytes(StandardCharsets.UTF_8));
		assertThat(result.errors()).as("the errors of the file").isEmpty();
		return EXACT.readTree(JSON.writeValueAsString(InvokerCheckController.CheckResponse.of(result))).get("invoker");
	}

	/** @return the invoker model in the check result of the file; the file must be valid */
	public static Invoker modelOf(String file) {
		return modelOf(file.getBytes(StandardCharsets.UTF_8));
	}

	/**
	 * @param file the bytes of an invoker file, for example a file that the invoker writer gave
	 * @return the invoker model in the check result of the file; the file must be valid
	 */
	public static Invoker modelOf(byte[] file) {
		CheckResult result = CHECK.check(file);
		assertThat(result.errors()).as("the errors of the file").isEmpty();
		return result.invoker();
	}

	/**
	 * @param file an invoker file that is safe and well-formed XML, of any format version
	 * @return the element tree of the file as the XML reader of the check gives it, with the line of each element
	 */
	public static XmlElement treeOf(String file) {
		ParsedFile parsed = new InvokerFileParser().read(file.getBytes(StandardCharsets.UTF_8));
		assertThat(parsed).as("the read of the file").isInstanceOf(ParsedFile.Tree.class);
		return ((ParsedFile.Tree) parsed).root();
	}

	/** @return the example file with 1 part changed; the part occurs 1 time in the example file */
	public static String example(String part, String changed) {
		return changed(InvokerFiles.example(), part, changed);
	}

	/** @return the example file of the authentication with 1 part changed; the part occurs 1 time in it */
	public static String authentication(String part, String changed) {
		return changed(InvokerFiles.authenticationExample(), part, changed);
	}

	/** @return the file with 1 part changed; the part occurs 1 time in the file */
	public static String changed(String file, String part, String changed) {
		assertThat(file).as("the file").containsOnlyOnce(part);
		return file.replace(part, changed);
	}

	/**
	 * An error of the check result with its error code as the check result gives it.
	 *
	 * @param line the line number of the error
	 * @param path the element path of the error
	 * @param code the error code
	 */
	public record Found(int line, String path, String code) {

	}

}
