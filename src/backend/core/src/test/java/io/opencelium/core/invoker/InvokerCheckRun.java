package io.opencelium.core.invoker;

import java.nio.charset.StandardCharsets;
import java.util.List;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import io.opencelium.core.settings.SettingReader;
import io.opencelium.core.testsupport.fixture.InvokerFiles;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * The check of 1 invoker file for the tests of the rules: a changed example file, its errors as the check result gives
 * them, or its JSON form. The check result and its errors are package-private, so the helper is in the package of the
 * check and not in {@code testsupport}.
 */
final class InvokerCheckRun {

	/** The check of a file reads no setting; the read of the limit is a part of the endpoint. */
	private static final InvokerCheckService CHECK = new InvokerCheckService(mock(SettingReader.class),
			new InvokerFileParser());

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private InvokerCheckRun() {
	}

	/** @return the errors of the check result of the file, in the order of the check result */
	static List<Found> errorsOf(String file) {
		return CHECK.check(file.getBytes(StandardCharsets.UTF_8)).errors().stream()
			.map(error -> new Found(error.line(), error.path(), error.code().code()))
			.toList();
	}

	/** @return the JSON form in the check result of the file, as the check endpoint writes it; the file must be valid */
	static JsonNode invokerOf(String file) {
		CheckResult result = CHECK.check(file.getBytes(StandardCharsets.UTF_8));
		assertThat(result.errors()).as("the errors of the file").isEmpty();
		return JSON.readTree(JSON.writeValueAsString(InvokerCheckController.CheckResponse.of(result))).get("invoker");
	}

	/** @return the example file with 1 part changed; the part occurs 1 time in the example file */
	static String example(String part, String changed) {
		return changed(InvokerFiles.example(), part, changed);
	}

	/** @return the file with 1 part changed; the part occurs 1 time in the file */
	static String changed(String file, String part, String changed) {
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
	record Found(int line, String path, String code) {

	}

}
