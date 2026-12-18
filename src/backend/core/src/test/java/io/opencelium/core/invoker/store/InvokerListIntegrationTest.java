package io.opencelium.core.invoker.store;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Matcher;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.skyscreamer.jsonassert.JSONAssert;
import org.skyscreamer.jsonassert.JSONCompareMode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockPart;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.IconRequests;
import io.opencelium.core.testsupport.InvokerRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.fixture.ImageFiles;
import io.opencelium.core.testsupport.fixture.InvokerFiles;
import io.opencelium.core.user.store.UserDocument;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.data.mongodb.core.query.Criteria.where;

/**
 * An OpenCelium user lists its invokers with {@code GET /api/invokers}. The response is a JSON array without pages,
 * with 1 item for each invoker that the OpenCelium user owns and no item for an invoker of another owner, also when the
 * other owner has an invoker with the same invoker name. Each item has exactly these fields: the invoker key in
 * {@code key}, the invoker name in {@code name}, the description in {@code description}, the tags in {@code tags}, the
 * number of operations in {@code operations}, the username of the owner in {@code owner}, the access level of the
 * OpenCelium user in {@code access}, which is {@code admin} for the owner, and {@code icon}, which is {@code null} for
 * an invoker without an icon. After the set of an icon with {@code PUT /api/icons/invokers/{key}}, {@code icon} is the
 * fingerprint of the response of the set, and after the removal of the icon it is {@code null} again. The list of each
 * invoker of the tenant, which the tenant admin gets with {@code all=true}, gives the fingerprint in the same field. An
 * invoker whose file has no description and no tags has the same fields, with {@code null} in {@code description} and
 * an empty array in {@code tags}. The number of operations counts only the operations of the invoker, never its
 * authentication steps. The username is the current username of the owner, also after a change of the username since
 * the upload. The items are in the order of the invoker names, not case-sensitive. An OpenCelium user without an
 * invoker gets an empty array.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class InvokerListIntegrationTest {

	private static final String DESK = "Example Desk";

	private static final String TRACKER = "Example Issue Tracker";

	/** The invoker name of the example file of the authentication. */
	private static final String TOKEN_DESK = "Example Token Desk";

	private static final String HELP_DESK = "Help Desk";

	/** The element of an invoker file with the invoker name, a child of the root element. */
	private static final String NAME_ELEMENT = "name";

	/** The access level of the owner of an invoker. */
	private static final String OWNER_ACCESS = "admin";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, InvokerListIntegrationTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	/**
	 * The 4 files are uploaded in the order of their invoker names, so the order of the items is the order of the
	 * upload:
	 * <ul>
	 * <li>the example file as it is: no description, no tags, 2 operations;</li>
	 * <li>the file of the issue tracker with a description, 1 tag and a third operation;</li>
	 * <li>the example file of the authentication as it is: no description, no tags, 2 authentication steps and 1
	 * operation, so only an item that counts the operations alone has 1;</li>
	 * <li>the example file with a description and 2 tags, with the invoker name {@code Help Desk}: 2 operations.</li>
	 * </ul>
	 */
	@Test
	void listGivesTheFieldsOfEachItemAndNoOtherFieldWhenTheOwnerListsItsInvokers() throws Exception {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String tracker = withDescriptionAndTags(withOneMoreOperation(InvokerFiles.paginationExample()),
				"The issues of the projects", List.of("issues"));
		String helpDesk = withInvokerName(withDescriptionAndTags(InvokerFiles.example(),
				"The tickets of the help desk", List.of("support", "tickets")), HELP_DESK);
		List<String> keys = upload(owner, List.of(DESK, TRACKER, TOKEN_DESK, HELP_DESK), InvokerFiles.example(),
				tracker, InvokerFiles.authenticationExample(), helpDesk);
		String username = usernameOf(owner);

		MvcTestResult list = InvokerRequests.list(mvc, owner.sessionJwt());

		assertThat(list).as("the list").hasStatusOk().hasContentTypeCompatibleWith(MediaType.APPLICATION_JSON);
		String expected = "[" + String.join(", ",
				item(keys.get(0), DESK, null, "[]", 2, username),
				item(keys.get(1), TRACKER, "The issues of the projects", "[\"issues\"]", 3, username),
				item(keys.get(2), TOKEN_DESK, null, "[]", 1, username),
				item(keys.get(3), HELP_DESK, "The tickets of the help desk", "[\"support\", \"tickets\"]", 2, username))
				+ "]";
		JSONAssert.assertEquals("the items of the list", expected, LoginRequests.bodyOf(list),
				JSONCompareMode.STRICT);
	}

	/** The upload of each owner has its own invoker names, and the upload of the other owner is the later one. */
	@Test
	void listGivesOnlyTheInvokersOfTheOwnerWhenAnotherOwnerHasInvokers() {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		LoggedInUser other = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		List<String> keys = upload(owner, List.of(DESK, TRACKER), InvokerFiles.example(),
				InvokerFiles.paginationExample());
		List<String> keysOfTheOther = upload(other, List.of("Other Desk"),
				withInvokerName(InvokerFiles.example(), "Other Desk"));

		MvcTestResult list = InvokerRequests.list(mvc, owner.sessionJwt());
		MvcTestResult listOfTheOther = InvokerRequests.list(mvc, other.sessionJwt());

		assertItems("the list of the owner", list, keys, List.of(DESK, TRACKER), usernameOf(owner));
		assertItems("the list of the other owner", listOfTheOther, keysOfTheOther, List.of("Other Desk"),
				usernameOf(other));
	}

	@Test
	void listGivesOnlyTheOwnItemWhenTwoOwnersHaveAnInvokerWithTheSameName() {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		LoggedInUser other = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		List<String> keys = upload(owner, List.of(DESK), InvokerFiles.example());
		List<String> keysOfTheOther = upload(other, List.of(DESK), InvokerFiles.example());
		assertThat(keysOfTheOther).as("the invoker keys of the 2 owners").doesNotContainAnyElementsOf(keys);

		MvcTestResult list = InvokerRequests.list(mvc, owner.sessionJwt());
		MvcTestResult listOfTheOther = InvokerRequests.list(mvc, other.sessionJwt());

		assertItems("the list of the owner", list, keys, List.of(DESK), usernameOf(owner));
		assertItems("the list of the other owner", listOfTheOther, keysOfTheOther, List.of(DESK), usernameOf(other));
	}

	/**
	 * The upload order is {@code beta}, {@code Gamma}, {@code alpha}. An order that is case-sensitive puts
	 * {@code Gamma} first, because an upper-case letter comes before each lower-case letter, so only an order that is
	 * not case-sensitive gives {@code alpha}, {@code beta}, {@code Gamma}.
	 */
	@Test
	void listOrdersTheItemsByInvokerNameNotCaseSensitiveWhenTheNamesDifferInCase() {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		List<String> keys = upload(owner, List.of("beta", "Gamma", "alpha"),
				withInvokerName(InvokerFiles.example(), "beta"), withInvokerName(InvokerFiles.example(), "Gamma"),
				withInvokerName(InvokerFiles.example(), "alpha"));

		MvcTestResult list = InvokerRequests.list(mvc, owner.sessionJwt());

		assertItems("the list", list, List.of(keys.get(2), keys.get(0), keys.get(1)), List.of("alpha", "beta", "Gamma"),
				usernameOf(owner));
	}

	@Test
	void listGivesAnEmptyArrayWhenTheOwnerHasNoInvoker() throws Exception {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		LoggedInUser other = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		upload(other, List.of(DESK), InvokerFiles.example());

		MvcTestResult list = InvokerRequests.list(mvc, owner.sessionJwt());

		assertThat(list).as("the list").hasStatusOk().hasContentTypeCompatibleWith(MediaType.APPLICATION_JSON);
		JSONAssert.assertEquals("the items of the list", "[]", LoginRequests.bodyOf(list), JSONCompareMode.STRICT);
	}

	/** The username changes in the database after the upload, as a later change of the OpenCelium user does. */
	@Test
	void listGivesTheCurrentUsernameOfTheOwnerWhenTheUsernameChangedAfterTheUpload() {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		List<String> keys = upload(owner, List.of(DESK), InvokerFiles.example());
		String newUsername = "renamed" + HexFormat.of().toHexDigits(ThreadLocalRandom.current().nextLong());
		long changed = mongo.updateFirst(Query.query(where("id").is(owner.userId())),
				Update.update("username", newUsername), UserDocument.class).getModifiedCount();
		assertThat(changed).as("the changed user").isEqualTo(1L);
		assertThat(usernameOf(owner)).as("the stored username").isEqualTo(newUsername);

		MvcTestResult list = InvokerRequests.list(mvc, owner.sessionJwt());

		assertItems("the list", list, keys, List.of(DESK), newUsername);
	}

	/** The owner sets an icon for the first of 2 invokers with the icon endpoint. */
	@Test
	void listGivesTheFingerprintInIconOfTheInvokerWithAnIconAndNullForTheOtherWhenTheOwnerSetsAnIcon() {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		List<String> keys = upload(owner, List.of(DESK, TRACKER), InvokerFiles.example(),
				InvokerFiles.paginationExample());
		String fingerprint = IconRequests.setInvokerIcon(mvc, owner.sessionJwt(), keys.get(0),
				ImageFiles.png(200, 100));

		MvcTestResult list = InvokerRequests.list(mvc, owner.sessionJwt());

		assertItems("the list", list, keys, List.of(DESK, TRACKER), usernameOf(owner));
		assertThat(JsonPath.<List<Object>>read(LoginRequests.bodyOf(list), "$[*].icon")).as("the icon of each item")
			.containsExactly(fingerprint, null);
	}

	@Test
	void listGivesNullInIconWhenTheOwnerRemovesTheIcon() {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		List<String> keys = upload(owner, List.of(DESK), InvokerFiles.example());
		IconRequests.setInvokerIcon(mvc, owner.sessionJwt(), keys.get(0), ImageFiles.png(200, 100));
		assertThat(IconRequests.delete(mvc, owner.sessionJwt(), IconRequests.INVOKERS, keys.get(0)))
			.as("the removal of the icon").hasStatus(HttpStatus.NO_CONTENT);

		MvcTestResult list = InvokerRequests.list(mvc, owner.sessionJwt());

		assertItems("the list", list, keys, List.of(DESK), usernameOf(owner));
		assertThat(JsonPath.<List<Object>>read(LoginRequests.bodyOf(list), "$[*].icon")).as("the icon of each item")
			.containsExactly((Object) null);
	}

	/**
	 * The default admin of the setup is the tenant admin. Its list of each invoker of the tenant also holds the
	 * invokers of the other tests of the class, so the test reads the item with the invoker key of the test.
	 */
	@Test
	void listWithAllGivesTheFingerprintInIconWhenTheTenantAdminListsEachInvoker() {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String key = upload(owner, List.of(DESK), InvokerFiles.example()).get(0);
		String fingerprint = IconRequests.setInvokerIcon(mvc, owner.sessionJwt(), key, ImageFiles.png(200, 100));

		MvcTestResult list = InvokerRequests.listWithQuery(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc),
				InvokerRequests.ALL_QUERY);

		assertThat(list).as("the list of each invoker of the tenant").hasStatusOk();
		assertThat(JsonPath.<List<Object>>read(LoginRequests.bodyOf(list), "$[?(@.key == '" + key + "')].icon"))
			.as("the icon of the item of the invoker").containsExactly(fingerprint);
	}

	/**
	 * Asserts that the list has the status code 200 and exactly the items with the invoker keys and the invoker names,
	 * in their order, each with the username of the owner and the access level {@code admin}.
	 */
	private static void assertItems(String description, MvcTestResult list, List<String> keys, List<String> names,
			String owner) {
		assertThat(list).as(description).hasStatusOk();
		String body = LoginRequests.bodyOf(list);
		assertThat(JsonPath.<List<String>>read(body, "$[*].key")).as("the invoker keys of %s", description)
			.containsExactlyElementsOf(keys);
		assertThat(JsonPath.<List<String>>read(body, "$[*].name")).as("the invoker names of %s", description)
			.containsExactlyElementsOf(names);
		assertThat(JsonPath.<List<String>>read(body, "$[*].owner")).as("the owner of each item of %s", description)
			.hasSameSizeAs(keys)
			.containsOnly(owner);
		assertThat(JsonPath.<List<String>>read(body, "$[*].access"))
			.as("the access level of each item of %s", description)
			.hasSameSizeAs(keys)
			.containsOnly(OWNER_ACCESS);
	}

	/**
	 * The JSON text of an item of the list; the values must need no JSON escape.
	 *
	 * @param description the description, or {@code null} for a file without a description
	 * @param tags        the JSON array of the tags
	 */
	private static String item(String key, String name, String description, String tags, int operations,
			String owner) {
		String descriptionValue = description == null ? "null" : "\"" + description + "\"";
		return "{ \"key\": \"" + key + "\", \"name\": \"" + name + "\", \"description\": " + descriptionValue
				+ ", \"tags\": " + tags + ", \"operations\": " + operations + ", \"owner\": \"" + owner
				+ "\", \"access\": \"" + OWNER_ACCESS + "\", \"icon\": null }";
	}

	/**
	 * Uploads the files for the owner in their order and gives the invoker keys in the same order. Each file must give
	 * a new invoker with the invoker name of the file, without a number.
	 *
	 * @param names the invoker names of the files, in their order
	 */
	private List<String> upload(LoggedInUser owner, List<String> names, String... files) {
		List<MockPart> parts = new ArrayList<>();
		for (int i = 0; i < files.length; i++) {
			parts.add(InvokerRequests.xmlFile("invoker-" + (i + 1) + ".xml", files[i]));
		}
		MvcTestResult upload = InvokerRequests.upload(mvc, owner.sessionJwt(), parts.toArray(MockPart[]::new));
		List<String> keys = InvokerRequests.keysOf(upload);
		String body = LoginRequests.bodyOf(upload);
		assertThat(JsonPath.<List<String>>read(body, "$[*].result")).as("the result of each file of the upload")
			.hasSize(files.length)
			.containsOnly("created");
		assertThat(JsonPath.<List<String>>read(body, "$[*].name")).as("the invoker names of the upload")
			.containsExactlyElementsOf(names);
		return keys;
	}

	/** The username of the OpenCelium user as the database holds it now, read without the tenant limit. */
	private String usernameOf(LoggedInUser user) {
		UserDocument stored = mongo.findById(user.userId(), UserDocument.class);
		assertThat(stored).as("the stored user").isNotNull();
		return stored.username();
	}

	private static String withInvokerName(String file, String name) {
		return file.replaceFirst("<" + NAME_ELEMENT + ">[^<]*</" + NAME_ELEMENT + ">",
				Matcher.quoteReplacement("<" + NAME_ELEMENT + ">" + name + "</" + NAME_ELEMENT + ">"));
	}

	/**
	 * The file with a description and the tags after its invoker name. The child elements of the root element can be
	 * in any order. The texts must need no XML escape.
	 */
	private static String withDescriptionAndTags(String file, String description, List<String> tags) {
		StringBuilder added = new StringBuilder("\n  <description>").append(description).append("</description>")
			.append("\n  <tags>");
		tags.forEach(tag -> added.append("<tag>").append(tag).append("</tag>"));
		added.append("</tags>");
		String changed = file.replaceFirst("(<" + NAME_ELEMENT + ">[^<]*</" + NAME_ELEMENT + ">)",
				"$1" + Matcher.quoteReplacement(added.toString()));
		assertThat(changed).as("the file with a description and tags").isNotEqualTo(file);
		return changed;
	}

	/** The file with 1 more operation, {@code listBoards}, at the end of its operations. */
	private static String withOneMoreOperation(String file) {
		String changed = file.replace("  </operations>",
				"    <operation id=\"listBoards\" name=\"List boards\"><request method=\"GET\""
						+ " url=\"{url}/rest/agile/1.0/board\"/><responses><response status=\"200\"/></responses>"
						+ "</operation>\n  </operations>");
		assertThat(changed).as("the file with 1 more operation").isNotEqualTo(file);
		return changed;
	}

}
