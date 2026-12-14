package io.opencelium.core.invoker.check;

import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;

import io.opencelium.core.invoker.model.CheckResult;
import io.opencelium.core.settings.SettingReader;
import io.opencelium.core.testsupport.fixture.InvokerFiles;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * Spring writes the body of a response to the log at the level DEBUG, with the text of the response. The JSON form of a
 * valid invoker file holds the values of the file, which can be credentials: the text of an item, also of a private
 * item, the default value of a header, of a parameter and of a field, also in an authentication step, and the text of an
 * error condition. The text of the check response shows none of them.
 */
class CheckResponseTest {

	private final InvokerCheckService check = new InvokerCheckService(mock(SettingReader.class),
			new InvokerFileParser());

	@Test
	void toStringShowsNoTextOfTheFileWhenTheFileIsValidAndHasTheMarkerInEachPart() {
		String marker = InvokerFiles.marker();
		String file = InvokerFiles.eachPart(marker);

		CheckResult result = check.check(file.getBytes(StandardCharsets.UTF_8));

		assertThat(result.valid()).as("the file is valid").isTrue();
		String text = InvokerCheckController.CheckResponse.of(result).toString();
		assertThat(text).doesNotContain(marker).contains("valid=true", "invoker=present", "errors=0");
	}

	@Test
	void toStringShowsNoTextOfTheFileWhenTheFileHasAnUnknownElementWithTheMarkerAsItsName() {
		String marker = InvokerFiles.marker();
		String file = InvokerFiles.example().replace("  <name>Example Desk</name>",
				"  <name>Example Desk</name><" + marker + "/>");

		CheckResult result = check.check(file.getBytes(StandardCharsets.UTF_8));

		String text = InvokerCheckController.CheckResponse.of(result).toString();
		assertThat(text).doesNotContain(marker).contains("valid=false", "invoker=absent", "errors=1");
	}

}
