package io.opencelium.core.variables.store;

import java.lang.ref.WeakReference;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.stream.IntStream;

import org.bson.Document;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.testsupport.GlobalVariableRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.MongoIntegrationTest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;

/**
 * The list of the global variables keeps no large value while it reads the next ones. An entry leaves out a large value,
 * but an OpenCelium user can have so many large values that all of them together would fill the memory of core.
 * <p>
 * The test takes the place of the read of the database: it gives the documents 1 after the other, and after each one it
 * examines if its value can leave the memory. The default admin of the setup lists, because it can use both lists.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class GlobalVariableListMemoryTest {

	private static final int VARIABLES = 5;

	/** The most requests for a garbage collection before the test says that something holds the value. */
	private static final int COLLECTIONS = 20;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, GlobalVariableListMemoryTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@MockitoSpyBean
	TenantDocuments documents;

	@ParameterizedTest(name = "all={0}")
	@ValueSource(booleans = { false, true })
	void listHoldsNoLargeValueOfAnEarlierGlobalVariableWhenItReadsTheNextOne(boolean all) {
		String adminJwt = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		String owner = ownerOf(GlobalVariableRequests.keyOf(GlobalVariableRequests.make(mvc, adminJwt,
				GlobalVariableRequests.body(GlobalVariableRequests.aName(), "5").toString())));
		List<String> names = IntStream.range(0, VARIABLES).mapToObj(number -> "team-" + number).toList();
		List<String> held = new ArrayList<>();
		doAnswer(call -> {
			Consumer<GlobalVariableDocument> action = call.getArgument(2);
			for (String name : names) {
				WeakReference<Object> value = giveAVariable(action, owner, name);
				if (!leavesTheMemory(value)) {
					held.add(name);
				}
			}
			return null;
		}).when(documents).forEach(eq(GlobalVariableDocument.class), any(), any());

		MvcTestResult list = all ? GlobalVariableRequests.listAll(mvc, adminJwt)
				: GlobalVariableRequests.list(mvc, adminJwt);

		assertThat(list).as("the list").hasStatusOk();
		assertThat(GlobalVariableRequests.json(LoginRequests.bodyOf(list)).valueStream().toList()).as("the entries")
			.noneMatch(entry -> entry.has("value"))
			.extracting((JsonNode entry) -> entry.get("name").stringValue())
			.containsExactlyElementsOf(names);
		assertThat(held).as("the global variables whose value stays in memory").isEmpty();
	}

	/**
	 * Gives the action a global variable whose value is 1 text that is too large for a list. A method of its own, so that
	 * no variable of the test holds the text.
	 *
	 * @return the text
	 */
	private static WeakReference<Object> giveAVariable(Consumer<GlobalVariableDocument> action, String owner,
			String name) {
		String text = "x".repeat(2 * GlobalVariableService.LISTED_VALUE_MAX_BYTES);
		action.accept(new GlobalVariableDocument("key-of-" + name, TenantId.SELF_HOST.value(), owner, name,
				GlobalVariableDocument.nameKeyOf(name), text, null, null, null, null, null, null, 1));
		return new WeakReference<>(text);
	}

	private static boolean leavesTheMemory(WeakReference<Object> value) {
		for (int i = 0; i < COLLECTIONS && !value.refersTo(null); i++) {
			System.gc();
		}
		return value.refersTo(null);
	}

	/** The ID of the OpenCelium user who owns the global variable with the key. */
	private String ownerOf(String key) {
		Document stored = mongo.getCollection(GlobalVariableRequests.COLLECTION).find(new Document("_id", key)).first();
		assertThat(stored).as("the stored global variable").isNotNull();
		return stored.getString("owner");
	}

}
