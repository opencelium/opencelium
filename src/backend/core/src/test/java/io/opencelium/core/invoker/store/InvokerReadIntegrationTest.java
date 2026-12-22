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
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.IconRequests;
import io.opencelium.core.testsupport.InvokerChanges;
import io.opencelium.core.testsupport.InvokerRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.fixture.ImageFiles;
import io.opencelium.core.testsupport.fixture.InvokerFiles;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.util.Throwables.getStackTrace;

/**
 * The owner of an invoker reads it with {@code GET /api/invokers/{key}}, and the response is the JSON form of its file
 * and the field {@code icon}: the JSON form that the check gives for the same file, with each digit of a default value,
 * the field {@code icon} and nothing more. The field {@code icon} is {@code null} for an invoker without an icon. After
 * the set of an icon with {@code PUT /api/icons/invokers/{key}} it is the fingerprint of the response of the set, and
 * the read keeps the revision number in the header {@code ETag}. After the removal of the icon it is {@code null}
 * again. An invoker key that no invoker has gives the status code 404 and the error {@code invoker-not-found}. An
 * invoker of another owner gives the same response as an invoker key that no invoker has, so that the response does not
 * show that the invoker exists. A stored invoker with parts of the wrong type stops the read with an error that holds no
 * stored value, because the servlet container writes the error with each cause to the log.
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
	void readGivesTheJsonFormOfTheFileAndANullIconWhenTheOwnerReadsEachInvokerOfAnUpload() throws Exception {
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
			JSONAssert.assertEquals("the JSON form of the file " + (i + 1),
					InvokerChanges.withIcon(jsonForms.get(i), null), LoginRequests.bodyOf(read),
					JSONCompareMode.STRICT);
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
		ObjectNode checked = (ObjectNode) EXACT.readTree(LoginRequests.bodyOf(check)).get("invoker");
		checked.putNull(InvokerChanges.ICON_FIELD);
		assertThat(EXACT.readTree(LoginRequests.bodyOf(read))).as("the JSON form of the read and a null icon")
			.isEqualTo(checked);
	}

	/** The read before the set gives the revision number that the read after the set must keep. */
	@Test
	void readGivesTheFingerprintInIconAndKeepsTheEtagWhenTheOwnerSetsAnIcon() throws Exception {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String key = uploadExample(owner);
		MvcTestResult before = InvokerRequests.read(mvc, owner.sessionJwt(), key);
		assertThat(before).as("the read before the set").hasStatusOk();
		String fingerprint = IconRequests.setInvokerIcon(mvc, owner.sessionJwt(), key, ImageFiles.png(200, 100));

		MvcTestResult read = InvokerRequests.read(mvc, owner.sessionJwt(), key);

		assertThat(read).as("the read after the set").hasStatusOk();
		assertThat(read).headers().hasValue(HttpHeaders.ETAG, before.getResponse().getHeader(HttpHeaders.ETAG));
		JSONAssert.assertEquals("the JSON form and the icon",
				InvokerChanges.withIcon(InvokerFiles.exampleJsonForm(), fingerprint), LoginRequests.bodyOf(read),
				JSONCompareMode.STRICT);
	}

	@Test
	void readGivesNullInIconWhenTheOwnerRemovesTheIcon() throws Exception {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String key = uploadExample(owner);
		IconRequests.setInvokerIcon(mvc, owner.sessionJwt(), key, ImageFiles.png(200, 100));
		assertThat(IconRequests.delete(mvc, owner.sessionJwt(), IconRequests.INVOKERS, key))
			.as("the removal of the icon").hasStatus(HttpStatus.NO_CONTENT);

		MvcTestResult read = InvokerRequests.read(mvc, owner.sessionJwt(), key);

		assertThat(read).as("the read after the removal").hasStatusOk();
		JSONAssert.assertEquals("the JSON form and a null icon",
				InvokerChanges.withIcon(InvokerFiles.exampleJsonForm(), null), LoginRequests.bodyOf(read),
				JSONCompareMode.STRICT);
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

	/** A text takes the place of the parts of the stored invoker. */
	@Test
	void readStopsWithoutAStoredValueInTheErrorWhenTheStoredInvokerIsDamaged() {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String key = uploadExample(owner);
		String marker = "InvokerDamageMarker8Wv";
		long changed = mongo.getCollection(COLLECTION)
			.updateOne(new Document(InvokerDocument.ID, key),
					new Document("$set", new Document(InvokerDocument.INVOKER, marker)))
			.getModifiedCount();
		assertThat(changed).as("the damaged invoker").isEqualTo(1L);

		MvcTestResult read = InvokerRequests.read(mvc, owner.sessionJwt(), key);

		assertThat(read).hasFailed();
		assertThat(getStackTrace(read.getUnresolvedException())).as("the error with each cause")
			.contains("InvokerDocument")
			.doesNotContain(marker);
	}

	/** Uploads the example file for the owner and gives its invoker key. */
	private String uploadExample(LoggedInUser owner) {
		return InvokerRequests.keysOf(InvokerRequests.upload(mvc, owner.sessionJwt(),
				InvokerRequests.xmlFile("desk.xml", InvokerFiles.example()))).get(0);
	}

	/** An invoker key of the form of core that no invoker has: a random value of 128 bits in base64url. */
	private static String unknownKey() {
		byte[] bytes = new byte[16];
		RANDOM.nextBytes(bytes);
		return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
	}

}
