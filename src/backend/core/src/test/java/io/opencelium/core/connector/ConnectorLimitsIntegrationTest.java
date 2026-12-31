package io.opencelium.core.connector;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.jayway.jsonpath.JsonPath;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.ConnectorRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.StoredGlobalVariables;

import static org.assertj.core.api.Assertions.assertThat;

@MongoIntegrationTest
@AutoConfigureMockMvc
class ConnectorLimitsIntegrationTest {

	private static final String LIMITS = """
			{ "maxParallelRequests": 5, "pace": { "requests": 60, "seconds": 60 } }""";

	private static final String BROKEN_LIMITS = """
			{ "pace": { "requests": 60 } } | limits.pace.seconds        | missing-field
			{ "maxParallelRequests": 101 } | limits.maxParallelRequests | outside-limits
			""";

	private static final JsonMapper JSON = JsonMapper.builder().build();

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, ConnectorLimitsIntegrationTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	private LoggedInUser owner;

	private String invokerKey;

	@BeforeEach
	void anOwnerWithAnInvoker() {
		owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		invokerKey = ConnectorRequests.uploadTheConnectorDesk(mvc, owner);
	}

	@Test
	void makeAndReadGiveTheLimitsWhenTheBodyHasLimits() {
		MvcTestResult make = make(LIMITS);

		String key = ConnectorRequests.keyOf(make);
		assertLimits("the make", make, 5, Map.of("requests", 60, "seconds", 60));
		assertLimits("the read", read(key), 5, Map.of("requests", 60, "seconds", 60));
	}

	@Test
	void makeAndReadGiveNullInPaceWhenTheBodyHasOnlyMaxParallelRequests() {
		MvcTestResult make = make("{ \"maxParallelRequests\": 5 }");

		String key = ConnectorRequests.keyOf(make);
		assertLimits("the make", make, 5, null);
		assertLimits("the read", read(key), 5, null);
	}

	@Test
	void readGivesNullInLimitsWhenTheConnectorHasNoLimits() {
		String key = ConnectorRequests.makeFromTheConnectorDesk(mvc, owner, invokerKey, "Desk Prod");

		assertNoLimits("the read", read(key));
	}

	@Test
	void changeReplacesTheFullFieldWhenTheBodyHasOnlyAPace() {
		String key = ConnectorRequests.keyOf(make(LIMITS));

		MvcTestResult change = changeLimits(key, """
				{ "pace": { "requests": 10, "seconds": 1 } }""");

		assertThat(change).as("the change").hasStatusOk();
		assertLimits("the change", change, null, Map.of("requests", 10, "seconds", 1));
		assertLimits("the read", read(key), null, Map.of("requests", 10, "seconds", 1));
	}

	@Test
	void changeRemovesTheLimitsWhenTheBodyGivesNull() {
		String key = ConnectorRequests.keyOf(make(LIMITS));

		MvcTestResult change = changeLimits(key, "null");

		assertThat(change).as("the change").hasStatusOk();
		assertNoLimits("the change", change);
		assertNoLimits("the read", read(key));
	}

	@Test
	void changeKeepsTheLimitsWhenTheBodyHasOnlyTheNameOrAValue() {
		String key = ConnectorRequests.keyOf(make(LIMITS));

		MvcTestResult nameChange = changeFields(key, "{\"name\": \"Desk Test\"}");
		MvcTestResult valueChange = ConnectorRequests.changeValues(mvc, owner, key,
				"{\"values\": {\"team\": \"red\"}}");

		assertThat(nameChange).as("the change of the name").hasStatusOk();
		assertThat(valueChange).as("the change of a value").hasStatusOk();
		assertLimits("the change of the name", nameChange, 5, Map.of("requests", 60, "seconds", 60));
		assertLimits("the change of a value", valueChange, 5, Map.of("requests", 60, "seconds", 60));
		assertLimits("the read", read(key), 5, Map.of("requests", 60, "seconds", 60));
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', textBlock = BROKEN_LIMITS)
	void makeGivesStatus400AndKeepsNothingWhenTheLimitsBreakARule(String limits, String field, String problem) {
		long secretsBefore = secrets();

		MvcTestResult make = make(limits);

		assertRefusesOnlyTheField(make, field, problem);
		assertThat(mongo.getCollection("connectors").countDocuments(new Document("owner", owner.userId())))
			.as("the connectors of the owner").isZero();
		assertThat(secrets()).as("the number of the secrets").isEqualTo(secretsBefore);
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', textBlock = BROKEN_LIMITS)
	void changeGivesStatus400AndKeepsTheConnectorAsItIsWhenTheLimitsBreakARule(String limits, String field,
			String problem) {
		String key = ConnectorRequests.keyOf(make(LIMITS));
		MvcTestResult before = read(key);

		MvcTestResult change = changeLimits(key, limits);

		assertRefusesOnlyTheField(change, field, problem);
		MvcTestResult after = read(key);
		assertThat(LoginRequests.bodyOf(after)).as("the read").isEqualTo(LoginRequests.bodyOf(before));
		assertThat(ConnectorRequests.etagOf(after)).as("the header ETag").isEqualTo(ConnectorRequests.etagOf(before));
	}

	private MvcTestResult make(String limits) {
		ObjectNode body = ConnectorRequests.body("Desk Prod", invokerKey, Map.of("apiKey", "Key-" + UUID.randomUUID()));
		body.set("limits", JSON.readTree(limits));
		return ConnectorRequests.make(mvc, owner.sessionJwt(), body.toString());
	}

	private MvcTestResult changeLimits(String key, String limits) {
		return changeFields(key, "{\"limits\": " + limits + "}");
	}

	private MvcTestResult changeFields(String key, String body) {
		return ConnectorRequests.changeFields(mvc, owner.sessionJwt(), key, ConnectorRequests.etagOf(read(key)), body);
	}

	private MvcTestResult read(String key) {
		MvcTestResult read = ConnectorRequests.read(mvc, owner.sessionJwt(), key);
		assertThat(read).as("the read of the connector").hasStatusOk();
		return read;
	}

	private long secrets() {
		return mongo.getCollection(StoredGlobalVariables.SECRETS_COLLECTION).countDocuments();
	}

	private static void assertLimits(String description, MvcTestResult response, Integer maxParallelRequests,
			Map<String, Integer> pace) {
		Map<String, Object> expected = new HashMap<>();
		expected.put("maxParallelRequests", maxParallelRequests);
		expected.put("pace", pace);
		Map<String, Object> limits = JsonPath.read(LoginRequests.bodyOf(response), "$.limits");
		assertThat(limits).as("limits of %s", description).isEqualTo(expected);
	}

	private static void assertNoLimits(String description, MvcTestResult response) {
		Map<String, Object> body = JsonPath.read(LoginRequests.bodyOf(response), "$");
		assertThat(body).as("the body of %s", description).containsEntry("limits", null);
	}

	private static void assertRefusesOnlyTheField(MvcTestResult response, String field, String problem) {
		LoginRequests.assertProblem(response, HttpStatus.BAD_REQUEST, "invalid-connector");
		List<Map<String, String>> errors = JsonPath.read(LoginRequests.bodyOf(response), "$.errors");
		assertThat(errors).as("the errors of the response")
			.containsExactly(Map.of("field", field, "problem", problem));
	}

}
