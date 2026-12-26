package io.opencelium.core.variables.facts;

import java.lang.ref.WeakReference;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.GlobalVariableRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.StoredGlobalVariables;
import io.opencelium.core.testsupport.TenantTasks;
import io.opencelium.execution.reference.ReferencePath;
import io.opencelium.execution.reference.WorkflowReference;
import io.opencelium.execution.reference.WorkflowReference.Found;
import io.opencelium.execution.reference.WorkflowReference.GlobalParam;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;

/**
 * The check of a workflow holds the value and the stored addresses of 1 global variable at a time. A workflow can name
 * thousands of global variables with a large value or with many long addresses, so all of them together would fill the
 * memory of core.
 * <p>
 * The test takes the place of the read of the database: it gives the documents 1 after the other, and before each one it
 * examines if the value of the document before it can leave the memory.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class GlobalVariableFactsMemoryTest {

	private static final int VARIABLES = 5;

	/** The only address in the question of the check. */
	private static final String NODE_ADDRESS = "https://chat.example.com:443";

	/** The most requests for a garbage collection before the test says that something holds the value. */
	private static final int COLLECTIONS = 20;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, GlobalVariableFactsMemoryTest.class, () -> dataDir);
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
	SecretProvider secrets;

	@MockitoSpyBean
	TenantDocuments documents;

	@Test
	void factsOfHoldsNoValueOfAnEarlierGlobalVariableWhenItReadsTheNextOne() {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String key = GlobalVariableRequests.keyOf(GlobalVariableRequests.make(mvc, owner.sessionJwt(),
				GlobalVariableRequests.body(GlobalVariableRequests.aName(), "[]").toString()));
		Document stored = new StoredGlobalVariables(mongo, tenantRunner, secrets).variable(key);
		List<String> names = IntStream.range(0, VARIABLES).mapToObj(number -> "team-" + number).toList();
		List<String> held = new ArrayList<>();
		doAnswer(call -> {
			Consumer<Document> action = call.getArgument(2);
			for (String name : names) {
				WeakReference<Object> value = giveAVariable(action, stored, name);
				if (!leavesTheMemory(value)) {
					held.add(name);
				}
			}
			return null;
		}).when(documents).forEachFields(any(), any(), any(), any(String[].class));

		Map<String, VariableFacts> given = factsOf(owner, names);

		assertThat(held).as("the global variables whose value stays in memory after their examination").isEmpty();
		assertThat(given).as("the facts").containsOnlyKeys(names).allSatisfy((_, found) -> assertThat(found)
			.isEqualTo(new VariableFacts(true, true, false, Set.of(path("$[1]")))));
	}

	/** The workflow asks for 1 of the 2 addresses. The facts give it, but they hold the text of the question. */
	@Test
	void factsOfHoldsNoStoredAddressOfAnEarlierSecretWhenItReadsTheNextOne() {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String key = GlobalVariableRequests.keyOf(GlobalVariableRequests.make(mvc, owner.sessionJwt(),
				GlobalVariableRequests.secretBody(GlobalVariableRequests.aName(), "Key-1", "https://chat.example.com")
					.toString()));
		Document stored = new StoredGlobalVariables(mongo, tenantRunner, secrets).variable(key);
		List<String> names = IntStream.range(0, VARIABLES).mapToObj(number -> "token-" + number).toList();
		List<String> held = new ArrayList<>();
		doAnswer(call -> {
			Consumer<Document> action = call.getArgument(2);
			for (String name : names) {
				List<WeakReference<Object>> addresses = giveASecret(action, stored, name);
				if (!addresses.stream().allMatch(GlobalVariableFactsMemoryTest::leavesTheMemory)) {
					held.add(name);
				}
			}
			return null;
		}).when(documents).forEachFields(any(), any(), any(), any(String[].class));

		Map<String, VariableFacts> given = factsOf(owner, names);

		assertThat(held).as("the secrets with a stored address that stays in memory after their examination").isEmpty();
		assertThat(given).as("the facts").containsOnlyKeys(names).allSatisfy(
				(_, found) -> assertThat(found.addresses()).containsExactly(NODE_ADDRESS));
	}

	/**
	 * Gives the action a secret global variable with 2 addresses: {@link #NODE_ADDRESS} and one that no node has. Each is
	 * a text of its own, as a read of the database gives it. A method of its own, so that no variable of the test holds
	 * the addresses.
	 *
	 * @return the addresses
	 */
	private static List<WeakReference<Object>> giveASecret(Consumer<Document> action, Document stored, String name) {
		String ofTheNode = String.valueOf(NODE_ADDRESS.toCharArray());
		String ofNoNode = "https://" + name + ".example.com:443";
		action.accept(new Document(stored).append("_id", name)
			.append("name", name)
			.append("addresses", List.of(ofTheNode, ofNoNode)));
		return List.of(new WeakReference<>(ofTheNode), new WeakReference<>(ofNoNode));
	}

	/**
	 * Gives the action a global variable whose value is a list with 1 text. The stored form of the value and its JSON form
	 * hold the same text, so the text stays in memory while one of them does. A method of its own, so that no variable
	 * of the test holds the text.
	 *
	 * @return the text
	 */
	private static WeakReference<Object> giveAVariable(Consumer<Document> action, Document stored, String name) {
		String text = "Support of " + name;
		action.accept(new Document(stored).append("_id", name).append("name", name).append("value", List.of(text)));
		return new WeakReference<>(text);
	}

	private static boolean leavesTheMemory(WeakReference<Object> value) {
		for (int i = 0; i < COLLECTIONS && !value.refersTo(null); i++) {
			System.gc();
		}
		return value.refersTo(null);
	}

	/** The facts of each name for the sender, with a path that finds the text and a path that finds nothing. */
	private Map<String, VariableFacts> factsOf(LoggedInUser sender, List<String> names) {
		UserPrincipal principal = new UserPrincipal(sender.userId(), TenantId.SELF_HOST, "session-1", Set.of());
		Map<String, Set<ReferencePath>> pathsByName = names.stream()
			.collect(Collectors.toMap(name -> name, _ -> Set.of(path("$[0]"), path("$[1]"))));
		return TenantTasks.call(tenantRunner, TenantId.SELF_HOST,
				() -> facts.factsOf(principal, null, pathsByName, Set.of(NODE_ADDRESS)));
	}

	/** The path as the reader of a reference gives it to the check of a workflow. */
	private static ReferencePath path(String text) {
		WorkflowReference.Part reference = WorkflowReference.readText("{#global.team." + text + "}").iterator().next();
		return ((GlobalParam) ((Found) reference).reference()).path();
	}

}
