package io.opencelium.startup.setup.values;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import io.opencelium.startup.testsupport.fixture.ValueSources;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The template of the setup file: a header that says how to use it, then one block for each question with the help
 * as comment lines and {@code key: default}. The template loads back as a setup file with exactly the defaults it
 * shows, also when a default needs YAML quoting.
 */
class SetupFileTemplateTest {

	@TempDir
	Path tmp;

	@Test
	void renderStartsWithTheHeaderThatSaysHowToUseTheFile() {
		String template = SetupFileTemplate.render(ValueSources.NAMES, List.of());

		assertThat(template).isEqualTo("""
				# OpenCelium setup file. Run: java -jar oc-app.jar setup --file <this file>
				# Every value below is the default of this machine. Remove a line, and the wizard
				# asks for it; with --batch every key is required.
				""");
	}

	@Test
	void renderWritesOneBlockPerQuestionWithTheHelpAsCommentsAndTheDefault() {
		var dataDir = value("data-dir", "Data directory", "Where the state lives.\nMust be writable.",
				"/srv/oc/data");
		var port = value("port", "Web port", "The HTTP port.", "9090");

		String template = SetupFileTemplate.render(ValueSources.NAMES, List.of(dataDir, port));

		assertThat(template).endsWith("""

				# Where the state lives.
				# Must be writable.
				data-dir: /srv/oc/data

				# The HTTP port.
				port: 9090
				""");
	}

	@Test
	void renderedTemplateLoadsBackToItsDefaults() throws IOException {
		var dataDir = value("data-dir", "Data directory", "Help.", "/srv/oc #1: data");
		var port = value("port", "Web port", "Help.", "010");
		Path file = Files.writeString(tmp.resolve("setup-values.yml"),
				SetupFileTemplate.render(ValueSources.NAMES, List.of(dataDir, port)));

		SetupValues values = SetupFile.load(file, List.of("data-dir", "port"), ValueSources.NAMES);

		assertThat(values.get("data-dir")).contains("/srv/oc #1: data");
		assertThat(values.get("port")).contains("010");
	}

	private static SetupValue<String> value(String key, String question, String help, String defaultValue) {
		return SetupValue.of(key, question, help, defaultValue, text -> Optional.empty(), Function.identity());
	}

}
