package io.opencelium.core.invoker.store;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import com.jayway.jsonpath.JsonPath;
import org.bson.Document;
import org.json.JSONException;
import org.junit.jupiter.api.BeforeEach;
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
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.InvokerChanges;
import io.opencelium.core.testsupport.InvokerRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.assertion.InvokerFileAssertions;
import io.opencelium.core.testsupport.fixture.InvokerFiles;

import static org.assertj.core.api.Assertions.assertThat;

@MongoIntegrationTest
@AutoConfigureMockMvc
class InvokerRefusalRulesIntegrationTest {

	private static final String WITHOUT_ITS_TEXT = InvokerFiles.withRefusalRules(InvokerFiles.example(),
			"<response status=\"200\"/>");

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, InvokerRefusalRulesIntegrationTest.class, () -> dataDir);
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

	@BeforeEach
	void anOwner() {
		owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	@Test
	void uploadReadAndDownloadGiveTheRefusalRulesWhenTheFileHasRefusalRules() throws JSONException {
		String key = InvokerChanges.upload(mvc, owner, "refusal-desk.xml", InvokerFiles.refusalRules());

		InvokerChanges.Read read = InvokerChanges.read(mvc, owner, key);
		MvcTestResult download = InvokerRequests.download(mvc, owner.sessionJwt(), key);

		JSONAssert.assertEquals(InvokerFiles.refusalRulesJsonForm(), read.body(), JSONCompareMode.STRICT_ORDER);
		assertThat(download).as("the download").hasStatusOk();
		InvokerFileAssertions.assertEqualContent("the download",
				InvokerFiles.refusalRules().getBytes(StandardCharsets.UTF_8),
				download.getResponse().getContentAsByteArray());
	}

	@Test
	void checkGivesInvalidRefusalRuleOnlyWhenTheRuleFor200HasNoText() {
		MvcTestResult incorrect = InvokerRequests.check(mvc, owner.sessionJwt(), WITHOUT_ITS_TEXT);
		MvcTestResult correct = InvokerRequests.check(mvc, owner.sessionJwt(), InvokerFiles.refusalRules());

		assertThat(incorrect).as("the check without the text").hasStatusOk();
		assertThat(incorrect).bodyJson().extractingPath("$.valid").isEqualTo(false);
		assertThat(JsonPath.<List<Map<String, Object>>>read(LoginRequests.bodyOf(incorrect), "$.errors"))
			.as("the errors")
			.singleElement()
			.satisfies(error -> {
				assertThat(error).containsEntry("line", 8).containsEntry("code", "invalid-refusal-rule");
				assertThat(error.get("message")).asString().as("the message").isNotBlank();
			});
		assertThat(correct).as("the check with the text").hasStatusOk();
		assertThat(correct).bodyJson().extractingPath("$.valid").isEqualTo(true);
	}

	@Test
	void uploadKeepsNothingWhenTheRuleFor200HasNoText() {
		MvcTestResult upload = InvokerRequests.upload(mvc, owner.sessionJwt(),
				InvokerRequests.xmlFile("desk.xml", WITHOUT_ITS_TEXT));

		assertThat(upload).as("the upload").hasStatusOk();
		assertThat(upload).bodyJson().extractingPath("$[0].result").isEqualTo("invalid");
		assertThat(upload).bodyJson().extractingPath("$[0].errors[*].code").asArray()
			.containsExactly("invalid-refusal-rule");
		assertThat(mongo.getCollection("invokers").countDocuments(new Document("owner", owner.userId())))
			.as("the invokers of the owner")
			.isZero();
	}

	@Test
	void changeKeepsTheNewRefusalRulesWhenTheJsonFormHasOtherRules() {
		String key = InvokerChanges.upload(mvc, owner, "refusal-desk.xml", InvokerFiles.refusalRules());
		InvokerChanges.Read before = InvokerChanges.read(mvc, owner, key);
		ObjectNode jsonForm = InvokerChanges.jsonOf(before.body());
		jsonForm.putArray("tooManyRequests").addObject().put("status", "429").put("contains", "slow down");

		MvcTestResult change = InvokerRequests.change(mvc, owner.sessionJwt(), key, before.etag(), jsonForm.toString());

		assertThat(change).as("the change").hasStatusOk();
		assertThat(JsonPath.<List<Map<String, String>>>read(InvokerChanges.read(mvc, owner, key).body(),
				"$.tooManyRequests"))
			.containsExactly(Map.of("status", "429", "contains", "slow down"));
	}

	@Test
	void changeGivesInvalidRefusalRuleAndKeepsTheRulesWhenARuleOfTheJsonFormHasAnIncorrectStatusCode()
			throws JSONException {
		String key = InvokerChanges.upload(mvc, owner, "refusal-desk.xml", InvokerFiles.refusalRules());
		InvokerChanges.Read before = InvokerChanges.read(mvc, owner, key);
		ObjectNode jsonForm = InvokerChanges.jsonOf(before.body());
		((ObjectNode) ((ArrayNode) jsonForm.get("tooManyRequests")).get(1)).put("status", "302");

		MvcTestResult change = InvokerRequests.change(mvc, owner.sessionJwt(), key, before.etag(), jsonForm.toString());

		LoginRequests.assertProblem(change, HttpStatus.BAD_REQUEST, "invalid-invoker");
		assertThat(JsonPath.<List<Map<String, Object>>>read(LoginRequests.bodyOf(change), "$.errors"))
			.as("the errors")
			.singleElement()
			.satisfies(error -> {
				assertThat(error).containsEntry("code", "invalid-refusal-rule");
				assertThat(error.get("path")).asString().startsWith("$.tooManyRequests[1]");
			});
		InvokerChanges.assertUnchanged(mvc, owner, key, before);
	}

}
