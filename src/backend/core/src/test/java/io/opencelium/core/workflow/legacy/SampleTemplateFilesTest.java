package io.opencelium.core.workflow.legacy;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import io.opencelium.core.testsupport.fixture.SampleTemplateFiles;
import io.opencelium.execution.script.quickjs.QuickJsScriptEngine;

import static org.assertj.core.api.Assertions.assertThat;

/// The fake script engine accepts each code, so only the real one finds an incorrect script.
@Timeout(60)
class SampleTemplateFilesTest {

	@AutoClose
	private static final QuickJsScriptEngine ENGINE = new QuickJsScriptEngine();

	@ParameterizedTest(name = "{0}")
	@MethodSource("samples")
	void convertGivesTheExpectedFileWithoutAnErrorOfASaveWhenTheOldFileIsASampleFile(String sample) {
		ConvertedTemplate converted = ConvertedTemplate.of(SampleTemplateFiles.old(sample), Optional.of(ENGINE));

		assertThat(converted.body().fields()).as("the converted file of %s", sample)
			.isEqualTo(ConvertedTemplate.bodyOf(SampleTemplateFiles.expected(sample)).fields());
	}

	static List<String> samples() {
		return SampleTemplateFiles.names();
	}

}
