package io.opencelium.core.invoker.edit;

import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import com.jayway.jsonpath.JsonPath;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpStatus;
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
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The owner deletes 1 invoker with {@code DELETE /api/invokers/{key}}, or a list of invokers with
 * {@code POST /api/invokers/delete} and the body {@code {"keys": [...]}} with 1 to {@value #MAX_KEYS} invoker keys. The
 * response has the status code 204. After the delete, the read of each deleted invoker gives the status code 404 and
 * the error {@code invoker-not-found}, the list of the owner does not have it, and the database keeps no document of
 * it. The other invokers of the owner stay. An invoker key that the body names 2 times counts 1 time.
 * <p>
 * An invoker key that no invoker has gives the status code 404 and the error {@code invoker-not-found}. For a list, the
 * field {@code keys} of the response names each unknown invoker key, and core deletes no invoker of the list. A body
 * of another form gets the status code 400 and the error {@code invalid-delete-request}. The delete by an OpenCelium
 * user without an access level on the invoker gives the same response as an invoker key that no invoker has, and core
 * deletes nothing.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class InvokerDeleteIntegrationTest {

	private static final String COLLECTION = "invokers";

	/** The largest number of invoker keys of 1 delete. */
	private static final int MAX_KEYS = 100;

	private static final SecureRandom RANDOM = new SecureRandom();

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, InvokerDeleteIntegrationTest.class, () -> dataDir);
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
	void deleteGivesNoContentAndTheInvokerIsGoneWhenTheOwnerDeletesOneInvoker() {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		List<String> keys = uploadThree(owner);

		MvcTestResult delete = InvokerRequests.delete(mvc, owner.sessionJwt(), keys.get(0));

		assertThat(delete).as("the delete").hasStatus(HttpStatus.NO_CONTENT);
		assertGone(owner, keys.get(0));
		assertKept(owner, keys.get(1));
		assertKept(owner, keys.get(2));
		assertThat(listedKeys(owner)).as("the list of the owner").containsExactlyInAnyOrder(keys.get(1), keys.get(2));
	}

	@Test
	void deleteListGivesNoContentAndEachInvokerOfTheListIsGoneWhenTheOwnerDeletesTwoOfThreeInvokers() {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		List<String> keys = uploadThree(owner);

		MvcTestResult delete = InvokerRequests.deleteList(mvc, owner.sessionJwt(), keys.get(2), keys.get(0));

		assertThat(delete).as("the delete").hasStatus(HttpStatus.NO_CONTENT);
		assertGone(owner, keys.get(0));
		assertGone(owner, keys.get(2));
		assertKept(owner, keys.get(1));
		assertThat(listedKeys(owner)).as("the list of the owner").containsExactly(keys.get(1));
	}

	@Test
	void deleteListGivesNoContentAndTheListOfTheOwnerIsEmptyWhenTheOwnerDeletesEachInvoker() {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		List<String> keys = uploadThree(owner);

		MvcTestResult delete = InvokerRequests.deleteList(mvc, owner.sessionJwt(), keys.toArray(String[]::new));

		assertThat(delete).as("the delete").hasStatus(HttpStatus.NO_CONTENT);
		keys.forEach(key -> assertGone(owner, key));
		assertThat(listedKeys(owner)).as("the list of the owner").isEmpty();
	}

	@Test
	void deleteListGivesNoContentAndTheInvokerIsGoneWhenTheBodyNamesTheInvokerKeyTwoTimes() {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		List<String> keys = uploadThree(owner);

		MvcTestResult delete = InvokerRequests.deleteList(mvc, owner.sessionJwt(), keys.get(1), keys.get(0),
				keys.get(1));

		assertThat(delete).as("the delete").hasStatus(HttpStatus.NO_CONTENT);
		assertGone(owner, keys.get(0));
		assertGone(owner, keys.get(1));
		assertKept(owner, keys.get(2));
	}

	@Test
	void deleteGivesInvokerNotFoundWhenNoInvokerHasTheKey() {
		LoggedInUser user = LoginRequests.logInANewUser(mvc, tenantRunner, documents);

		MvcTestResult delete = InvokerRequests.delete(mvc, user.sessionJwt(), unknownKey());

		LoginRequests.assertProblem(delete, HttpStatus.NOT_FOUND, "invoker-not-found");
	}

	@Test
	void deleteGivesInvokerNotFoundWhenTheOwnerDeletesAnInvokerThatIsGoneAlready() {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String key = uploadThree(owner).get(0);
		assertThat(InvokerRequests.delete(mvc, owner.sessionJwt(), key)).as("the first delete")
			.hasStatus(HttpStatus.NO_CONTENT);

		MvcTestResult secondDelete = InvokerRequests.delete(mvc, owner.sessionJwt(), key);

		LoginRequests.assertProblem(secondDelete, HttpStatus.NOT_FOUND, "invoker-not-found");
	}

	/** Core examines each invoker key of the body before the delete, so the known invokers of the list stay. */
	@Test
	void deleteListGivesInvokerNotFoundThatNamesTheUnknownKeyAndDeletesNothingWhenTheListHasAnUnknownKey() {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		List<String> keys = uploadThree(owner);
		String unknown = unknownKey();

		MvcTestResult delete = InvokerRequests.deleteList(mvc, owner.sessionJwt(), keys.get(1), unknown, keys.get(2));

		LoginRequests.assertProblem(delete, HttpStatus.NOT_FOUND, "invoker-not-found");
		assertThat(JsonPath.<List<String>>read(LoginRequests.bodyOf(delete), "$.keys")).as("the unknown keys")
			.containsExactly(unknown);
		keys.forEach(key -> assertKept(owner, key));
		assertThat(listedKeys(owner)).as("the list of the owner").containsExactlyInAnyOrderElementsOf(keys);
	}

	/** The largest number of invoker keys is a delete request, so core looks for the invoker of each key. */
	@Test
	void deleteListGivesInvokerNotFoundThatNamesEachKeyWhenTheBodyHas100UnknownKeys() {
		LoggedInUser user = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		List<String> keys = Stream.generate(InvokerDeleteIntegrationTest::unknownKey).limit(MAX_KEYS).toList();

		MvcTestResult delete = InvokerRequests.deleteList(mvc, user.sessionJwt(), keys.toArray(String[]::new));

		LoginRequests.assertProblem(delete, HttpStatus.NOT_FOUND, "invoker-not-found");
		assertThat(JsonPath.<List<String>>read(LoginRequests.bodyOf(delete), "$.keys")).as("the unknown keys")
			.containsExactlyInAnyOrderElementsOf(keys);
	}

	/** The body has a key of an invoker of the owner, so a refused body shows that core deleted nothing. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("invalidBodies")
	void deleteListGivesInvalidDeleteRequestAndDeletesNothingWhenTheBodyIsNotAListOfOneTo100Keys(String description,
			String bodyTemplate) {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String key = uploadThree(owner).get(0);

		MvcTestResult delete = InvokerRequests.deleteWithBody(mvc, owner.sessionJwt(), bodyTemplate.formatted(key));

		LoginRequests.assertProblem(delete, HttpStatus.BAD_REQUEST, "invalid-delete-request");
		assertKept(owner, key);
	}

	/** Each body holds {@code %1$s} or not; the test puts the invoker key of the owner in its place. */
	static Stream<Arguments> invalidBodies() {
		String tooManyKeys = Stream
			.concat(Stream.of("%1$s"), Stream.generate(InvokerDeleteIntegrationTest::unknownKey).limit(MAX_KEYS))
			.map(key -> "\"" + key + "\"")
			.collect(Collectors.joining(", ", "{\"keys\": [", "]}"));
		return Stream.of(arguments("an empty object", "{}"), arguments("no invoker key", "{\"keys\": []}"),
				arguments((MAX_KEYS + 1) + " invoker keys", tooManyKeys),
				arguments("the field key in place of keys", "{\"key\": \"%1$s\"}"),
				arguments("a text that is not JSON", "keys=%1$s"), arguments("an empty body", ""),
				arguments("a key that is a number", "{\"keys\": [\"%1$s\", 42]}"),
				arguments("the field keys and an unknown field", "{\"keys\": [\"%1$s\"], \"extra\": 1}"));
	}

	/**
	 * The test compares the delete of the invoker of another owner with a delete of the same invoker key after the
	 * invoker is gone, so that the 2 responses can be equal in each byte.
	 */
	@Test
	void deleteGivesTheResponseOfAnUnknownKeyAndDeletesNothingWhenTheInvokerBelongsToAnotherOwner() {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		LoggedInUser other = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String key = uploadThree(owner).get(0);

		MvcTestResult deleteOfAnother = InvokerRequests.delete(mvc, other.sessionJwt(), key);

		LoginRequests.assertProblem(deleteOfAnother, HttpStatus.NOT_FOUND, "invoker-not-found");
		assertKept(owner, key);
		removeDirectly(key);
		MvcTestResult deleteOfUnknown = InvokerRequests.delete(mvc, other.sessionJwt(), key);
		LoginRequests.assertProblem(deleteOfUnknown, HttpStatus.NOT_FOUND, "invoker-not-found");
		assertThat(deleteOfAnother.getResponse().getContentType()).as("the media type")
			.isEqualTo(deleteOfUnknown.getResponse().getContentType());
		assertThat(LoginRequests.bodyOf(deleteOfAnother)).as("the body")
			.isEqualTo(LoginRequests.bodyOf(deleteOfUnknown));
	}

	/**
	 * The other OpenCelium user names an own invoker and an invoker of the owner. Core deletes neither of them. The
	 * test compares the response with a delete of the same keys after the invoker of the owner is gone.
	 */
	@Test
	void deleteListGivesTheResponseOfAnUnknownKeyAndDeletesNothingWhenOneKeyBelongsToTheInvokerOfAnotherOwner() {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		LoggedInUser other = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String keyOfTheOwner = uploadThree(owner).get(0);
		String keyOfTheOther = InvokerRequests.keysOf(InvokerRequests.upload(mvc, other.sessionJwt(),
				InvokerRequests.xmlFile("tracker.xml", InvokerFiles.paginationExample()))).get(0);

		MvcTestResult deleteWithAnother = InvokerRequests.deleteList(mvc, other.sessionJwt(), keyOfTheOther,
				keyOfTheOwner);

		LoginRequests.assertProblem(deleteWithAnother, HttpStatus.NOT_FOUND, "invoker-not-found");
		assertThat(JsonPath.<List<String>>read(LoginRequests.bodyOf(deleteWithAnother), "$.keys"))
			.as("the unknown keys").containsExactly(keyOfTheOwner);
		assertKept(owner, keyOfTheOwner);
		assertKept(other, keyOfTheOther);
		removeDirectly(keyOfTheOwner);
		MvcTestResult deleteWithUnknown = InvokerRequests.deleteList(mvc, other.sessionJwt(), keyOfTheOther,
				keyOfTheOwner);
		LoginRequests.assertProblem(deleteWithUnknown, HttpStatus.NOT_FOUND, "invoker-not-found");
		assertThat(deleteWithAnother.getResponse().getContentType()).as("the media type")
			.isEqualTo(deleteWithUnknown.getResponse().getContentType());
		assertThat(LoginRequests.bodyOf(deleteWithAnother)).as("the body")
			.isEqualTo(LoginRequests.bodyOf(deleteWithUnknown));
	}

	/** Uploads 3 different invoker files for the owner and gives their invoker keys in the order of the files. */
	private List<String> uploadThree(LoggedInUser owner) {
		List<String> keys = InvokerRequests.keysOf(InvokerRequests.upload(mvc, owner.sessionJwt(),
				InvokerRequests.xmlFile("desk.xml", InvokerFiles.example()),
				InvokerRequests.xmlFile("token-desk.xml", InvokerFiles.authenticationExample()),
				InvokerRequests.xmlFile("tracker.xml", InvokerFiles.paginationExample())));
		assertThat(keys).as("the invoker keys of the upload").hasSize(3).doesNotHaveDuplicates();
		return keys;
	}

	/** The read gives 404, and the database keeps no document with the invoker key. */
	private void assertGone(LoggedInUser owner, String key) {
		LoginRequests.assertProblem(InvokerRequests.read(mvc, owner.sessionJwt(), key), HttpStatus.NOT_FOUND,
				"invoker-not-found");
		assertThat(mongo.getCollection(COLLECTION).countDocuments(new Document("_id", key)))
			.as("the stored documents of the deleted invoker").isZero();
	}

	private void assertKept(LoggedInUser owner, String key) {
		assertThat(InvokerRequests.read(mvc, owner.sessionJwt(), key)).as("the read of a kept invoker")
			.hasStatusOk();
	}

	private List<String> listedKeys(LoggedInUser owner) {
		MvcTestResult list = InvokerRequests.list(mvc, owner.sessionJwt());
		assertThat(list).as("the list").hasStatusOk();
		return JsonPath.read(LoginRequests.bodyOf(list), "$[*].key");
	}

	/** Removes the invoker in the database, without the endpoints, so that its key becomes an unknown key. */
	private void removeDirectly(String key) {
		long removed = mongo.getCollection(COLLECTION).deleteOne(new Document("_id", key)).getDeletedCount();
		assertThat(removed).as("the removed invoker").isEqualTo(1L);
	}

	/** An invoker key of the form of core that no invoker has: a random value of 128 bits in base64url. */
	private static String unknownKey() {
		byte[] bytes = new byte[16];
		RANDOM.nextBytes(bytes);
		return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
	}

}
