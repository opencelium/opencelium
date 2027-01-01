package io.opencelium.core.testsupport.fixture;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/// Each old template file of the folder `samples`, and the template file with the same name that its conversion must
/// give. A person writes the expected file from the rules of the conversion: a file that the converter writes proves
/// nothing. The 2 files have only invented names and values.
public final class SampleTemplateFiles {

	private static final String FOLDER = "/io/opencelium/core/workflow/legacy/";

	private static final String SAMPLES = "samples";

	private static final String EXPECTED = "expected";

	private SampleTemplateFiles() {
	}

	public static List<String> names() {
		List<String> samples = namesIn(SAMPLES);
		assertThat(samples).as("the sample files").isNotEmpty();
		assertThat(namesIn(EXPECTED)).as("the expected files").isEqualTo(samples);
		return samples;
	}

	public static String old(String name) {
		return textOf(SAMPLES, name);
	}

	public static String expected(String name) {
		return textOf(EXPECTED, name);
	}

	private static List<String> namesIn(String folder) {
		try (Stream<Path> files = Files.list(pathOf(folder))) {
			return files.map(file -> file.getFileName().toString()).sorted().toList();
		}
		catch (IOException failure) {
			throw new UncheckedIOException(failure);
		}
	}

	private static String textOf(String folder, String name) {
		try {
			return Files.readString(pathOf(folder).resolve(name));
		}
		catch (IOException failure) {
			throw new UncheckedIOException(failure);
		}
	}

	private static Path pathOf(String folder) {
		URL resource = SampleTemplateFiles.class.getResource(FOLDER + folder);
		assertThat(resource).as("the folder %s in the test resources", folder).isNotNull();
		try {
			return Path.of(resource.toURI());
		}
		catch (URISyntaxException failure) {
			throw new IllegalStateException(failure);
		}
	}

}
