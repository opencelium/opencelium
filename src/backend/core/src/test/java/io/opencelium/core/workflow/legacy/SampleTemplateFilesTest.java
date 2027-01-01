package io.opencelium.core.workflow.legacy;

import java.util.List;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import io.opencelium.core.testsupport.fixture.SampleTemplateFiles;

import static org.assertj.core.api.Assertions.assertThat;

class SampleTemplateFilesTest {

	@ParameterizedTest(name = "{0}")
	@MethodSource("samples")
	void convertGivesTheExpectedFileWhenTheOldFileIsASampleFile(String sample) {
		ConvertedTemplate converted = ConvertedTemplate.of(SampleTemplateFiles.old(sample));

		assertThat(converted.body().fields()).as("the converted file of %s", sample)
			.isEqualTo(ConvertedTemplate.bodyOf(SampleTemplateFiles.expected(sample)).fields());
	}

	static List<String> samples() {
		return SampleTemplateFiles.names();
	}

}
