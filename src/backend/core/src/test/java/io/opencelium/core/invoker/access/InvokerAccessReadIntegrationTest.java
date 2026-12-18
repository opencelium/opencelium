package io.opencelium.core.invoker.access;

import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.Base64;

import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.skyscreamer.jsonassert.JSONAssert;
import org.skyscreamer.jsonassert.JSONCompareMode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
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
import io.opencelium.core.user.store.UserDocument;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * An OpenCelium user with the access level {@code admin} reads the owner and the ACL entries of an invoker with
 * {@code GET /api/invokers/{key}/access}. The owner has {@code admin} without the role {@code ADMIN}. The response has
 * the status code 200 and only the fields {@code owner}, with the username of the owner, and {@code entries}, which is
 * empty for an invoker without ACL entries. An OpenCelium user of the same tenant without access gets the response of
 * an invoker key that no invoker has, the status code 404 with the error {@code invoker-not-found}, so that the
 * response does not show that the invoker exists. The 2 OpenCelium users of the tests have the role {@code MEMBER}.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class InvokerAccessReadIntegrationTest {

	private static final String COLLECTION = "invokers";

	private static final SecureRandom RANDOM = new SecureRandom();

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, InvokerAccessReadIntegrationTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	@Test
	void readAccessGivesTheUsernameOfTheOwnerAndNoEntryWhenTheOwnerReadsAnInvokerWithoutEntries() throws Exception {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String key = uploadAnInvoker(owner);

		MvcTestResult access = InvokerRequests.readAccess(mvc, owner.sessionJwt(), key);

		assertThat(access).as("the read of the access").hasStatusOk()
			.hasContentTypeCompatibleWith(MediaType.APPLICATION_JSON);
		JSONAssert.assertEquals("the owner and the ACL entries",
				"{ \"owner\": \"" + usernameOf(owner) + "\", \"entries\": [] }", LoginRequests.bodyOf(access),
				JSONCompareMode.STRICT);
	}

	/**
	 * The test compares the response to the other OpenCelium user with the response to the same invoker key after the
	 * invoker is gone, so that the 2 responses can be equal in each byte.
	 */
	@Test
	void readAccessGivesTheResponseOfAnUnknownKeyWhenAnotherUserOfTheTenantHasNoAccess() {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		LoggedInUser other = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String key = uploadAnInvoker(owner);
		assertThat(InvokerRequests.readAccess(mvc, owner.sessionJwt(), key)).as("the read of the owner")
			.hasStatusOk();

		MvcTestResult readOfAnother = InvokerRequests.readAccess(mvc, other.sessionJwt(), key);

		LoginRequests.assertProblem(readOfAnother, HttpStatus.NOT_FOUND, "invoker-not-found");
		long removed = mongo.getCollection(COLLECTION).deleteOne(new Document("_id", key)).getDeletedCount();
		assertThat(removed).as("the removed invoker").isEqualTo(1L);
		MvcTestResult readOfUnknown = InvokerRequests.readAccess(mvc, other.sessionJwt(), key);
		LoginRequests.assertProblem(readOfUnknown, HttpStatus.NOT_FOUND, "invoker-not-found");
		assertThat(readOfAnother.getResponse().getContentType()).as("the media type")
			.isEqualTo(readOfUnknown.getResponse().getContentType());
		assertThat(LoginRequests.bodyOf(readOfAnother)).as("the body").isEqualTo(LoginRequests.bodyOf(readOfUnknown));
	}

	@Test
	void readAccessGivesInvokerNotFoundWhenNoInvokerHasTheKey() {
		LoggedInUser user = LoginRequests.logInANewUser(mvc, tenantRunner, documents);

		MvcTestResult access = InvokerRequests.readAccess(mvc, user.sessionJwt(), unknownKey());

		LoginRequests.assertProblem(access, HttpStatus.NOT_FOUND, "invoker-not-found");
	}

	/** Uploads the example invoker file for the owner and gives the invoker key of the new invoker. */
	private String uploadAnInvoker(LoggedInUser owner) {
		return InvokerRequests.keysOf(InvokerRequests.upload(mvc, owner.sessionJwt(),
				InvokerRequests.xmlFile("desk.xml", InvokerFiles.example()))).get(0);
	}

	/** The username of the OpenCelium user as the database holds it now, read without the tenant limit. */
	private String usernameOf(LoggedInUser user) {
		UserDocument stored = mongo.findById(user.userId(), UserDocument.class);
		assertThat(stored).as("the stored user").isNotNull();
		return stored.username();
	}

	/** An invoker key of the form of core that no invoker has: a random value of 128 bits in base64url. */
	private static String unknownKey() {
		byte[] bytes = new byte[16];
		RANDOM.nextBytes(bytes);
		return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
	}

}
