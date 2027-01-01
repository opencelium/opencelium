package io.opencelium.core.workflow.template;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.ConnectorRequests;
import io.opencelium.core.testsupport.GlobalVariableRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.WorkflowTemplateRequests;
import io.opencelium.core.testsupport.fixture.SampleTemplateFiles;

import static org.assertj.core.api.Assertions.assertThat;

@MongoIntegrationTest
@AutoConfigureMockMvc
class LegacyTemplateUseIntegrationTest {

	private static final Pattern GLOBAL_VARIABLE = Pattern.compile("\\{#global\\.([A-Za-z0-9_-]+)");

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, LegacyTemplateUseIntegrationTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	@Test
	void useGivesAWorkflowWithTheExpectedNodesWhenEachPlaceOfASampleFileHasAConnector() {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String invoker = ConnectorRequests.uploadTheConnectorDesk(mvc, owner);
		List<String> samples = SampleTemplateFiles.names();
		List<String> globalVariables = samples.stream()
			.flatMap(sample -> GLOBAL_VARIABLE.matcher(SampleTemplateFiles.expected(sample)).results())
			.map(found -> found.group(1))
			.distinct()
			.toList();
		assertThat(globalVariables).as("the global variables of the sample files").isNotEmpty();
		globalVariables.forEach(name -> {
			String body = GlobalVariableRequests.body(name, "{ \"max\": 50, \"channel\": \"a\" }").toString();
			GlobalVariableRequests.keyOf(GlobalVariableRequests.make(mvc, owner.sessionJwt(), body));
		});

		assertThat(samples).allSatisfy(sample -> {
			Map<String, Object> expected = WorkflowRequests.fieldsOf(SampleTemplateFiles.expected(sample));
			Map<String, String> connectors = new LinkedHashMap<>();
			objectOf(expected.get("connectors")).keySet()
				.forEach(place -> connectors.put(place,
						ConnectorRequests.makeFromTheConnectorDesk(mvc, owner, invoker, sample + " " + place)));
			MvcTestResult upload = WorkflowTemplateRequests.upload(mvc, owner.sessionJwt(),
					SampleTemplateFiles.old(sample));

			MvcTestResult use = WorkflowTemplateRequests.use(mvc, owner.sessionJwt(),
					WorkflowTemplateRequests.keyOf(upload),
					WorkflowTemplateRequests.useBody("Workflow of " + sample, connectors).toString());

			WorkflowRequests.keyOf(use);
			assertThat(WorkflowRequests.fieldsOf(use)).as("the workflow").containsEntry("draft",
					withConnectors(objectOf(expected.get("draft")), connectors));
		});
	}

	private static Map<String, Object> withConnectors(Map<String, Object> draft, Map<String, String> connectors) {
		objectOf(draft.get("nodes")).values()
			.stream()
			.map(LegacyTemplateUseIntegrationTest::objectOf)
			.filter(node -> node.containsKey("connector"))
			.forEach(node -> node.put("connector", connectors.get((String) node.get("connector"))));
		return draft;
	}

	@SuppressWarnings("unchecked")
	private static Map<String, Object> objectOf(Object value) {
		assertThat(value).isInstanceOf(Map.class);
		return (Map<String, Object>) value;
	}

}
