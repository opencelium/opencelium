package io.opencelium.core.invoker.store;

import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockPart;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.InvokerRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.fixture.InvokerFiles;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The read of an invoker with {@code GET /api/invokers/{key}} gives the revision number of the invoker in the header
 * {@code ETag}, as a strong entity tag: the number in quotes, without the prefix {@code W/}, for example {@code "8"}.
 * A new invoker has the revision number 1. Each upload with the query parameter {@code replace=true} that replaces the
 * invoker adds 1, and the upload needs no header {@code If-Match}. An upload without {@code replace=true} of the same
 * invoker name keeps a new invoker with the revision number 1, and the first invoker keeps its revision number.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class InvokerRevisionIntegrationTest {

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, InvokerRevisionIntegrationTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	@Test
	void readGivesTheEtagOfRevisionOneWhenTheOwnerReadsANewInvoker() {
		LoggedInUser user = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String key = InvokerRequests.keysOf(InvokerRequests.upload(mvc, user.sessionJwt(), exampleFile())).get(0);

		assertThat(etagsOfTheRead(user, key)).as("the header ETag of the read of a new invoker")
			.containsExactly("\"1\"");
	}

	@Test
	void readGivesTheEtagOfOneMoreRevisionWhenEachUploadWithReplaceReplacesTheInvokerWithoutIfMatch() {
		LoggedInUser user = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String key = InvokerRequests.keysOf(InvokerRequests.upload(mvc, user.sessionJwt(), exampleFile())).get(0);

		List<String> firstReplace = InvokerRequests.keysOf(
				InvokerRequests.uploadWithReplace(mvc, user.sessionJwt(), exampleFile()));
		assertThat(firstReplace).as("the invoker key of the first replace").containsExactly(key);
		assertThat(etagsOfTheRead(user, key)).as("the header ETag after the first replace")
			.containsExactly("\"2\"");

		List<String> secondReplace = InvokerRequests.keysOf(
				InvokerRequests.uploadWithReplace(mvc, user.sessionJwt(), exampleFile()));
		assertThat(secondReplace).as("the invoker key of the second replace").containsExactly(key);
		assertThat(etagsOfTheRead(user, key)).as("the header ETag after the second replace")
			.containsExactly("\"3\"");
	}

	@Test
	void readGivesTheEtagOfRevisionOneToEachInvokerWhenAnUploadWithoutReplaceKeepsANewInvokerWithTheSameName() {
		LoggedInUser user = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String first = InvokerRequests.keysOf(InvokerRequests.upload(mvc, user.sessionJwt(), exampleFile())).get(0);

		String second = InvokerRequests.keysOf(InvokerRequests.upload(mvc, user.sessionJwt(), exampleFile())).get(0);

		assertThat(second).as("the invoker key of the second upload").isNotEqualTo(first);
		assertThat(etagsOfTheRead(user, second)).as("the header ETag of the new invoker with the next number")
			.containsExactly("\"1\"");
		assertThat(etagsOfTheRead(user, first)).as("the header ETag of the first invoker")
			.containsExactly("\"1\"");
	}

	/** The values of the header {@code ETag} of a read of the invoker by its owner, which must succeed. */
	private List<String> etagsOfTheRead(LoggedInUser user, String key) {
		MvcTestResult read = InvokerRequests.read(mvc, user.sessionJwt(), key);
		assertThat(read).as("the read of the invoker key %s", key).hasStatusOk();
		return read.getResponse().getHeaders(HttpHeaders.ETAG);
	}

	/** The example file of an upload, with the invoker name {@code Example Desk}. */
	private static MockPart exampleFile() {
		return InvokerRequests.xmlFile("desk.xml", InvokerFiles.example());
	}

}
