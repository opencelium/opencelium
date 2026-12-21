package io.opencelium.core.invoker.store;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.jayway.jsonpath.JsonPath;
import org.bson.Document;
import org.json.JSONException;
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
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.authz.Roles;
import io.opencelium.core.authz.StoredAclForm;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.IconRequests;
import io.opencelium.core.testsupport.InvokerChanges;
import io.opencelium.core.testsupport.InvokerRequests;
import io.opencelium.core.testsupport.InvokerRequests.ListedAccess;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.UserRequests;
import io.opencelium.core.testsupport.fixture.ImageFiles;
import io.opencelium.core.testsupport.fixture.InvokerFiles;
import io.opencelium.core.user.store.UserDocument;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The delete of an OpenCelium user with {@code DELETE /api/users/{id}} gives each invoker of that OpenCelium user to
 * the new owner: the OpenCelium user of the query parameter {@code newOwner}, or the sender of the delete without it.
 * The new owner lists each moved invoker with its own username as the owner and the access level {@code admin}, and
 * reads it with the content, the icon and the ACL entries that it had. The move removes an ACL entry for the new owner,
 * because the owner has {@code admin} without it.
 * <p>
 * When the new owner has an invoker with the name of a moved invoker already, also in another case, the moved invoker
 * gets the name with {@code _} and the lowest free number, in the list and in the read, and its revision number goes
 * up by 1. A moved invoker that keeps its name keeps its revision number. The invoker of the new owner keeps its name
 * and its revision number.
 * <p>
 * After the delete no invoker of the tenant holds an ACL entry for the deleted OpenCelium user, also an invoker of
 * another owner. The ACL entry for each OpenCelium user and the ACL entry of another OpenCelium user stay. The read of
 * the ACL entries shows no entry of an OpenCelium user that the tenant does not hold, so the test reads the stored
 * entries with the plain template to find an entry for the deleted OpenCelium user.
 * <p>
 * Each case stores and logs in its own OpenCelium users: a tenant admin as the sender, the OpenCelium user that the
 * admin deletes, the new owner and the other owners. Other cases share invokers with each OpenCelium user, so a list
 * can hold more items than those of its case.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class InvokerMoveIntegrationTest {

	private static final String COLLECTION = "invokers";

	/** The invoker name of the moved invokers of the name cases. */
	private static final String GITHUB = "GitHub";

	private static final String VIEW = "view";

	private static final String EDIT = "edit";

	private static final String DELETE = "delete";

	private static final String ADMIN = "admin";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, InvokerMoveIntegrationTest.class, () -> dataDir);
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
	void deleteGivesEachInvokerOfTheUserToTheNewOwnerWhenAnAdminDeletesTheUserWithANewOwner() {
		LoggedInUser admin = logInANewAdmin();
		LoggedInUser ben = logInANewUser();
		LoggedInUser carl = logInANewUser();
		String desk = InvokerChanges.uploadExample(mvc, ben);
		String tracker = InvokerChanges.upload(mvc, ben, "tracker.xml", InvokerFiles.paginationExample());

		assertDeleted(UserRequests.delete(mvc, admin.sessionJwt(), ben.userId(), carl.userId()));

		ListedAccess ownedByCarl = new ListedAccess(usernameOf(carl), ADMIN);
		assertThat(InvokerRequests.listedAccessOf(InvokerRequests.list(mvc, carl.sessionJwt())))
			.as("the owner and the access level of the moved invokers in the list of the new owner")
			.containsEntry(desk, ownedByCarl)
			.containsEntry(tracker, ownedByCarl);
		assertThat(InvokerRequests.read(mvc, carl.sessionJwt(), tracker))
			.as("the read of a moved invoker by the new owner")
			.hasStatusOk();
	}

	@Test
	void deleteGivesEachInvokerOfTheUserToTheSenderWhenAnAdminDeletesTheUserWithoutANewOwner() throws JSONException {
		LoggedInUser admin = logInANewAdmin();
		LoggedInUser ben = logInANewUser();
		String key = InvokerChanges.uploadExample(mvc, ben);

		assertDeleted(UserRequests.delete(mvc, admin.sessionJwt(), ben.userId()));

		String adminName = usernameOf(admin);
		assertThat(InvokerRequests.listedAccessOf(InvokerRequests.list(mvc, admin.sessionJwt())))
			.as("the item of the moved invoker in the list of the sender")
			.containsEntry(key, new ListedAccess(adminName, ADMIN));
		assertAccess(admin, key, accessJson(adminName));
	}

	/** The removal of the entry changes no content, so the moved invoker keeps the revision number 1 of its upload. */
	@Test
	void deleteRemovesTheEntryOfTheNewOwnerFromTheMovedInvokerWhenTheNewOwnerHasAnEntry() throws JSONException {
		LoggedInUser admin = logInANewAdmin();
		LoggedInUser ben = logInANewUser();
		LoggedInUser carl = logInANewUser();
		String key = InvokerChanges.uploadExample(mvc, ben);
		assertShared(ben, key, usernameOf(carl), EDIT);

		assertDeleted(UserRequests.delete(mvc, admin.sessionJwt(), ben.userId(), carl.userId()));

		assertAccess(carl, key, accessJson(usernameOf(carl)));
		assertThat(InvokerChanges.read(mvc, carl, key).etag()).as("the header ETag of the moved invoker")
			.isEqualTo("\"1\"");
	}

	/**
	 * The new owner reads the moved invoker through its entry for each OpenCelium user also before the move, but only
	 * the owner reads the ACL entries.
	 */
	@Test
	void deleteKeepsTheContentTheIconAndTheOtherEntriesOfTheMovedInvokerWhenAnAdminDeletesTheUserWithANewOwner()
			throws JSONException {
		LoggedInUser admin = logInANewAdmin();
		LoggedInUser ben = logInANewUser();
		LoggedInUser carl = logInANewUser();
		LoggedInUser dora = logInANewUser();
		String key = InvokerChanges.uploadExample(mvc, ben);
		String fingerprint = IconRequests.setInvokerIcon(mvc, ben.sessionJwt(), key, ImageFiles.png(32, 32));
		assertShared(ben, key, usernameOf(dora), VIEW);
		assertSharedWithEveryone(ben, key, VIEW);
		InvokerChanges.Read before = InvokerChanges.read(mvc, ben, key);

		assertDeleted(UserRequests.delete(mvc, admin.sessionJwt(), ben.userId(), carl.userId()));

		InvokerChanges.Read after = InvokerChanges.read(mvc, carl, key);
		JSONAssert.assertEquals("the JSON form of the moved invoker", before.body(), after.body(),
				JSONCompareMode.STRICT);
		assertThat(JsonPath.<String>read(after.body(), "$." + InvokerChanges.ICON_FIELD))
			.as("the fingerprint of the icon in the read of the moved invoker")
			.isEqualTo(fingerprint);
		assertThat(IconRequests.get(mvc, carl.sessionJwt(), IconRequests.INVOKERS, key))
			.as("the read of the icon of the moved invoker by the new owner")
			.hasStatusOk();
		assertAccess(carl, key, accessJson(usernameOf(carl), entry(usernameOf(dora), VIEW), everyoneEntry(VIEW)));
	}

	@Test
	void deleteRemovesTheEntriesOfTheUserFromTheInvokersOfOtherOwnersWhenOtherOwnersShareWithTheUser() {
		LoggedInUser admin = logInANewAdmin();
		LoggedInUser ben = logInANewUser();
		LoggedInUser carl = logInANewUser();
		LoggedInUser dora = logInANewUser();
		String carlsKey = InvokerChanges.uploadExample(mvc, carl);
		String dorasKey = InvokerChanges.upload(mvc, dora, "tracker.xml", InvokerFiles.paginationExample());
		String benName = usernameOf(ben);
		assertShared(carl, carlsKey, benName, VIEW);
		assertShared(dora, dorasKey, benName, ADMIN);
		assertThat(storedEntryUserIds(carlsKey)).as("the user IDs of the stored ACL entries before the delete")
			.contains(ben.userId());

		assertDeleted(UserRequests.delete(mvc, admin.sessionJwt(), ben.userId()));

		assertThat(storedEntryUserIds(carlsKey))
			.as("the user IDs of the stored ACL entries of an invoker of another owner")
			.doesNotContain(ben.userId());
		assertThat(storedEntryUserIds(dorasKey))
			.as("the user IDs of the stored ACL entries of an invoker of a third owner")
			.doesNotContain(ben.userId());
	}

	/**
	 * The read of the ACL entries shows the entry for each OpenCelium user and the entry of the other OpenCelium user.
	 * It shows no entry of the deleted OpenCelium user with or without the removal, so the stored entries show the
	 * removal. The removal changes no content, so the invoker keeps the revision number 1 of its upload.
	 */
	@Test
	void deleteRemovesTheEntryOfTheUserAndKeepsTheOtherEntriesWhenTheInvokerHasEntriesForTheUserEveryoneAndAnotherUser()
			throws JSONException {
		LoggedInUser admin = logInANewAdmin();
		LoggedInUser ben = logInANewUser();
		LoggedInUser carl = logInANewUser();
		LoggedInUser dora = logInANewUser();
		String key = InvokerChanges.uploadExample(mvc, carl);
		assertShared(carl, key, usernameOf(ben), EDIT);
		assertSharedWithEveryone(carl, key, VIEW);
		assertShared(carl, key, usernameOf(dora), DELETE);

		assertDeleted(UserRequests.delete(mvc, admin.sessionJwt(), ben.userId()));

		assertAccess(carl, key, accessJson(usernameOf(carl), everyoneEntry(VIEW), entry(usernameOf(dora), DELETE)));
		assertThat(InvokerChanges.read(mvc, carl, key).etag()).as("the header ETag of the invoker after the delete")
			.isEqualTo("\"1\"");
		assertThat(storedEntryUserIds(key)).as("the user IDs of the stored ACL entries after the delete")
			.doesNotContain(ben.userId());
	}

	@Test
	void deleteGivesTheMovedInvokerTheNameWithTwoWhenTheNewOwnerHasAnInvokerWithItsName() {
		LoggedInUser admin = logInANewAdmin();
		LoggedInUser ben = logInANewUser();
		LoggedInUser carl = logInANewUser();
		String carlsKey = uploadNamed(carl, GITHUB);
		String bensKey = uploadNamed(ben, GITHUB);

		assertDeleted(UserRequests.delete(mvc, admin.sessionJwt(), ben.userId(), carl.userId()));

		assertThat(namesOf(InvokerRequests.list(mvc, carl.sessionJwt())))
			.as("the invoker names in the list of the new owner")
			.containsEntry(carlsKey, GITHUB)
			.containsEntry(bensKey, GITHUB + "_2");
		assertThat(nameOfTheRead(carl, bensKey)).as("the invoker name in the read of the moved invoker")
			.isEqualTo(GITHUB + "_2");
		assertThat(InvokerChanges.read(mvc, carl, carlsKey).etag())
			.as("the header ETag of the invoker of the new owner with the name")
			.isEqualTo("\"1\"");
	}

	@Test
	void deleteGivesTheMovedInvokerTheNameWithThreeWhenTheNewOwnerHasItsNameAndItsNameWithTwo() {
		LoggedInUser admin = logInANewAdmin();
		LoggedInUser ben = logInANewUser();
		LoggedInUser carl = logInANewUser();
		uploadNamed(carl, GITHUB);
		uploadNamed(carl, GITHUB + "_2");
		String key = uploadNamed(ben, GITHUB);

		assertDeleted(UserRequests.delete(mvc, admin.sessionJwt(), ben.userId(), carl.userId()));

		assertThat(namesOf(InvokerRequests.list(mvc, carl.sessionJwt())))
			.as("the invoker names in the list of the new owner")
			.containsEntry(key, GITHUB + "_3");
		assertThat(nameOfTheRead(carl, key)).as("the invoker name in the read of the moved invoker")
			.isEqualTo(GITHUB + "_3");
	}

	/** The invoker names of 1 owner differ without a regard to the case, the same as at an upload. */
	@Test
	void deleteGivesTheMovedInvokerTheNameWithTwoWhenTheNewOwnerHasItsNameInAnotherCase() {
		LoggedInUser admin = logInANewAdmin();
		LoggedInUser ben = logInANewUser();
		LoggedInUser carl = logInANewUser();
		uploadNamed(carl, "github");
		String key = uploadNamed(ben, GITHUB);

		assertDeleted(UserRequests.delete(mvc, admin.sessionJwt(), ben.userId(), carl.userId()));

		assertThat(namesOf(InvokerRequests.list(mvc, carl.sessionJwt())))
			.as("the invoker names in the list of the new owner")
			.containsEntry(key, GITHUB + "_2");
	}

	/**
	 * The user has an invoker with the name of an invoker of the new owner and an invoker with the numbered name. The
	 * invoker with the free name moves first and keeps its name and its revision number, so only the other invoker
	 * gets a new name: the name with the lowest number that is free after the first move.
	 */
	@Test
	void deleteKeepsTheFreeNameAndGivesTheOtherInvokerTheNextNumberWhenTheUserHasTheNameAndTheNameWithTwo() {
		LoggedInUser admin = logInANewAdmin();
		LoggedInUser ben = logInANewUser();
		LoggedInUser carl = logInANewUser();
		String carlsKey = uploadNamed(carl, GITHUB);
		String bensKey = uploadNamed(ben, GITHUB);
		String bensNumberedKey = uploadNamed(ben, GITHUB + "_2");

		assertDeleted(UserRequests.delete(mvc, admin.sessionJwt(), ben.userId(), carl.userId()));

		assertThat(namesOf(InvokerRequests.list(mvc, carl.sessionJwt())))
			.as("the invoker names in the list of the new owner")
			.containsEntry(carlsKey, GITHUB)
			.containsEntry(bensNumberedKey, GITHUB + "_2")
			.containsEntry(bensKey, GITHUB + "_3");
		assertThat(InvokerChanges.read(mvc, carl, bensNumberedKey).etag())
			.as("the header ETag of the moved invoker that keeps its name")
			.isEqualTo("\"1\"");
		assertThat(InvokerChanges.read(mvc, carl, bensKey).etag())
			.as("the header ETag of the moved invoker with the new name")
			.isEqualTo("\"2\"");
	}

	/**
	 * The moved invoker has the revision number 2 before the move, after 1 upload with replace, so that the next number
	 * is 3 and not the number of a new invoker.
	 */
	@Test
	void deleteAddsOneToTheRevisionNumberOfTheMovedInvokerWhenTheMoveGivesItANewName() throws JSONException {
		LoggedInUser admin = logInANewAdmin();
		LoggedInUser ben = logInANewUser();
		LoggedInUser carl = logInANewUser();
		uploadNamed(carl, GITHUB);
		String key = uploadNamed(ben, GITHUB);
		replaceNamed(ben, key, GITHUB);
		InvokerChanges.Read before = InvokerChanges.read(mvc, ben, key);
		assertThat(before.etag()).as("the header ETag before the delete").isEqualTo("\"2\"");

		assertDeleted(UserRequests.delete(mvc, admin.sessionJwt(), ben.userId(), carl.userId()));

		InvokerChanges.Read after = InvokerChanges.read(mvc, carl, key);
		assertThat(after.etag()).as("the header ETag of the moved invoker with the new name").isEqualTo("\"3\"");
		ObjectNode renamed = InvokerChanges.jsonOf(before.body());
		renamed.put("name", GITHUB + "_2");
		JSONAssert.assertEquals("the JSON form of the moved invoker with the new name", renamed.toString(),
				after.body(), JSONCompareMode.STRICT);
	}

	/** The moved invoker has the revision number 2 before the move, so that a reset to 1 does not pass. */
	@Test
	void deleteKeepsTheNameAndTheRevisionNumberOfTheMovedInvokerWhenTheNewOwnerHasNoInvokerWithItsName() {
		LoggedInUser admin = logInANewAdmin();
		LoggedInUser ben = logInANewUser();
		LoggedInUser carl = logInANewUser();
		String key = uploadNamed(ben, GITHUB);
		replaceNamed(ben, key, GITHUB);
		InvokerChanges.Read before = InvokerChanges.read(mvc, ben, key);
		assertThat(before.etag()).as("the header ETag before the delete").isEqualTo("\"2\"");

		assertDeleted(UserRequests.delete(mvc, admin.sessionJwt(), ben.userId(), carl.userId()));

		InvokerChanges.Read after = InvokerChanges.read(mvc, carl, key);
		assertThat(after.etag()).as("the header ETag of the moved invoker").isEqualTo(before.etag());
		assertThat(JsonPath.<String>read(after.body(), "$.name")).as("the invoker name in the read of the moved invoker")
			.isEqualTo(GITHUB);
	}

	private static void assertDeleted(MvcTestResult delete) {
		assertThat(delete).as("the delete of the OpenCelium user").hasStatus(HttpStatus.NO_CONTENT);
	}

	/** A share with the username, which must succeed. */
	private void assertShared(LoggedInUser sender, String key, String username, String level) {
		assertThat(InvokerRequests.share(mvc, sender.sessionJwt(), key, InvokerRequests.shareBody(username, level)))
			.as("the share with %s at %s", username, level)
			.hasStatusOk();
	}

	/** A share with each OpenCelium user of the tenant, which must succeed. */
	private void assertSharedWithEveryone(LoggedInUser sender, String key, String level) {
		assertThat(InvokerRequests.share(mvc, sender.sessionJwt(), key, InvokerRequests.shareWithEveryoneBody(level)))
			.as("the share with everyone at %s", level)
			.hasStatusOk();
	}

	/**
	 * The read of the owner and the ACL entries by the OpenCelium user succeeds and gives the JSON form, with the ACL
	 * entries in any order.
	 */
	private void assertAccess(LoggedInUser reader, String key, String expected) throws JSONException {
		MvcTestResult access = InvokerRequests.readAccess(mvc, reader.sessionJwt(), key);
		assertThat(access).as("the read of the owner and the ACL entries").hasStatusOk();
		JSONAssert.assertEquals("the owner and the ACL entries", expected, LoginRequests.bodyOf(access),
				JSONCompareMode.NON_EXTENSIBLE);
	}

	/** The JSON form of the owner and the ACL entries; the values must need no JSON escape. */
	private static String accessJson(String owner, String... entries) {
		return "{\"owner\": \"" + owner + "\", \"entries\": [" + String.join(", ", entries) + "]}";
	}

	/** The JSON form of the ACL entry of 1 OpenCelium user; the values must need no JSON escape. */
	private static String entry(String username, String level) {
		return "{\"user\": \"" + username + "\", \"level\": \"" + level + "\"}";
	}

	/** The JSON form of the ACL entry for each OpenCelium user of the tenant. */
	private static String everyoneEntry(String level) {
		return "{\"everyone\": true, \"level\": \"" + level + "\"}";
	}

	/** The invoker name of each item of a list, by the invoker key of the item. */
	private static Map<String, String> namesOf(MvcTestResult list) {
		assertThat(list).as("the list").hasStatusOk();
		List<Map<String, Object>> items = JsonPath.read(LoginRequests.bodyOf(list), "$");
		Map<String, String> names = new LinkedHashMap<>();
		for (Map<String, Object> item : items) {
			names.put((String) item.get("key"), (String) item.get("name"));
		}
		return names;
	}

	/** The invoker name in the read of the invoker by the OpenCelium user, which must succeed. */
	private String nameOfTheRead(LoggedInUser reader, String key) {
		return JsonPath.read(InvokerChanges.read(mvc, reader, key).body(), "$.name");
	}

	/**
	 * The user ID of each stored ACL entry of the invoker, read with the plain template; {@code null} for the entry for
	 * each OpenCelium user.
	 */
	private List<String> storedEntryUserIds(String key) {
		Document stored = mongo.getCollection(COLLECTION).find(new Document("_id", key)).first();
		assertThat(stored).as("the stored invoker %s", key).isNotNull();
		return stored.getList(StoredAclForm.ACL, Document.class, List.of())
			.stream()
			.map(entry -> entry.getString(StoredAclForm.USER_ID))
			.toList();
	}

	/** Uploads the example file with the invoker name for the owner, and gives the invoker key of the new invoker. */
	private String uploadNamed(LoggedInUser owner, String name) {
		return InvokerChanges.upload(mvc, owner, "github.xml", named(name));
	}

	/** Replaces the invoker of the owner with the invoker name by an upload with replace, which adds 1 revision. */
	private void replaceNamed(LoggedInUser owner, String key, String name) {
		assertThat(InvokerRequests.keysOf(InvokerRequests.uploadWithReplace(mvc, owner.sessionJwt(),
				InvokerRequests.xmlFile("github.xml", named(name)))))
			.as("the invoker key of the replace")
			.containsExactly(key);
	}

	/** The example file with the invoker name; the name must need no XML escape. */
	private static String named(String name) {
		return InvokerFiles.example().replace("<name>Example Desk</name>", "<name>" + name + "</name>");
	}

	/** Stores a new OpenCelium user with the role {@code ADMIN} only, the tenant admin, and logs it in. */
	private LoggedInUser logInANewAdmin() {
		return LoginRequests.logInANewUserWithRoles(mvc, tenantRunner, documents, Roles.ADMIN);
	}

	private LoggedInUser logInANewUser() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	/** The username of the OpenCelium user as the database holds it now, read without the tenant limit. */
	private String usernameOf(LoggedInUser user) {
		UserDocument stored = mongo.findById(user.userId(), UserDocument.class);
		assertThat(stored).as("the stored user").isNotNull();
		return stored.username();
	}

}
