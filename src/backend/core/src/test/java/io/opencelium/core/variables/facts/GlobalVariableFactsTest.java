package io.opencelium.core.variables.facts;

import java.nio.file.Path;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.bson.Document;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.authz.Roles;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.GlobalVariableRequests;
import io.opencelium.core.testsupport.InvokerRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.StoredGlobalVariables;
import io.opencelium.core.testsupport.TenantTasks;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;
import io.opencelium.execution.reference.ReferencePath;
import io.opencelium.execution.reference.WorkflowReference;
import io.opencelium.execution.reference.WorkflowReference.Found;
import io.opencelium.execution.reference.WorkflowReference.GlobalParam;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The operation of the global variables for the check of a workflow gives the facts of each name that the nodes of the
 * workflow use, for the sender:
 * <ul>
 * <li>The sender can use the global variable: it is the owner or the tenant admin, or an ACL entry gives it
 * {@code execute} or a higher access level. A name that no global variable of the tenant has and a global variable
 * without {@code execute} get the same facts. A name is case-sensitive.</li>
 * <li>The workflow limit permits the workflow: it has the workflow key, or the global variable has no workflow limit. A
 * make of a workflow has no workflow key, so each workflow limit refuses it. Without {@code execute}, the facts do not
 * tell that the workflow limit has the workflow.</li>
 * <li>The global variable is secret. The facts tell it also without {@code execute}, and the operation decrypts no
 * secret.</li>
 * <li>The given addresses that a secret global variable has, only with {@code execute}, each with its port.</li>
 * <li>The paths that find nothing in the value, only with {@code execute}. The value of a secret global variable is
 * always a text, so each path into it finds nothing. The operation examines only a path that names 1 place, and no path
 * with an index, because only a round of a LOOP gives the number of the index.</li>
 * </ul>
 * A test makes each global variable and each ACL entry through the endpoints of the global variables, and calls the
 * operation in the tenant of the self-host mode, as a request of the workflows does. A test that gives no workflow key
 * uses the operation as the make of a workflow does.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class GlobalVariableFactsTest {

	private static final String OTHER_TENANT = "tenant-a";

	private static final String FULL_VALUE = "$";

	/** The address of each secret global variable of {@link #makeSecret}: the make gives it without a port. */
	private static final Set<String> ADDRESSES = Set.of("https://chat.example.com:443");

	/** The facts of a name that no global variable has. */
	private static final VariableFacts UNKNOWN = new VariableFacts(false, false, false, Set.of());

	/**
	 * The facts of a global variable without a workflow limit that is not secret, with {@code execute} and without a path
	 * that finds nothing.
	 */
	private static final VariableFacts USABLE = new VariableFacts(true, true, false, Set.of());

	/** The facts of a global variable that is not secret, with {@code execute}, whose limit does not have the workflow. */
	private static final VariableFacts OUTSIDE = new VariableFacts(true, false, false, Set.of());

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, GlobalVariableFactsTest.class, () -> dataDir);
	}

	@Autowired
	GlobalVariableFacts facts;

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	@Autowired
	SecretProvider secrets;

	@AfterEach
	void clearTheLogin() {
		SecurityContextHolder.clearContext();
	}

	@Test
	void factsOfGivesTheFactsOfEachNameWhenTheOwnerNamesItsGlobalVariableAndAnUnknownName() {
		LoggedInUser owner = aMember();
		String name = make(owner, "{ \"max\": 5 }").name();
		String unknown = GlobalVariableRequests.aName();

		assertThat(factsOf(owner, name, unknown)).containsOnly(Map.entry(name, USABLE), Map.entry(unknown, UNKNOWN));
	}

	/** The name is in use in each of these forms, but only the exact form names the global variable. */
	@Test
	void factsOfGivesTheFactsOfAnUnknownNameWhenOnlyTheCapitalLettersDiffer() {
		LoggedInUser owner = aMember();
		String name = make(owner, "\"Support\"").name();
		String lowerCase = name.toLowerCase(Locale.ROOT);
		String upperCase = name.toUpperCase(Locale.ROOT);

		assertThat(factsOf(owner, name, lowerCase, upperCase)).containsOnly(Map.entry(name, USABLE),
				Map.entry(lowerCase, UNKNOWN), Map.entry(upperCase, UNKNOWN));
	}

	@Test
	void factsOfGivesUsableFromExecuteUpWhenTheSenderHasAnEntryWithEachAccessLevel() {
		LoggedInUser owner = aMember();
		LoggedInUser sender = aMember();
		Map<String, String> namesByLevel = new LinkedHashMap<>();
		for (String level : List.of("none", "view", "execute", "edit", "delete", "admin")) {
			Made made = make(owner, "\"Support\"");
			share(owner, made, entryFor(sender, level));
			namesByLevel.put(level, made.name());
		}

		Map<String, VariableFacts> given = factsOf(sender, namesByLevel.values().toArray(String[]::new));

		assertThat(given).containsOnly(Map.entry(namesByLevel.get("none"), UNKNOWN),
				Map.entry(namesByLevel.get("view"), UNKNOWN), Map.entry(namesByLevel.get("execute"), USABLE),
				Map.entry(namesByLevel.get("edit"), USABLE), Map.entry(namesByLevel.get("delete"), USABLE),
				Map.entry(namesByLevel.get("admin"), USABLE));
	}

	/** The last global variable has 2 entries that count for the sender: its own one, and the one for each user. */
	@Test
	void factsOfUsesTheHighestAccessLevelWhenAnEntryIsForAllOpenCeliumUsers() {
		LoggedInUser owner = aMember();
		LoggedInUser sender = aMember();
		Made view = make(owner, "\"Support\"");
		Made execute = make(owner, "\"Support\"");
		Made both = make(owner, "\"Support\"");
		share(owner, view, InvokerRequests.shareWithEveryoneBody("view"));
		share(owner, execute, InvokerRequests.shareWithEveryoneBody("execute"));
		share(owner, both, entryFor(sender, "view"));
		share(owner, both, InvokerRequests.shareWithEveryoneBody("execute"));

		assertThat(factsOf(sender, view.name(), execute.name(), both.name())).containsOnly(
				Map.entry(view.name(), UNKNOWN), Map.entry(execute.name(), USABLE), Map.entry(both.name(), USABLE));
	}

	/** The global variable has no ACL entry, so only the rule "tenant admin" gives access to another user. */
	@Test
	void factsOfGivesUsableForTheGlobalVariableOfAnotherOwnerWhenTheSenderIsTheTenantAdmin() {
		String name = make(aMember(), "\"Support\"").name();
		LoggedInUser member = aMember();
		LoggedInUser admin = LoginRequests.logInANewUserWithRoles(mvc, tenantRunner, documents, Roles.ADMIN);

		logIn(admin, Roles.ADMIN);
		assertThat(factsOf(admin, name)).as("the tenant admin").containsOnly(Map.entry(name, USABLE));
		logIn(member, Roles.MEMBER);
		assertThat(factsOf(member, name)).as("another member").containsOnly(Map.entry(name, UNKNOWN));
	}

	/**
	 * In the self-host mode no request runs for another tenant, so the test moves the stored global variable to another
	 * tenant of the same database.
	 */
	@Test
	void factsOfGivesTheFactsOfAnUnknownNameToTheOwnerAndTheTenantAdminWhenTheGlobalVariableIsInAnotherTenant() {
		LoggedInUser owner = aMember();
		Made there = make(owner, "\"Support\"");
		storage().setField(there.key(), "tenantId", OTHER_TENANT);
		LoggedInUser admin = LoginRequests.logInANewUserWithRoles(mvc, tenantRunner, documents, Roles.ADMIN);

		assertThat(factsOf(owner, there.name())).as("the owner").containsOnly(Map.entry(there.name(), UNKNOWN));
		logIn(admin, Roles.ADMIN);
		assertThat(factsOf(admin, there.name())).as("the tenant admin")
			.containsOnly(Map.entry(there.name(), UNKNOWN));
	}

	/**
	 * The secret is not in the secret storage any more, so an operation that reads it fails. Its value was a text, in
	 * which only the path {@code $} finds a value.
	 */
	@Test
	void factsOfGivesSecretTheAddressesAndThePathIntoTheTextAndReadsNoSecretWhenTheOwnerNamesASecretGlobalVariable() {
		LoggedInUser owner = aMember();
		Made secret = makeSecret(owner);
		long deleted = mongo.getCollection(StoredGlobalVariables.SECRETS_COLLECTION)
			.deleteOne(new Document("_id", storage().secretIdOf(secret.key())))
			.getDeletedCount();
		assertThat(deleted).as("the deleted secrets").isEqualTo(1L);

		assertThat(factsOf(owner, Map.of(secret.name(), paths(FULL_VALUE, "$.max")))).containsOnly(
				Map.entry(secret.name(), new VariableFacts(true, true, true, ADDRESSES, paths("$.max"))));
	}

	/** The facts of thousands of secrets are in memory together, so they hold only what the workflow needs. */
	@Test
	void factsOfGivesOnlyTheAddressesOfTheQuestionThatTheSecretHas() {
		LoggedInUser owner = aMember();
		String name = makeSecret(owner, "https://chat.example.com", "http://localhost:8080").name();
		Map<String, Set<ReferencePath>> names = Map.of(name, paths(FULL_VALUE));

		assertThat(factsForAddresses(owner, null, names,
				Set.of("http://localhost:8080", "https://other.example.com:443")))
			.as("1 of the 2 addresses")
			.containsOnly(Map.entry(name,
					new VariableFacts(true, true, true, Set.of("http://localhost:8080"), Set.of())));
		assertThat(factsForAddresses(owner, null, names, Set.of("https://chat.example.com:8443")))
			.as("another port of the same host")
			.containsOnly(Map.entry(name, new VariableFacts(true, true, true, Set.of())));
		assertThat(factsForAddresses(owner, null, names, Set.of())).as("no address")
			.containsOnly(Map.entry(name, new VariableFacts(true, true, true, Set.of())));
	}

	/** A stored node can keep the name after its sender loses {@code execute}, and its header still holds the secret. */
	@Test
	void factsOfGivesSecretAndNotUsableWhenTheAccessLevelOnASecretGlobalVariableIsBelowExecute() {
		LoggedInUser owner = aMember();
		LoggedInUser sender = aMember();
		Made withoutAnEntry = makeSecret(owner);
		Made withView = makeSecret(owner);
		share(owner, withView, entryFor(sender, "view"));
		VariableFacts secretOnly = new VariableFacts(false, false, true, Set.of());

		assertThat(factsOf(sender, withoutAnEntry.name(), withView.name()))
			.containsOnly(Map.entry(withoutAnEntry.name(), secretOnly), Map.entry(withView.name(), secretOnly));
	}

	/** The sender is not the owner. The last call has no workflow key, as the make of a workflow. */
	@Test
	void factsOfGivesInsideLimitOnlyForTheWorkflowOfTheLimitWhenTheSenderHasExecute() {
		LoggedInUser owner = aMember();
		LoggedInUser sender = aMember();
		String inside = makeWorkflow(owner, "Sync tickets");
		String outside = makeWorkflow(owner, "Close tickets");
		Made made = make(owner, "5");
		limitTo(owner, made, inside);
		share(owner, made, entryFor(sender, "execute"));
		Map<String, Set<ReferencePath>> names = Map.of(made.name(), paths(FULL_VALUE));

		assertThat(factsForWorkflow(sender, inside, names)).as("the workflow of the limit")
			.containsOnly(Map.entry(made.name(), USABLE));
		assertThat(factsForWorkflow(sender, outside, names)).as("another workflow")
			.containsOnly(Map.entry(made.name(), OUTSIDE));
		assertThat(factsForWorkflow(sender, null, names)).as("no workflow key")
			.containsOnly(Map.entry(made.name(), OUTSIDE));
	}

	@Test
	void factsOfGivesInsideLimitForAWorkflowKeyAndForNoKeyWhenTheGlobalVariableHasNoLimit() {
		LoggedInUser owner = aMember();
		String workflow = makeWorkflow(owner, "Sync tickets");
		String name = make(owner, "5").name();
		Map<String, Set<ReferencePath>> names = Map.of(name, paths(FULL_VALUE));

		assertThat(factsForWorkflow(owner, workflow, names)).as("a workflow key")
			.containsOnly(Map.entry(name, USABLE));
		assertThat(factsForWorkflow(owner, null, names)).as("no workflow key").containsOnly(Map.entry(name, USABLE));
	}

	/** The workflow is in each workflow limit, but the sender must not learn it from the facts. */
	@Test
	void factsOfGivesNotInsideLimitForTheWorkflowOfTheLimitWhenTheAccessLevelIsBelowExecute() {
		LoggedInUser owner = aMember();
		LoggedInUser sender = aMember();
		String workflow = makeWorkflow(owner, "Sync tickets");
		Made withoutAnEntry = make(owner, "5");
		Made withView = make(owner, "5");
		Made secretWithView = makeSecret(owner);
		for (Made made : List.of(withoutAnEntry, withView, secretWithView)) {
			limitTo(owner, made, workflow);
		}
		share(owner, withView, entryFor(sender, "view"));
		share(owner, secretWithView, entryFor(sender, "view"));

		Map<String, VariableFacts> given = factsForWorkflow(sender, workflow,
				Map.of(withoutAnEntry.name(), paths(FULL_VALUE), withView.name(), paths(FULL_VALUE),
						secretWithView.name(), paths(FULL_VALUE)));

		assertThat(given).containsOnly(Map.entry(withoutAnEntry.name(), UNKNOWN), Map.entry(withView.name(), UNKNOWN),
				Map.entry(secretWithView.name(), new VariableFacts(false, false, true, Set.of())));
	}

	/** The workflow limit hides no other fact from an OpenCelium user who can use the global variable. */
	@Test
	void factsOfGivesSecretTheAddressesAndThePathsWithoutAValueWhenTheLimitDoesNotHaveTheWorkflow() {
		LoggedInUser owner = aMember();
		String inside = makeWorkflow(owner, "Sync tickets");
		String outside = makeWorkflow(owner, "Close tickets");
		Made made = make(owner, "{ \"max\": 5 }");
		Made secret = makeSecret(owner);
		limitTo(owner, made, inside);
		limitTo(owner, secret, inside);

		Map<String, VariableFacts> given = factsForWorkflow(owner, outside,
				Map.of(made.name(), paths("$.max", "$.min"), secret.name(), paths(FULL_VALUE)));

		assertThat(given).containsOnly(Map.entry(made.name(), new VariableFacts(true, false, false, paths("$.min"))),
				Map.entry(secret.name(), new VariableFacts(true, false, true, ADDRESSES, Set.of())));
	}

	@Test
	void factsOfGivesOnlyThePathsWithoutAValueWhenOtherPathsOfTheNameFindOne() {
		LoggedInUser owner = aMember();
		String limit = make(owner, "{ \"max\": 5 }").name();
		String team = make(owner, "{ \"min\": \"Support\" }").name();

		Map<String, VariableFacts> given = factsOf(owner,
				Map.of(limit, paths(FULL_VALUE, "$.max", "$.min"), team, paths("$.min", "$.lead.name")));

		assertThat(given).containsOnly(Map.entry(limit, new VariableFacts(true, true, false, paths("$.min"))),
				Map.entry(team, new VariableFacts(true, true, false, paths("$.lead.name"))));
	}

	/** The path finds nothing, but the sender cannot learn it: the facts are those of an unknown name. */
	@Test
	void factsOfGivesNoPathWhenTheAccessLevelIsBelowExecute() {
		LoggedInUser owner = aMember();
		LoggedInUser sender = aMember();
		Made made = make(owner, "{ \"max\": 5 }");
		share(owner, made, entryFor(sender, "view"));

		assertThat(factsOf(sender, Map.of(made.name(), paths("$.min"))))
			.containsOnly(Map.entry(made.name(), UNKNOWN));
	}

	@ParameterizedTest(name = "{1} in {0}")
	@MethodSource("pathsThatFindAValue")
	void factsOfGivesNoPathWhenThePathFindsAValue(String value, String path) {
		LoggedInUser owner = aMember();
		String name = make(owner, value).name();

		assertThat(factsOf(owner, Map.of(name, paths(path)))).containsOnly(Map.entry(name, USABLE));
	}

	/** An empty list, {@code false}, an empty text and a JSON {@code null} are values too. */
	static Stream<Arguments> pathsThatFindAValue() {
		return Stream.of(arguments("\"Support\"", FULL_VALUE), arguments("[]", FULL_VALUE),
				arguments("null", FULL_VALUE), arguments("{ \"lead\": null }", "$.lead"),
				arguments("{ \"max\": 5 }", "$['max']"), arguments("{ \"teams\": [] }", "$.teams"),
				arguments("{ \"on\": false, \"text\": \"\" }", "$.on"),
				arguments("{ \"on\": false, \"text\": \"\" }", "$.text"),
				arguments("{ \"teams\": [ { \"id\": 1 }, { \"id\": 2 } ] }", "$.teams[1].id"),
				arguments("[ 1, 2 ]", "$[0]"), arguments("{ \"a.b\": 1 }", "$['a.b']"),
				arguments("{ \"$set\": { \"_class\": 1 } }", "$['$set']['_class']"));
	}

	@ParameterizedTest(name = "{1} in {0}")
	@MethodSource("pathsThatFindNothing")
	void factsOfGivesThePathWhenThePathFindsNothing(String value, String path) {
		LoggedInUser owner = aMember();
		String name = make(owner, value).name();

		assertThat(factsOf(owner, Map.of(name, paths(path))))
			.containsOnly(Map.entry(name, new VariableFacts(true, true, false, paths(path))));
	}

	/** The value of the second row is a text with the characters of a JSON object, and a text has no keys. */
	static Stream<Arguments> pathsThatFindNothing() {
		return Stream.of(arguments("\"Support\"", "$.max"), arguments("\"{ \\\"max\\\": 5 }\"", "$.max"),
				arguments("5", "$.max"), arguments("null", "$.max"), arguments("{ \"max\": 5 }", "$.Max"),
				arguments("{ \"max\": 5 }", "$.max.unit"), arguments("{ \"max\": 5 }", "$[0]"),
				arguments("{ \"teams\": [ { \"id\": 1 } ] }", "$.teams[1].id"),
				arguments("{ \"teams\": [ { \"id\": 1 } ] }", "$.teams.id"), arguments("[]", "$[0]"),
				arguments("{ \"a.b\": 1 }", "$.a.b"));
	}

	/** Each of these paths can name more than 1 place, or it has an index. None of them finds a value. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("pathsWithoutAnExamination")
	void factsOfGivesNoPathWhenThePathCanNameMoreThanOnePlaceOrHasAnIndex(String form, ReferencePath path) {
		LoggedInUser owner = aMember();
		String name = make(owner, "{ \"max\": 5, \"teams\": [] }").name();

		assertThat(factsOf(owner, Map.of(name, Set.of(path)))).containsOnly(Map.entry(name, USABLE));
	}

	static Stream<Arguments> pathsWithoutAnExamination() {
		return Stream.of(arguments("a wildcard", path("$.teams[*].id")), arguments("a deep scan", path("$..id")),
				arguments("a filter", path("$.teams[?(@.id == 9)]")), arguments("a slice", path("$.teams[0:2]")),
				arguments("a list of indexes", path("$.teams[0,1]")),
				arguments("a list of names", path("$['min','lead']")),
				arguments("an index", path("$.teams[{#loop_1.index}].id")),
				arguments("an index in a missing list", path("$.users[{#loop_1.index}]")));
	}

	/** The facts of each name for the sender, with a reference to the full value of each. */
	private Map<String, VariableFacts> factsOf(LoggedInUser sender, String... names) {
		return factsOf(sender,
				Arrays.stream(names).collect(Collectors.toMap(name -> name, _ -> paths(FULL_VALUE))));
	}

	private Map<String, VariableFacts> factsOf(LoggedInUser sender, Map<String, Set<ReferencePath>> pathsByName) {
		return factsForWorkflow(sender, null, pathsByName);
	}

	/** @param workflowKey the key of the workflow of the check; {@code null} for the make of a workflow */
	private Map<String, VariableFacts> factsForWorkflow(LoggedInUser sender, String workflowKey,
			Map<String, Set<ReferencePath>> pathsByName) {
		return factsForAddresses(sender, workflowKey, pathsByName, ADDRESSES);
	}

	/** @param addresses the addresses that the check of the workflow asks for */
	private Map<String, VariableFacts> factsForAddresses(LoggedInUser sender, String workflowKey,
			Map<String, Set<ReferencePath>> pathsByName, Set<String> addresses) {
		UserPrincipal principal = new UserPrincipal(sender.userId(), TenantId.SELF_HOST, "session-1", Set.of());
		return TenantTasks.call(tenantRunner, TenantId.SELF_HOST,
				() -> facts.factsOf(principal, workflowKey, pathsByName, addresses));
	}

	/** Puts the login of the OpenCelium user with the role into the security context, as a request has it. */
	private static void logIn(LoggedInUser user, String role) {
		SecurityContextHolder.getContext()
			.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(user.userId(), null,
					List.of(new SimpleGrantedAuthority(Roles.authorityOf(role)))));
	}

	private static Set<ReferencePath> paths(String... texts) {
		return Arrays.stream(texts).map(GlobalVariableFactsTest::path).collect(Collectors.toSet());
	}

	/** The path as the reader of a reference gives it to the check of a workflow. */
	private static ReferencePath path(String text) {
		WorkflowReference.Part reference = WorkflowReference.readText("{#global.limit." + text + "}").iterator().next();
		return ((GlobalParam) ((Found) reference).reference()).path();
	}

	/** @param value the JSON text of the value */
	private Made make(LoggedInUser owner, String value) {
		String name = GlobalVariableRequests.aName();
		return new Made(name, GlobalVariableRequests.keyOf(GlobalVariableRequests.make(mvc, owner.sessionJwt(),
				GlobalVariableRequests.body(name, value).toString())));
	}

	private Made makeSecret(LoggedInUser owner) {
		return makeSecret(owner, "https://chat.example.com");
	}

	private Made makeSecret(LoggedInUser owner, String... addresses) {
		String name = GlobalVariableRequests.aName();
		return new Made(name,
				GlobalVariableRequests.keyOf(GlobalVariableRequests.make(mvc, owner.sessionJwt(), GlobalVariableRequests
					.secretBody(name, "Key-" + UUID.randomUUID(), addresses)
					.toString())));
	}

	/** Makes a workflow without a reference, and gives its workflow key. */
	private String makeWorkflow(LoggedInUser owner, String name) {
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(),
				WorkflowFixture.withRequestBody(name, "\"No reference\"")));
	}

	/** Gives the new global variable, which has the revision number 1, a workflow limit with only the workflow. */
	private void limitTo(LoggedInUser owner, Made variable, String workflowKey) {
		assertThat(GlobalVariableRequests.change(mvc, owner.sessionJwt(), variable.key(), "\"1\"",
				GlobalVariableRequests.limitChange(workflowKey)))
			.as("the change of the workflow limit").hasStatusOk();
	}

	private void share(LoggedInUser owner, Made variable, String entry) {
		assertThat(GlobalVariableRequests.share(mvc, owner.sessionJwt(), variable.key(), entry)).as("the share")
			.hasStatusOk();
	}

	private String entryFor(LoggedInUser user, String level) {
		return InvokerRequests.shareBody(LoginRequests.usernameOf(mongo, user), level);
	}

	private StoredGlobalVariables storage() {
		return new StoredGlobalVariables(mongo, tenantRunner, secrets);
	}

	private LoggedInUser aMember() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	/** A global variable of a make: the name in a reference, and the key in the path of an endpoint. */
	private record Made(String name, String key) {

	}

}
