package io.opencelium.core.invoker.xml;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.stream.Stream;

import org.json.JSONException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.skyscreamer.jsonassert.JSONAssert;
import org.skyscreamer.jsonassert.JSONCompareMode;
import tools.jackson.databind.json.JsonMapper;

import io.opencelium.common.invoker.Invoker;
import io.opencelium.core.invoker.check.InvokerCheckRun;
import io.opencelium.core.invoker.json.InvokerJsonForm;
import io.opencelium.core.invoker.model.CheckResult;
import io.opencelium.core.invoker.model.InvokerConfig;
import io.opencelium.core.settings.SettingReader;
import io.opencelium.core.testsupport.assertion.InvokerFileAssertions;
import io.opencelium.core.testsupport.fixture.InvokerFiles;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * A valid invoker file goes through the check and the invoker writer: the file, its invoker model, and the file of
 * that model. The written file has equal content with the file, by the rules of equal content, for each example file
 * and for a file of each part of the invoker format that the rules of equal content name: indexed fields and items, an
 * XML body with attributes and namespaces, a GraphQL body, the characters <code>\{</code> and <code>\:</code>, the
 * config items with each access, {@code encode} and lifetime, the authentication steps, the pagination with each
 * target, the refusal rules, and default values in each form of the XML. The check reads the written file back to a
 * model with the same JSON form, so that an upload of a downloaded file keeps the invoker as it was. Each number of the
 * JSON form keeps its digits and its scale, as the stored form keeps them: {@code 0.50} stays {@code 0.50}, and
 * {@code 1E+3} stays {@code 1E+3}.
 */
class InvokerRoundTripTest {

	static Stream<Arguments> equalContentFiles() {
		Stream<Arguments> files = InvokerFiles.equalContentFiles().entrySet().stream()
			.map(file -> arguments(file.getKey(), file.getValue()));
		return Stream.concat(files, Stream.of(arguments("the refusal rules", InvokerFiles.refusalRules())));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("equalContentFiles")
	void writeGivesAFileWithEqualContentWhenTheModelIsTheModelOfAValidFile(String description, String file)
			throws IOException {
		Invoker model = InvokerCheckRun.modelOf(file);

		byte[] written = written(model);

		InvokerFileAssertions.assertEqualContent(description, file.getBytes(StandardCharsets.UTF_8), written);
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("equalContentFiles")
	void writeGivesAFileThatTheCheckReadsWithTheSameJsonFormWhenTheModelIsTheModelOfAValidFile(String description,
			String file) throws IOException {
		Invoker model = InvokerCheckRun.modelOf(file);

		Invoker read = InvokerCheckRun.modelOf(written(model));

		assertThat(InvokerJsonForm.of(read)).as("the JSON form of the written file of %s", description)
			.isEqualTo(InvokerJsonForm.of(model));
	}

	@Test
	void theJsonFormHasTheRefusalRulesAndGivesTheSameModelBackWhenTheFileHasRefusalRules() throws JSONException {
		Invoker model = InvokerCheckRun.modelOf(InvokerFiles.refusalRules());
		SettingReader settings = mock(SettingReader.class);
		when(settings.integer(InvokerConfig.MAX_SIZE_MB)).thenReturn(10);

		Map<String, Object> jsonForm = InvokerJsonForm.of(model);
		CheckResult read = InvokerCheckRun.checkService(settings).check(InvokerJsonForm.read(jsonForm));

		JSONAssert.assertEquals(InvokerFiles.refusalRulesJsonForm(),
				JsonMapper.builder().build().writeValueAsString(jsonForm), JSONCompareMode.STRICT);
		assertThat(read.errors()).as("the errors of the JSON form").isEmpty();
		assertThat(read.invoker()).as("the model of the JSON form").isEqualTo(model);
	}

	private static byte[] written(Invoker invoker) throws IOException {
		ByteArrayOutputStream file = new ByteArrayOutputStream();
		InvokerXmlWriter.write(invoker, file);
		return file.toByteArray();
	}

}
