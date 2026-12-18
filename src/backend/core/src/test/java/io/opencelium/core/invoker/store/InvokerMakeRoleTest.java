package io.opencelium.core.invoker.store;

import java.nio.file.Path;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import org.bson.Document;
import org.json.JSONException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.core.authz.Roles;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.InvokerChanges;
import io.opencelium.core.testsupport.InvokerRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.fixture.InvokerFiles;
import io.opencelium.core.testsupport.fixture.UserFixture;
import io.opencelium.core.user.store.UserDocument;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.data.mongodb.core.query.Criteria.where;

/**
 * The rule "member" protects the make of an invoker on {@code POST /api/invokers}: the upload of invoker files, also
 * with the query parameter {@code replace=true}, and the make from the JSON form. An OpenCelium user without a role
 * gets the status code 403 with the error {@code access-denied}, and core keeps no new invoker and changes no stored
 * invoker. An OpenCelium user with the role {@code MEMBER} or the role {@code ADMIN} makes the invoker. The rule
 * applies only to the make: an OpenCelium user without a role still lists, reads and downloads an invoker that an ACL
 * entry gives to it.
 * <p>
 * Each case logs in its own new OpenCelium users, so that the invokers of 2 cases stay apart. An OpenCelium user loses
 * its roles through a change of its user document, and its next login gives a session JWT without a role.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class InvokerMakeRoleTest {

	private static final String INVOKERS = "invokers";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, InvokerMakeRoleTest.class, () -> dataDir);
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
	void uploadGivesAccessDeniedAndKeepsNoInvokerWhenTheUserHasNoRole() {
		LoggedInUser user = LoginRequests.logInANewUserWithRoles(mvc, tenantRunner, documents);

		MvcTestResult upload = InvokerRequests.upload(mvc, user.sessionJwt(),
				InvokerRequests.xmlFile("desk.xml", InvokerFiles.example()));

		LoginRequests.assertProblem(upload, HttpStatus.FORBIDDEN, "access-denied");
		assertThat(invokersOf(user)).as("the invokers of the user").isZero();
	}

	@Test
	void makeGivesAccessDeniedAndKeepsNoInvokerWhenTheUserHasNoRole() {
		LoggedInUser user = LoginRequests.logInANewUserWithRoles(mvc, tenantRunner, documents);

		MvcTestResult make = InvokerRequests.make(mvc, user.sessionJwt(), InvokerFiles.exampleJsonForm());

		LoginRequests.assertProblem(make, HttpStatus.FORBIDDEN, "access-denied");
		assertThat(invokersOf(user)).as("the invokers of the user").isZero();
	}

	/**
	 * The owner made the invoker with the role {@code MEMBER}, and then lost the role. An upload with replace is a make,
	 * so the owner changes the invoker only through the change endpoints.
	 */
	@Test
	void uploadWithReplaceGivesAccessDeniedAndKeepsTheInvokerWhenTheOwnerHasNoRole() throws JSONException {
		String username = newUsername();
		String password = "Pw-" + UUID.randomUUID();
		UserDocument stored = UserFixture.aUser(username, password).withRoles(Roles.MEMBER)
			.storeIn(tenantRunner, documents);
		String key = InvokerChanges.uploadExample(mvc, logIn(stored.id(), username, password));
		mongo.updateFirst(new Query(where("_id").is(stored.id())), new Update().set("roles", List.of()),
				UserDocument.class);
		LoggedInUser owner = logIn(stored.id(), username, password);
		InvokerChanges.Read before = InvokerChanges.read(mvc, owner, key);

		MvcTestResult replace = InvokerRequests.uploadWithReplace(mvc, owner.sessionJwt(),
				InvokerRequests.xmlFile("desk-v2.xml", InvokerFiles.example()));

		LoginRequests.assertProblem(replace, HttpStatus.FORBIDDEN, "access-denied");
		InvokerChanges.assertUnchanged(mvc, owner, key, before);
		assertThat(invokersOf(owner)).as("the invokers of the owner").isOne();
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { Roles.MEMBER, Roles.ADMIN })
	void uploadKeepsTheInvokerWhenTheUserHasTheRole(String role) {
		LoggedInUser user = LoginRequests.logInANewUserWithRoles(mvc, tenantRunner, documents, role);

		MvcTestResult upload = InvokerRequests.upload(mvc, user.sessionJwt(),
				InvokerRequests.xmlFile("desk.xml", InvokerFiles.example()));

		assertThat(InvokerRequests.keysOf(upload)).as("the invoker keys of the upload").hasSize(1);
		assertThat(invokersOf(user)).as("the invokers of the user").isOne();
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { Roles.MEMBER, Roles.ADMIN })
	void makeGivesCreatedAndKeepsTheInvokerWhenTheUserHasTheRole(String role) {
		LoggedInUser user = LoginRequests.logInANewUserWithRoles(mvc, tenantRunner, documents, role);

		MvcTestResult make = InvokerRequests.make(mvc, user.sessionJwt(), InvokerFiles.exampleJsonForm());

		assertThat(make).as("the make").hasStatus(HttpStatus.CREATED);
		assertThat(invokersOf(user)).as("the invokers of the user").isOne();
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { Roles.MEMBER, Roles.ADMIN })
	void uploadWithReplaceReplacesTheInvokerWhenTheOwnerHasTheRole(String role) {
		LoggedInUser owner = LoginRequests.logInANewUserWithRoles(mvc, tenantRunner, documents, role);
		String key = InvokerChanges.uploadExample(mvc, owner);

		MvcTestResult replace = InvokerRequests.uploadWithReplace(mvc, owner.sessionJwt(),
				InvokerRequests.xmlFile("desk-v2.xml", InvokerFiles.example()));

		assertThat(InvokerRequests.keysOf(replace)).as("the invoker keys of the replace").containsExactly(key);
		assertThat(InvokerChanges.read(mvc, owner, key).etag()).as("the header ETag after the replace")
			.isEqualTo("\"2\"");
	}

	@Test
	void listReadAndDownloadGiveTheSharedInvokerWhenTheUserHasNoRole() {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String key = InvokerChanges.uploadExample(mvc, owner);
		assertThat(InvokerRequests.share(mvc, owner.sessionJwt(), key, InvokerRequests.shareWithEveryoneBody("view")))
			.as("the share of the invoker with each OpenCelium user").hasStatusOk();
		LoggedInUser user = LoginRequests.logInANewUserWithRoles(mvc, tenantRunner, documents);

		MvcTestResult list = InvokerRequests.list(mvc, user.sessionJwt());
		MvcTestResult read = InvokerRequests.read(mvc, user.sessionJwt(), key);
		MvcTestResult download = InvokerRequests.download(mvc, user.sessionJwt(), key);

		assertThat(InvokerRequests.listedAccessOf(list)).as("the list of the user without a role").containsKey(key);
		assertThat(read).as("the read of the user without a role").hasStatusOk();
		assertThat(download).as("the download of the user without a role").hasStatusOk();
	}

	/** A login of the stored OpenCelium user with the local login, which must succeed. */
	private LoggedInUser logIn(String userId, String username, String password) {
		MvcTestResult login = LoginRequests.logIn(mvc, username, password);
		assertThat(login).as("the login of the user %s", username).hasStatusOk();
		return new LoggedInUser(userId, LoginRequests.sessionJwtOf(login));
	}

	private long invokersOf(LoggedInUser user) {
		return mongo.getCollection(INVOKERS).countDocuments(new Document("owner", user.userId()));
	}

	private static String newUsername() {
		return "user" + HexFormat.of().toHexDigits(ThreadLocalRandom.current().nextLong());
	}

}
