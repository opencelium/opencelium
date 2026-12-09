package io.opencelium.core.invoker.store;

import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.List;

import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.skyscreamer.jsonassert.JSONAssert;
import org.skyscreamer.jsonassert.JSONCompareMode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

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
 * The owner of an invoker reads it with {@code GET /api/invokers/{key}}, and the response is the JSON form of its file:
 * the JSON form that the check gives for the same file, with each digit of a default value and nothing more. An invoker
 * key that no invoker has gives the status code 404 and the error {@code invoker-not-found}. An invoker of another
 * owner gives the same response as an invoker key that no invoker has, so that the response does not show that the
 * invoker exists.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class InvokerReadIntegrationTest {

	private static final String COLLECTION = "invokers";

	/** The default value of the field {@code priority} of the example file. */
	private static final String PRIORITY_FIELD = "<field name=\"priority\" type=\"integer\">3</field>";

	/** Reads each number as a decimal, so that the test sees each digit of the JSON text. */
	private static final JsonMapper EXACT = JsonMapper.builder()
		.enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
		.build();

	private static final SecureRandom RANDOM = new SecureRandom();

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, InvokerReadIntegrationTest.class, () -> dataDir);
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
	void readGivesTheJsonFormOfTheFileWhenTheOwnerReadsEachInvokerOfAnUpload() throws Exception {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		List<String> keys = InvokerRequests.keysOf(InvokerRequests.upload(mvc, owner.sessionJwt(),
				InvokerRequests.xmlFile("desk.xml", InvokerFiles.example()),
				InvokerRequests.xmlFile("every-part.xml", InvokerFiles.eachPart("")),
				InvokerRequests.xmlFile("token-desk.xml", InvokerFiles.authenticationExample()),
				InvokerRequests.xmlFile("tracker.xml", InvokerFiles.paginationExample())));
		List<String> jsonForms = List.of(InvokerFiles.exampleJsonForm(), InvokerFiles.eachPartJsonForm(""),
				InvokerFiles.authenticationExampleJsonForm(), InvokerFiles.paginationExampleJsonForm());
		assertThat(keys).as("the invoker keys").hasSameSizeAs(jsonForms);

		for (int i = 0; i < keys.size(); i++) {
			MvcTestResult read = InvokerRequests.read(mvc, owner.sessionJwt(), keys.get(i));

			assertThat(read).as("the read of the file %d", i + 1).hasStatusOk();
			JSONAssert.assertEquals("the JSON form of the file " + (i + 1), jsonForms.get(i),
					LoginRequests.bodyOf(read), JSONCompareMode.STRICT);
		}
	}

	@Test
	void readGivesTheJsonFormOfTheCheckWithEachDigitWhenADefaultValueHas1000Digits() {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String file = InvokerFiles.example().replace(PRIORITY_FIELD,
				"<field name=\"priority\" type=\"integer\">" + "1234567890".repeat(100) + "</field>");
		assertThat(file).as("the file with a default value of 1,000 digits").isNotEqualTo(InvokerFiles.example());
		MvcTestResult check = InvokerRequests.check(mvc, owner.sessionJwt(), file);
		assertThat(check).as("the check of the file").hasStatusOk();
		List<String> keys = InvokerRequests.keysOf(
				InvokerRequests.upload(mvc, owner.sessionJwt(), InvokerRequests.xmlFile("desk.xml", file)));

		MvcTestResult read = InvokerRequests.read(mvc, owner.sessionJwt(), keys.get(0));

		assertThat(read).hasStatusOk();
		JsonNode checked = EXACT.readTree(LoginRequests.bodyOf(check)).get("invoker");
		assertThat(EXACT.readTree(LoginRequests.bodyOf(read))).as("the JSON form of the read").isEqualTo(checked);
	}

	@Test
	void readGivesInvokerNotFoundWhenNoInvokerHasTheKey() {
		LoggedInUser user = LoginRequests.logInANewUser(mvc, tenantRunner, documents);

		MvcTestResult read = InvokerRequests.read(mvc, user.sessionJwt(), unknownKey());

		LoginRequests.assertProblem(read, HttpStatus.NOT_FOUND, "invoker-not-found");
	}

	/**
	 * The test compares the read of the invoker of another owner with a read of the same invoker key after the
	 * invoker is gone, so that the 2 responses can be equal in each byte.
	 */
	@Test
	void readGivesTheResponseOfAnUnknownKeyWhenTheInvokerBelongsToAnotherOwner() {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		LoggedInUser other = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String key = InvokerRequests.keysOf(InvokerRequests.upload(mvc, owner.sessionJwt(),
				InvokerRequests.xmlFile("desk.xml", InvokerFiles.example()))).get(0);
		assertThat(InvokerRequests.read(mvc, owner.sessionJwt(), key)).as("the read of the owner").hasStatusOk();

		MvcTestResult readOfAnother = InvokerRequests.read(mvc, other.sessionJwt(), key);

		long removed = mongo.getCollection(COLLECTION).deleteOne(new Document("_id", key)).getDeletedCount();
		assertThat(removed).as("the removed invoker").isEqualTo(1L);
		MvcTestResult readOfUnknown = InvokerRequests.read(mvc, other.sessionJwt(), key);
		LoginRequests.assertProblem(readOfUnknown, HttpStatus.NOT_FOUND, "invoker-not-found");
		assertThat(readOfAnother).hasStatus(HttpStatus.NOT_FOUND);
		assertThat(readOfAnother.getResponse().getContentType()).as("the media type")
			.isEqualTo(readOfUnknown.getResponse().getContentType());
		assertThat(LoginRequests.bodyOf(readOfAnother)).as("the body").isEqualTo(LoginRequests.bodyOf(readOfUnknown));
	}

	/** An invoker key of the form of core that no invoker has: a random value of 128 bits in base64url. */
	private static String unknownKey() {
		byte[] bytes = new byte[16];
		RANDOM.nextBytes(bytes);
		return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
	}

}
