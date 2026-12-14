package io.opencelium.core.invoker.store;

import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.core.invoker.model.InvokerConfig;
import io.opencelium.core.settings.SettingReader;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.InvokerRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.fixture.InvokerFiles;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.willThrow;

/**
 * An unexpected error of the make of an invoker with {@code POST /api/invokers} gets the status code 500 and the error
 * {@code make-failed} in the problem-details form, with a fixed text. The text of the exception can hold a value of the
 * body, which can be a credential, so the response and the log name only the class of the exception, and core keeps no
 * invoker.
 * <p>
 * The read of the settings is the real one, and the test makes the read of the limit {@code invokers.max-size-mb}
 * fail. The make reads the limit first, before the body.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class InvokerMakeFailureIntegrationTest {

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, InvokerMakeFailureIntegrationTest.class, () -> dataDir);
	}

	@MockitoSpyBean
	SettingReader settings;

	@Autowired
	MockMvcTester mvc;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	@Test
	void makeGivesMakeFailedWithoutTheTextOfTheExceptionWhenTheMakeFailsUnexpectedly(CapturedOutput output) {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String marker = InvokerFiles.marker();
		willThrow(new IllegalStateException("The setting holds " + marker + ".")).given(settings)
			.integer(InvokerConfig.MAX_SIZE_MB);

		MvcTestResult make = InvokerRequests.make(mvc, owner.sessionJwt(), InvokerFiles.exampleJsonForm());

		LoginRequests.assertProblem(make, HttpStatus.INTERNAL_SERVER_ERROR, "make-failed");
		assertThat(LoginRequests.bodyOf(make)).as("the error response").doesNotContain(marker);
		assertThat(output.getAll()).as("the log").contains(IllegalStateException.class.getSimpleName())
			.doesNotContain(marker);
		assertThat(InvokerRequests.listedAccessOf(InvokerRequests.list(mvc, owner.sessionJwt())))
			.as("the invokers of the sender").isEmpty();
	}

}
