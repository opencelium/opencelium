package io.opencelium.core.invoker.check;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import io.opencelium.core.invoker.model.CheckResult;
import io.opencelium.core.invoker.model.InvokerConfig;
import io.opencelium.core.invoker.xml.InvokerXmlWriter;
import io.opencelium.core.settings.SettingReader;
import io.opencelium.core.testsupport.assertion.InvokerFileAssertions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

/**
 * The 14 old invoker files of the folder {@code runtime/invoker} of OpenCelium 5 are the sample files. The check
 * converts each sample file without an error, and the XML form of its converted invoker has equal content with its
 * expected file. The sample files are in the folder {@code samples} of the test resources of this package, byte for
 * byte as OpenCelium 5 has them, and each expected file has the name of its sample file in the folder
 * {@code expected}. The 2 parts are 2 tests, so that a failure tells whether the conversion has an error or gives
 * another invoker than the expected file.
 */
class SampleFileConversionTest {

	/**
	 * The default value of the setting of the size limit, 10 MB, so that each sample file passes the check as an upload
	 * with the default settings.
	 */
	private static final int DEFAULT_MAX_SIZE_MB = 10;

	private static final InvokerCheckService CHECK = InvokerCheckRun.checkService(defaultSizeLimit());

	private static final String SAMPLES = "samples/";

	private static final String EXPECTED = "expected/";

	/** The names of the 14 sample files. */
	private static final List<String> SAMPLE_FILES = List.of("GraphQLZero.xml", "azure-2.xml", "azure-3.xml",
			"datagerry.xml", "fake_invoker.xml", "github.xml", "i-doit.xml", "ivanti.xml", "nutanix.xml", "otrs.xml",
			"slack.xml", "timeout-tester.xml", "vmware-4.xml", "vmware.xml");

	static List<String> sampleFiles() {
		return SAMPLE_FILES;
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("sampleFiles")
	void checkGivesAConvertedInvokerWithoutAnErrorWhenTheFileIsASampleFile(String sample) throws IOException {
		CheckResult result = CHECK.check(resource(SAMPLES + sample));

		assertThat(result.converted()).as("the sample file %s is converted", sample).isTrue();
		assertThat(result.errors()).as("the errors of the converted invoker of %s", sample).isEmpty();
	}

	/** The expected file is read first, so that a missing expected file is the reason of the failure. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("sampleFiles")
	void checkGivesAConvertedInvokerWithEqualContentToTheExpectedFileWhenTheFileIsASampleFile(String sample)
			throws IOException {
		byte[] expected = resource(EXPECTED + sample);

		CheckResult result = CHECK.check(resource(SAMPLES + sample));

		assertThat(result.errors()).as("the errors of the converted invoker of %s", sample).isEmpty();
		ByteArrayOutputStream written = new ByteArrayOutputStream();
		InvokerXmlWriter.write(result.invoker(), written);
		InvokerFileAssertions.assertEqualContent("the XML form of the converted invoker of " + sample, expected,
				written.toByteArray());
	}

	/**
	 * @param name the name of the file relative to the test resources of this package
	 * @return the bytes of the file; the test fails when the file is not there
	 */
	private static byte[] resource(String name) throws IOException {
		try (InputStream file = SampleFileConversionTest.class.getResourceAsStream(name)) {
			assertThat(file).as("the file %s in the test resources of the package of the check", name).isNotNull();
			return file.readAllBytes();
		}
	}

	private static SettingReader defaultSizeLimit() {
		SettingReader settings = mock(SettingReader.class);
		given(settings.integer(InvokerConfig.MAX_SIZE_MB)).willReturn(DEFAULT_MAX_SIZE_MB);
		return settings;
	}

}
