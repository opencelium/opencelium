package io.opencelium.core.invoker.store;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.skyscreamer.jsonassert.JSONAssert;
import org.skyscreamer.jsonassert.JSONCompareMode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.IndexField;
import org.springframework.data.mongodb.core.index.IndexInfo;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.InvokerChanges;
import io.opencelium.core.testsupport.InvokerRequests;
import io.opencelium.core.testsupport.InvokerRequests.ListedAccess;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.fixture.InvokerFiles;
import io.opencelium.core.user.store.UserDocument;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The list {@code GET /api/invokers} and the read {@code GET /api/invokers/{key}} give an invoker by 1 access rule, so
 * that the list never shows an invoker that the read refuses, and the read never gives an invoker that the list leaves
 * out. 1 table of cases runs through the 2: the owner, which has {@code admin} also next to a lower ACL entry for each
 * OpenCelium user; an ACL entry for the OpenCelium user at each access level of an invoker; an ACL entry for each
 * OpenCelium user of the tenant; a user entry and an entry for each user, where the higher access level applies in each
 * direction and in each order of the list; no ACL entry; and an ACL entry for another OpenCelium user only.
 * <p>
 * With an access level, the list has the item of the invoker with the username of the owner in {@code owner} and the
 * access level in {@code access}, and the read gives the JSON form with the header {@code ETag}. Without an access
 * level, the list has no item of the invoker, and the read gives the status code 404 with {@code invoker-not-found}.
 * <p>
 * Each case also has a second invoker of a third OpenCelium user with a user entry {@code view} for the OpenCelium user
 * who asks. Its item is in each list, so a case without access shows that the list leaves out the invoker of the case,
 * and not each invoker of another owner. The cases write the ACL entries straight into the stored invoker, in the
 * stored form of the ACL entries, so that 1 case can hold each combination of entries. The cases share 1 database, and
 * an invoker of an earlier case with an entry for each OpenCelium user is in each later list, so a case examines only
 * the items of its 2 invokers. The OpenCelium users of the tests have the role {@code MEMBER}.
 * <p>
 * At the start, core makes an index of the invokers on the tenant and the user IDs of the ACL entries, in this order
 * and not unique, so that the list finds the invokers with an entry for 1 OpenCelium user.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class InvokerAccessCasesIntegrationTest {

	private static final String COLLECTION = "invokers";

	private static final String VIEW = "view";

	private static final String EDIT = "edit";

	private static final String DELETE = "delete";

	private static final String ADMIN = "admin";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, InvokerAccessCasesIntegrationTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	/** The OpenCelium user who lists and reads in a case. */
	private enum Asker {

		/** The owner of the invoker of the case. */
		OWNER,

		/** The OpenCelium user that a user entry of the case names. */
		USER

	}

	/** The subject of an ACL entry of a case. */
	private enum Subject {

		/** The OpenCelium user who asks when the owner does not ask. */
		USER,

		/** A third OpenCelium user, who never asks in the case. */
		OTHER_USER,

		/** Each OpenCelium user of the tenant. */
		EVERYONE

	}

	/**
	 * An ACL entry of a case.
	 *
	 * @param subject the OpenCelium users of the entry
	 * @param level   the stored text of the access level
	 */
	private record Entry(Subject subject, String level) {

	}

	/**
	 * @param description the case of the table
	 * @param asker       the OpenCelium user who lists and reads
	 * @param entries     the ACL entries of the invoker, in their stored order
	 * @param expected    the access level of the asker in the list; empty for no access, which the read answers with
	 *                    404
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("cases")
	void listAndReadGiveTheInvokerWithTheSameAccessLevelOrNeitherGivesItWhenTheInvokerHasTheEntriesOfTheCase(
			String description, Asker asker, List<Entry> entries, Optional<String> expected) throws Exception {
		LoggedInUser owner = logInANewUser();
		LoggedInUser user = logInANewUser();
		LoggedInUser otherUser = logInANewUser();
		LoggedInUser asking = asker == Asker.OWNER ? owner : user;
		String key = InvokerChanges.uploadExample(mvc, owner);
		storeAcl(key, entries.stream().map(entry -> stored(entry, user, otherUser)).toList());
		String sharedKey = InvokerChanges.upload(mvc, otherUser, "tracker.xml", InvokerFiles.paginationExample());
		storeAcl(sharedKey, List.of(userEntry(asking.userId(), VIEW)));

		MvcTestResult list = InvokerRequests.list(mvc, asking.sessionJwt());
		MvcTestResult read = InvokerRequests.read(mvc, asking.sessionJwt(), key);

		Map<String, ListedAccess> expectedItems = new HashMap<>();
		expected.ifPresent(level -> expectedItems.put(key, new ListedAccess(usernameOf(owner), level)));
		expectedItems.put(sharedKey, new ListedAccess(usernameOf(otherUser), VIEW));
		Map<String, ListedAccess> itemsOfTheCase = new HashMap<>(InvokerRequests.listedAccessOf(list));
		itemsOfTheCase.keySet().retainAll(Set.of(key, sharedKey));
		assertThat(itemsOfTheCase)
			.as("the owner and the access level of the items of the 2 invokers of the case: %s", description)
			.isEqualTo(expectedItems);
		if (expected.isPresent()) {
			assertThat(read).as("the read in the case: %s", description).hasStatusOk();
			JSONAssert.assertEquals("the JSON form of the read in the case: " + description,
					InvokerChanges.withIcon(InvokerFiles.exampleJsonForm(), null), LoginRequests.bodyOf(read),
					JSONCompareMode.STRICT);
			assertThat(read.getResponse().getHeaders(HttpHeaders.ETAG))
				.as("the header ETag of the read in the case: %s", description)
				.containsExactly("\"1\"");
		}
		else {
			LoginRequests.assertProblem(read, HttpStatus.NOT_FOUND, "invoker-not-found");
		}
	}

	/** The test finds the index by its fields, so the name of the index is free. */
	@Test
	void startupCreatesAnIndexThatIsNotUniqueOnTheTenantAndTheUserIdsOfTheAclEntries() {
		List<IndexInfo> indexes = mongo.indexOps(COLLECTION).getIndexInfo();

		assertThat(indexes).as("the indexes of the collection %s", COLLECTION)
			.filteredOn(index -> index.getIndexFields().stream().map(IndexField::getKey).toList()
				.equals(List.of("tenantId", "acl.userId")))
			.singleElement()
			.satisfies(index -> {
				assertThat(index.isUnique()).as("unique").isFalse();
				assertThat(index.getIndexFields()).extracting(IndexField::getDirection)
					.as("the direction of each field")
					.containsExactly(Sort.Direction.ASC, Sort.Direction.ASC);
			});
	}

	static Stream<Arguments> cases() {
		return Stream.of(
				// the owner
				arguments("the owner without an ACL entry", Asker.OWNER, List.of(), Optional.of(ADMIN)),
				arguments("the owner with a lower ACL entry for everyone", Asker.OWNER,
						List.of(new Entry(Subject.EVERYONE, VIEW)), Optional.of(ADMIN)),
				// an ACL entry for the user
				arguments("a user entry view", Asker.USER, List.of(new Entry(Subject.USER, VIEW)), Optional.of(VIEW)),
				arguments("a user entry edit", Asker.USER, List.of(new Entry(Subject.USER, EDIT)), Optional.of(EDIT)),
				arguments("a user entry delete", Asker.USER, List.of(new Entry(Subject.USER, DELETE)),
						Optional.of(DELETE)),
				arguments("a user entry admin", Asker.USER, List.of(new Entry(Subject.USER, ADMIN)),
						Optional.of(ADMIN)),
				// an ACL entry for each user of the tenant
				arguments("an everyone entry view", Asker.USER, List.of(new Entry(Subject.EVERYONE, VIEW)),
						Optional.of(VIEW)),
				// 2 ACL entries: the higher access level applies
				arguments("the user entry is higher than the everyone entry", Asker.USER,
						List.of(new Entry(Subject.USER, EDIT), new Entry(Subject.EVERYONE, VIEW)), Optional.of(EDIT)),
				arguments("the everyone entry is higher than the user entry", Asker.USER,
						List.of(new Entry(Subject.USER, VIEW), new Entry(Subject.EVERYONE, DELETE)),
						Optional.of(DELETE)),
				arguments("the everyone entry comes first and the user entry is higher", Asker.USER,
						List.of(new Entry(Subject.EVERYONE, VIEW), new Entry(Subject.USER, EDIT)), Optional.of(EDIT)),
				// no ACL entry for the user
				arguments("no ACL entry", Asker.USER, List.of(), Optional.empty()),
				arguments("an entry for another user only", Asker.USER, List.of(new Entry(Subject.OTHER_USER, EDIT)),
						Optional.empty()));
	}

	/** The stored form of the entry of a case, with the user IDs of the OpenCelium users of the case. */
	private static Document stored(Entry entry, LoggedInUser user, LoggedInUser otherUser) {
		return switch (entry.subject()) {
			case USER -> userEntry(user.userId(), entry.level());
			case OTHER_USER -> userEntry(otherUser.userId(), entry.level());
			case EVERYONE -> new Document("kind", "everyone").append("level", entry.level());
		};
	}

	private static Document userEntry(String userId, String level) {
		return new Document("kind", "user").append("userId", userId).append("level", level);
	}

	/**
	 * Writes the ACL entries of the stored invoker through the plain template, in the stored form of the ACL entries.
	 */
	private void storeAcl(String key, List<Document> entries) {
		long matched = mongo.getCollection(COLLECTION)
			.updateOne(new Document("_id", key), new Document("$set", new Document("acl", entries)))
			.getMatchedCount();
		assertThat(matched).as("the invoker with the stored ACL entries").isEqualTo(1L);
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
