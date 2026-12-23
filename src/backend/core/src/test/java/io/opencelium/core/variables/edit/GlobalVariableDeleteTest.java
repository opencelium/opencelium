package io.opencelium.core.variables.edit;

import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.List;
import java.util.Set;

import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.secrets.keys.TokenSignature;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.GlobalVariableRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.fixture.SessionJwtFixture;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The owner or the tenant admin deletes 1 global variable with {@code DELETE /api/global-variables/{key}}. The response
 * has the status code 204 and no body. After the delete, a read gives the status code 404, the database keeps no
 * document of the global variable, and its name is not in use. The other global variables stay as they are. A delete
 * does not use the header {@code If-Match}. A session JWT is sufficient, also without a role.
 * <p>
 * Each other OpenCelium user gets the status code 404, the same response as for a key that no global variable has. A
 * global variable of another tenant also gets 404, also for its owner and for the tenant admin. Core deletes nothing
 * then. The default admin of the setup is the tenant admin; the other OpenCelium users of the tests have the role
 * {@code MEMBER}.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class GlobalVariableDeleteTest {

	private static final String NOT_FOUND = "global-variable-not-found";

	private static final SecureRandom RANDOM = new SecureRandom();

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, GlobalVariableDeleteTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	@Autowired
	TokenSignature signature;

	@Test
	void deleteGivesNoContentAndOnlyThatVariableIsGoneWhenTheOwnerDeletesOneOfTwoVariables() {
		LoggedInUser owner = logInAMember();
		String deleted = make(owner, GlobalVariableRequests.aName());
		String kept = make(owner, GlobalVariableRequests.aName());
		Document keptBefore = storedVariable(kept);

		MvcTestResult delete = GlobalVariableRequests.delete(mvc, owner.sessionJwt(), deleted);

		assertThat(delete).as("the delete").hasStatus(HttpStatus.NO_CONTENT);
		assertThat(delete).bodyText().as("the body of the delete").isEmpty();
		assertGone(owner.sessionJwt(), deleted);
		assertThat(storedVariable(kept)).as("the other global variable").isEqualTo(keptBefore);
	}

	@Test
	void deleteGivesNoContentAndTheVariableIsGoneWhenTheTenantAdminDeletesAVariableOfAnotherOwner() {
		LoggedInUser owner = logInAMember();
		String key = make(owner, GlobalVariableRequests.aName());

		MvcTestResult delete = GlobalVariableRequests.delete(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), key);

		assertThat(delete).as("the delete of the tenant admin").hasStatus(HttpStatus.NO_CONTENT);
		assertGone(owner.sessionJwt(), key);
	}

	/** The delete is the only way to remove such a global variable, so it must not read the ACL entries as the model. */
	@Test
	void deleteGivesNoContentAndTheVariableIsGoneWhenAStoredAclEntryIsUnreadable() {
		LoggedInUser owner = logInAMember();
		String key = make(owner, GlobalVariableRequests.aName());
		mongo.getCollection(GlobalVariableRequests.COLLECTION)
			.updateOne(new Document("_id", key), new Document("$set",
					new Document("acl", List.of(new Document("kind", "damaged").append("level", "view")))));

		MvcTestResult delete = GlobalVariableRequests.delete(mvc, owner.sessionJwt(), key);

		assertThat(delete).as("the delete").hasStatus(HttpStatus.NO_CONTENT);
		assertGone(owner.sessionJwt(), key);
	}

	/** A new global variable has the revision number 1, so a change with this {@code If-Match} is refused. */
	@Test
	void deleteGivesNoContentAndTheVariableIsGoneWhenIfMatchHasAnotherRevisionNumber() {
		LoggedInUser owner = logInAMember();
		String key = make(owner, GlobalVariableRequests.aName());

		MvcTestResult delete = mvc.delete()
			.uri(GlobalVariableRequests.PATH + "/{key}", key)
			.header(HttpHeaders.AUTHORIZATION, "Bearer " + owner.sessionJwt())
			.header(HttpHeaders.IF_MATCH, "\"7\"")
			.exchange();

		assertThat(delete).as("the delete with If-Match").hasStatus(HttpStatus.NO_CONTENT);
		assertGone(owner.sessionJwt(), key);
	}

	/** The name is unique in the tenant, so the other OpenCelium user can use it only after the delete. */
	@Test
	void deleteMakesTheNameAvailableWhenAnotherUserMakesAVariableWithTheNameAfterIt() {
		LoggedInUser owner = logInAMember();
		LoggedInUser other = logInAMember();
		String name = GlobalVariableRequests.aName();
		String deleted = make(owner, name);

		MvcTestResult delete = GlobalVariableRequests.delete(mvc, owner.sessionJwt(), deleted);

		assertThat(delete).as("the delete").hasStatus(HttpStatus.NO_CONTENT);
		assertThat(make(other, name)).as("the key of the new global variable").isNotEqualTo(deleted);
	}

	/**
	 * The test compares the delete of the global variable of another owner with a delete of the same key after the
	 * global variable is gone, so that the 2 responses can be equal in each byte.
	 */
	@Test
	void deleteGivesTheResponseOfAnUnknownKeyAndDeletesNothingWhenTheVariableBelongsToAnotherUser() {
		LoggedInUser owner = logInAMember();
		LoggedInUser other = logInAMember();
		String key = make(owner, GlobalVariableRequests.aName());
		Document before = storedVariable(key);

		MvcTestResult deleteOfAnother = GlobalVariableRequests.delete(mvc, other.sessionJwt(), key);

		LoginRequests.assertProblem(deleteOfAnother, HttpStatus.NOT_FOUND, NOT_FOUND);
		assertThat(storedVariable(key)).as("the global variable after the refused delete").isEqualTo(before);
		long removed = mongo.getCollection(GlobalVariableRequests.COLLECTION).deleteOne(new Document("_id", key))
			.getDeletedCount();
		assertThat(removed).as("the removed global variables").isEqualTo(1);
		MvcTestResult deleteOfUnknown = GlobalVariableRequests.delete(mvc, other.sessionJwt(), key);
		LoginRequests.assertProblem(deleteOfUnknown, HttpStatus.NOT_FOUND, NOT_FOUND);
		assertThat(LoginRequests.bodyOf(deleteOfAnother)).as("the body")
			.isEqualTo(LoginRequests.bodyOf(deleteOfUnknown));
	}

	@Test
	void deleteGivesNotFoundWhenNoVariableHasTheKey() {
		LoggedInUser sender = logInAMember();
		String sessionJwtOfTheAdmin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);

		for (String sessionJwt : List.of(sender.sessionJwt(), sessionJwtOfTheAdmin)) {
			LoginRequests.assertProblem(GlobalVariableRequests.delete(mvc, sessionJwt, unknownKey()),
					HttpStatus.NOT_FOUND, NOT_FOUND);
		}
	}

	/** The test moves the global variable to another tenant, because the self-host mode has only 1 tenant. */
	@Test
	void deleteGivesNotFoundToTheOwnerAndToTheTenantAdminAndDeletesNothingWhenTheVariableIsInAnotherTenant() {
		LoggedInUser owner = logInAMember();
		String key = make(owner, GlobalVariableRequests.aName());
		long moved = mongo.getCollection(GlobalVariableRequests.COLLECTION)
			.updateOne(new Document("_id", key), new Document("$set", new Document("tenantId", "another-tenant")))
			.getModifiedCount();
		assertThat(moved).as("the global variables that moved to another tenant").isEqualTo(1);
		Document before = storedVariable(key);

		for (String sessionJwt : List.of(owner.sessionJwt(), LoginRequests.sessionJwtOfTheDefaultAdmin(mvc))) {
			LoginRequests.assertProblem(GlobalVariableRequests.delete(mvc, sessionJwt, key), HttpStatus.NOT_FOUND,
					NOT_FOUND);
		}

		assertThat(storedVariable(key)).as("the global variable of the other tenant").isEqualTo(before);
	}

	/** The owner had the role {@code MEMBER} at the make, and its later session JWT has no role. */
	@Test
	void deleteNeedsASessionJwtAndNoRoleWhenTheOwnerDeletes() {
		LoggedInUser owner = logInAMember();
		String key = make(owner, GlobalVariableRequests.aName());
		Document before = storedVariable(key);
		String withoutARole = SessionJwtFixture.sessionJwt(signature, TenantId.SELF_HOST, owner.userId(), Set.of());

		MvcTestResult withoutASession = mvc.delete().uri(GlobalVariableRequests.PATH + "/{key}", key).exchange();

		assertThat(withoutASession).as("the delete without a session JWT").hasStatus(HttpStatus.UNAUTHORIZED);
		assertThat(storedVariable(key)).as("the global variable after the refused delete").isEqualTo(before);
		assertThat(GlobalVariableRequests.delete(mvc, withoutARole, key)).as("the delete without a role")
			.hasStatus(HttpStatus.NO_CONTENT);
		assertGone(owner.sessionJwt(), key);
	}

	/** The read of the global variable gives 404, and the database keeps no document of it. */
	private void assertGone(String sessionJwt, String key) {
		LoginRequests.assertProblem(GlobalVariableRequests.read(mvc, sessionJwt, key), HttpStatus.NOT_FOUND, NOT_FOUND);
		assertThat(findStored(key)).as("the stored global variable %s", key).isNull();
	}

	private LoggedInUser logInAMember() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	/** Makes a global variable with the name and the value 5, and gives its key. */
	private String make(LoggedInUser owner, String name) {
		return GlobalVariableRequests.keyOf(GlobalVariableRequests.make(mvc, owner.sessionJwt(),
				GlobalVariableRequests.body(name, "5").toString()));
	}

	/** The document of the global variable, which must exist. */
	private Document storedVariable(String key) {
		Document stored = findStored(key);
		assertThat(stored).as("the stored global variable %s", key).isNotNull();
		return stored;
	}

	/** The document of the global variable, or {@code null}: the key is the document ID. */
	private Document findStored(String key) {
		return mongo.getCollection(GlobalVariableRequests.COLLECTION).find(new Document("_id", key)).first();
	}

	/** A key that no global variable has: a random value of 128 bits in base64url. */
	private static String unknownKey() {
		byte[] bytes = new byte[16];
		RANDOM.nextBytes(bytes);
		return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
	}

}
