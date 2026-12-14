package io.opencelium.core.invoker.edit;

import java.nio.file.Path;

import org.json.JSONException;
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
import io.opencelium.core.testsupport.InvokerChanges;
import io.opencelium.core.testsupport.InvokerRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.fixture.InvokerFiles;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.willThrow;

/**
 * An unexpected error of the change of the full invoker with {@code PUT /api/invokers/{key}} gets the status code 500
 * and the error {@code change-failed} in the problem-details form, with a fixed text. The text of the exception can
 * hold a value of the body, which can be a credential, so the response and the log name only the class of the
 * exception, and core keeps nothing of the change.
 * <p>
 * The read of the settings is the real one, and a test makes the read of the limit {@code invokers.max-size-mb} fail
 * after the upload. The change reads the limit after the access and the revision number, before the body.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class InvokerChangeFailureIntegrationTest {

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, InvokerChangeFailureIntegrationTest.class, () -> dataDir);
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
	void changeGivesChangeFailedWithoutTheTextOfTheExceptionWhenTheChangeFailsUnexpectedly(CapturedOutput output)
			throws JSONException {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String key = InvokerChanges.uploadExample(mvc, owner);
		InvokerChanges.Read read = InvokerChanges.read(mvc, owner, key);
		String marker = InvokerFiles.marker();
		willThrow(new IllegalStateException("The setting holds " + marker + ".")).given(settings)
			.integer(InvokerConfig.MAX_SIZE_MB);

		MvcTestResult change = InvokerRequests.change(mvc, owner.sessionJwt(), key, read.etag(),
				InvokerChanges.withDescription(read.body(), "A change that fails."));

		LoginRequests.assertProblem(change, HttpStatus.INTERNAL_SERVER_ERROR, "change-failed");
		assertThat(LoginRequests.bodyOf(change)).as("the error response").doesNotContain(marker);
		assertThat(output.getAll()).as("the log").contains(IllegalStateException.class.getSimpleName())
			.doesNotContain(marker);
		InvokerChanges.assertUnchanged(mvc, owner, key, read);
	}

}
