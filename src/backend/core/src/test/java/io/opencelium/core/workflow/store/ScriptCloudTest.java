package io.opencelium.core.workflow.store;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import com.mongodb.ConnectionString;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ApplicationContext;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.authz.Roles;
import io.opencelium.core.config.mongo.MongoConnection;
import io.opencelium.core.config.mongo.MongoConnectionResolver;
import io.opencelium.core.secrets.keys.TokenSignature;
import io.opencelium.core.testsupport.CloudStart;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fixture.SessionJwtFixture;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;
import io.opencelium.execution.script.ScriptEngine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * In the cloud mode, core has no script engine, because QuickJS in the process of core must not give a tenant a path to the
 * secrets of another tenant. The installation of the test has no script service. So a make and the check endpoint give the
 * error {@code script-service-missing} for a new script, also for correct code. The session JWT comes from the fixture,
 * because the cloud mode has no login of core. The cloud mode knows no database of a tenant yet, so the test gives the
 * tenant the database of the test class.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class ScriptCloudTest {

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		CloudStart.register(registry, ScriptCloudTest.class, () -> dataDir);
	}

	@TestBean
	MongoConnectionResolver mongoConnectionResolver;

	static MongoConnectionResolver mongoConnectionResolver() {
		var uri = new ConnectionString(LocalMongo.uriFor(ScriptCloudTest.class));
		var database = new MongoConnection(uri, LocalMongo.databaseFor(ScriptCloudTest.class));
		return _ -> database;
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	TokenSignature signature;

	@Autowired
	ApplicationContext context;

	@ParameterizedTest(name = "{0}")
	@MethodSource("scripts")
	void checkAndMakeGiveScriptServiceMissingWhenTheCloudModeGetsAScript(String form, String alias, String node) {
		String member = SessionJwtFixture.sessionJwt(signature, TenantId.of("tenant-a"), Set.of(Roles.MEMBER));
		String workflow = WorkflowFixture.withNode(alias, node).toString();

		MvcTestResult check = WorkflowRequests.check(mvc, member, workflow);
		MvcTestResult make = WorkflowRequests.make(mvc, member, workflow);

		assertThat(check).as("the check").hasStatusOk();
		assertServiceMissing(check, alias);
		LoginRequests.assertProblem(make, HttpStatus.BAD_REQUEST, "invalid-workflow");
		assertServiceMissing(make, alias);
		assertThat(context.getBeanNamesForType(ScriptEngine.class)).as("the script engines of core").isEmpty();
	}

	static Stream<Arguments> scripts() {
		return Stream.of(arguments("a script node", "script_1", "{ \"type\": \"script\", \"code\": \"return 5;\" }"),
				arguments("a script that gives a value of a body", "request_1", """
						{ "type": "request", "method": "POST", "url": "https://api.example.com/reports", "request": {
						  "body": { "Phone": { "$oc_script": { "code": "return 5;" } } } } }
						"""));
	}

	/** Asserts that the response has only this error, for the node with the alias. */
	private static void assertServiceMissing(MvcTestResult response, String alias) {
		assertThat((List<?>) WorkflowRequests.fieldsOf(response).get("errors")).as("the errors").singleElement()
			.satisfies(error -> assertThat((Map<?, ?>) error).returns(alias, fields -> fields.get("alias"))
				.returns("script-service-missing", fields -> fields.get("code"))
				.returns(null, fields -> fields.get("line")));
	}

}
