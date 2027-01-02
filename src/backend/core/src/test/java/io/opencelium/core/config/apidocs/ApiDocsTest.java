package io.opencelium.core.config.apidocs;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import io.opencelium.core.config.ApiPath;
import io.opencelium.core.invoker.model.InvokerConfig;
import io.opencelium.core.setup.steps.SetupContext;
import io.opencelium.core.testsupport.InvokerRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.OpenApiDescriptionCheck;
import io.opencelium.core.testsupport.fixture.InvokerFiles;
import io.opencelium.core.testsupport.fixture.TokenFixture;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * With the API documentation on, core gives the OpenAPI document and the Swagger UI without a token. The OpenAPI
 * document describes each endpoint of core with each mandatory item, names the token and the permission rule of each
 * endpoint and the error codes of each status code, and holds no secret and no stored data. The test of the mandatory
 * items is the build check: it names each missing item.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class ApiDocsTest {

	private static final String DOCS = "/api/docs";

	private static final String CALL_PATH = "/api/webhooks/{key}/call";

	private static final String LINK_PATH = CALL_PATH + "/{accessKey}";

	private static final String ACCESS_KEY_HEADER = "X-Webhook-Access-Key";

	private static final String EACH_CAUSE = ": credential, refused, xml-response, xml-request, global-variable-write,"
			+ " other-language, unknown-source, unknown-round, two-lists, dates, condition, list, code, jump, webhook-step,"
			+ " unknown-step or other.";

	private static final JsonMapper JSON = JsonMapper.builder().build();

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, ApiDocsTest.class, () -> dataDir);
		registry.add("springdoc.api-docs.enabled", () -> "true");
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	@Qualifier("requestMappingHandlerMapping")
	RequestMappingHandlerMapping endpoints;

	@Test
	void theOpenApiDocumentHasEachMandatoryItemOfEachEndpoint() {
		List<String> missing = OpenApiDescriptionCheck.missingItems(document());

		assertThat(missing).as("the mandatory items that the OpenAPI document lacks").isEmpty();
	}

	@Test
	void eachEndpointOfCoreIsInTheOpenApiDocument() {
		JsonNode paths = document().path("paths");
		List<String> absent = new ArrayList<>();
		for (RequestMappingInfo mapping : endpoints.getHandlerMethods().keySet()) {
			for (String path : mapping.getPatternValues()) {
				if (!path.startsWith(ApiPath.PREFIX + "/") || path.startsWith(DOCS)) {
					continue;
				}
				for (RequestMethod method : mapping.getMethodsCondition().getMethods()) {
					if (!paths.path(path).has(method.name().toLowerCase(Locale.ROOT))) {
						absent.add(method + " " + path);
					}
				}
			}
		}

		assertThat(absent).as("the endpoints that are not in the OpenAPI document").isEmpty();
	}

	@Test
	void theOpenApiDocumentNamesTheTokenOfEachEndpoint() {
		JsonNode paths = document().path("paths");

		assertThat(security(paths, "post", "/api/auth")).isEmpty();
		assertThat(security(paths, "post", "/api/auth/totp/login")).isEmpty();
		assertThat(security(paths, "get", "/api/auth/oidc/providers")).isEmpty();
		assertThat(security(paths, "get", "/api/auth/oidc/{providerId}/login")).isEmpty();
		assertThat(security(paths, "get", "/api/auth/oidc/{providerId}/callback")).isEmpty();
		assertThat(security(paths, "post", "/api/auth/login-code")).containsExactly("loginCode");
		assertThat(security(paths, "post", "/api/auth/refresh")).containsExactly("refreshToken");
		assertThat(security(paths, "post", "/api/auth/logout")).containsExactly("refreshToken");
		assertThat(security(paths, "get", "/api/auth/me")).containsExactly("sessionJwt");
		assertThat(security(paths, "put", "/api/invokers/{key}")).containsExactly("sessionJwt");
		assertThat(document().path("components").path("securitySchemes").propertyNames())
			.containsExactlyInAnyOrder("sessionJwt", "refreshToken", "loginCode");
	}

	@Test
	void theOpenApiDocumentHasOnlyTheMethodsOfACallOfAWebhookAndNamesNoTokenForThem() {
		JsonNode paths = document().path("paths");

		assertThat(paths.path(CALL_PATH).propertyNames()).as("the methods of " + CALL_PATH).containsExactly("post");
		assertThat(paths.path(LINK_PATH).propertyNames()).as("the methods of " + LINK_PATH)
			.containsExactlyInAnyOrder("get", "post");
		assertThat(security(paths, "post", CALL_PATH)).isEmpty();
		assertThat(security(paths, "post", LINK_PATH)).isEmpty();
		assertThat(security(paths, "get", LINK_PATH)).isEmpty();
	}

	@Test
	void theOpenApiDocumentNamesTheRefusalOfAMultipartBodyInEachCallOfAWebhook() {
		JsonNode paths = document().path("paths");

		for (JsonNode call : List.of(paths.path(CALL_PATH).path("post"), paths.path(LINK_PATH).path("post"),
				paths.path(LINK_PATH).path("get"))) {
			assertThat(call.path("responses").path("415").path("description").asString())
				.contains("unsupported-media-type");
		}
	}

	@Test
	void theOpenApiDocumentNamesTheHeaderOfTheAccessKeyInTheCallOfAWebhookWithoutTheAccessKeyInTheLink() {
		assertThat(descriptionAndParametersOf("post", CALL_PATH)).contains(ACCESS_KEY_HEADER);
	}

	@Test
	void theOpenApiDocumentNamesTheSignatureAndHasAnOptionalAccessKeyInTheCallOfAWebhookWithoutTheAccessKeyInTheLink() {
		JsonNode call = document().path("paths").path(CALL_PATH).path("post");
		List<Boolean> required = new ArrayList<>();
		for (JsonNode parameter : call.path("parameters")) {
			if (parameter.path("name").asString().equals(ACCESS_KEY_HEADER)) {
				required.add(parameter.path("required").asBoolean(false));
			}
		}

		assertThat(required).as("the header " + ACCESS_KEY_HEADER + " is required").containsExactly(false);
		assertThat(call.path("description").asString()).as("the description of the call").containsIgnoringCase("signature");
	}

	@Test
	void theOpenApiDocumentNamesTheHeaderOfTheAccessKeyInTheDescriptionOfTheCallForm() {
		JsonNode schemas = document().path("components").path("schemas");

		for (String schema : List.of("WebhookMake", "Webhook")) {
			assertThat(schemas.path(schema).path("properties").path("callForm").path("description").asString())
				.as("the description of callForm in " + schema)
				.contains(ACCESS_KEY_HEADER, "POST");
		}
	}

	@Test
	void theOpenApiDocumentWarnsAboutTheAccessLogInEachCallOfAWebhookWithTheAccessKeyInTheLink() {
		for (String method : List.of("get", "post")) {
			assertThat(descriptionAndParametersOf(method, LINK_PATH)).as(method + " " + LINK_PATH)
				.containsIgnoringCase("access log");
		}
	}

	@Test
	void eachEndpointWithASessionJwtNamesTheAnswersToALockedAndToADeletedUser() {
		List<String> wrong = new ArrayList<>();
		for (Map.Entry<String, JsonNode> path : document().path("paths").properties()) {
			for (Map.Entry<String, JsonNode> method : path.getValue().properties()) {
				JsonNode security = method.getValue().path("security");
				JsonNode responses = method.getValue().path("responses");
				boolean named = responses.path("401").path("description").asString().contains("deleted")
						&& responses.path("403").path("description").asString().contains("access-denied")
						&& responses.path("403").path("description").asString().contains("is locked");
				if (!security.isEmpty() && security.get(0).has("sessionJwt") && !named) {
					wrong.add(method.getKey() + " " + path.getKey());
				}
			}
		}

		assertThat(wrong).as("the endpoints without one of the 2 answers").isEmpty();
	}

	@Test
	void theOpenApiDocumentNamesThePermissionRuleOfAnEndpointWithOne() {
		JsonNode settings = document().path("paths").path("/api/settings").path("get");

		assertThat(settings.path("security").get(0).path("sessionJwt").get(0).asString())
			.isEqualTo("installation admin");
		assertThat(settings.path("description").asString()).contains("Permission rule: installation admin.");
		assertThat(settings.path("responses").path("403").path("description").asString()).contains("access-denied");
	}

	@Test
	void theOpenApiDocumentNamesEachOfTheTwoPermissionRulesOfTheSettings() {
		JsonNode settings = document().path("paths").path("/api/settings");

		for (String method : List.of("get", "patch")) {
			JsonNode operation = settings.path(method);
			List<String> rules = new ArrayList<>();
			for (JsonNode requirement : operation.path("security")) {
				requirement.path("sessionJwt").forEach(rule -> rules.add(rule.asString()));
			}

			assertThat(rules).as("the permission rules of " + method + " /api/settings")
				.containsExactly("installation admin", "tenant admin with the stored sender");
			assertThat(operation.path("description").asString()).as("the description of " + method + " /api/settings")
				.contains("Permission rule: tenant admin with the stored sender.");
		}
	}

	@Test
	void theOpenApiDocumentNamesThePermissionRuleMemberOfEachMakeOfAnInvokerOrAConnector() {
		JsonNode paths = document().path("paths");

		for (String path : List.of("/api/invokers", "/api/connectors")) {
			JsonNode make = paths.path(path).path("post");
			List<String> rules = new ArrayList<>();
			for (JsonNode requirement : make.path("security")) {
				requirement.path("sessionJwt").forEach(rule -> rules.add(rule.asString()));
			}

			assertThat(rules).as("the permission rules of POST " + path).containsExactly("member");
			assertThat(make.path("description").asString()).as("the description of POST " + path)
				.contains("Permission rule: member.");
			assertThat(make.path("responses").path("403").path("description").asString())
				.as("the status code 403 of POST " + path)
				.contains("access-denied");
		}
	}

	@Test
	void theOpenApiDocumentNamesThePermissionRuleTenantAdminWithTheStoredSenderOfTheListAndTheMakeOfUsers() {
		JsonNode users = document().path("paths").path("/api/users");

		for (String method : List.of("get", "post")) {
			JsonNode operation = users.path(method);
			List<String> rules = new ArrayList<>();
			for (JsonNode requirement : operation.path("security")) {
				requirement.path("sessionJwt").forEach(rule -> rules.add(rule.asString()));
			}

			assertThat(rules).as("the permission rules of " + method + " /api/users")
				.containsExactly("tenant admin with the stored sender");
			assertThat(operation.path("description").asString()).as("the description of " + method + " /api/users")
				.contains("Permission rule: tenant admin with the stored sender.");
			assertThat(operation.path("responses").path("403").path("description").asString())
				.as("the status code 403 of " + method + " /api/users")
				.contains("access-denied");
		}
	}

	@Test
	void eachStatusCodeOfAnEndpointNamesItsErrorCodesAndHasTheErrorBody() {
		JsonNode responses = document().path("paths").path("/api/auth").path("post").path("responses");

		assertThat(responses.propertyNames()).containsExactlyInAnyOrder("200", "400", "401", "403", "409", "413", "415",
				"503");
		assertThat(responses.path("401").path("description").asString()).contains("invalid-credentials");
		assertThat(responses.path("409").path("description").asString()).contains("username-taken")
			.contains("email-taken");
		assertThat(responses.path("401").path("content").path(MediaType.APPLICATION_PROBLEM_JSON_VALUE).path("schema")
			.path("$ref").asString()).isEqualTo("#/components/schemas/Problem");
	}

	@Test
	void aStatusCodeWithoutABodyHasNoBodyFields() {
		JsonNode paths = document().path("paths");

		assertThat(paths.path("/api/auth/logout").path("post").path("responses").path("204").has("content")).isFalse();
		assertThat(paths.path("/api/auth/logout").path("post").path("responses").path("401").path("content")
			.isEmpty()).isTrue();
		assertThat(paths.path("/api/auth/me").path("get").path("responses").path("401").path("description").asString())
			.contains("session-ended")
			.contains("without a valid token");
	}

	@Test
	void eachErrorStatusCodeHasTheErrorBodyOrNoBody() {
		List<String> wrong = new ArrayList<>();
		for (Map.Entry<String, JsonNode> path : document().path("paths").properties()) {
			for (Map.Entry<String, JsonNode> method : path.getValue().properties()) {
				for (Map.Entry<String, JsonNode> response : method.getValue().path("responses").properties()) {
					JsonNode content = response.getValue().path("content");
					boolean error = Integer.parseInt(response.getKey()) >= 400;
					if (error && !content.isEmpty()
							&& !content.propertyNames().equals(Set.of(MediaType.APPLICATION_PROBLEM_JSON_VALUE))) {
						wrong.add(method.getKey() + " " + path.getKey() + " " + response.getKey());
					}
				}
			}
		}

		assertThat(wrong).as("the error status codes with another body than the error body").isEmpty();
	}

	@Test
	void theApiDocumentationNeedsNoTokenAndIgnoresAnInvalidOne() {
		String invalid = TokenFixture.resignedWithANewKey(LoginRequests.sessionJwtOfTheDefaultAdmin(mvc));

		assertThat(mvc.get().uri(DOCS).exchange()).hasStatusOk()
			.hasContentTypeCompatibleWith(MediaType.APPLICATION_JSON);
		assertThat(mvc.get().uri(DOCS + ".yaml").exchange()).hasStatusOk().bodyText().startsWith("openapi: 3.1.0");
		assertThat(mvc.get().uri(DOCS).header(HttpHeaders.AUTHORIZATION, "Bearer " + invalid).exchange())
			.hasStatusOk();
	}

	@Test
	void theSwaggerUiOpensWithoutATokenAndShowsTheOpenApiDocumentOfCore() {
		MvcTestResult ui = mvc.get().uri(DOCS + "/ui").exchange();
		assertThat(ui).hasStatus(HttpStatus.FOUND).headers()
			.hasValue(HttpHeaders.LOCATION, DOCS + "/swagger-ui/index.html");

		assertThat(mvc.get().uri(DOCS + "/swagger-ui/index.html").exchange()).hasStatusOk();
		MvcTestResult config = mvc.get().uri(DOCS + "/swagger-config").exchange();
		assertThat(config).hasStatusOk();
		assertThat(config).bodyJson().extractingPath("$.url").isEqualTo(DOCS);
		assertThat(config).bodyJson().extractingPath("$.validatorUrl").isEqualTo("none");
	}

	@Test
	void theSwaggerUiLoadsNoFileFromAnotherHost() {
		for (String file : List.of("/swagger-ui/index.html", "/swagger-ui/swagger-initializer.js")) {
			MvcTestResult page = mvc.get().uri(DOCS + file).exchange();

			assertThat(page).as(file).hasStatusOk();
			assertThat(page).as(file).bodyText().doesNotContain("http://").doesNotContain("https://")
				.doesNotContain("//cdn");
		}
	}

	@Test
	void aUrlParameterCannotSelectAnotherOpenApiDocument() {
		String other = "https://docs.example.com/other.json";

		MvcTestResult config = mvc.get().uri(DOCS + "/swagger-config?url=" + other + "&configUrl=" + other).exchange();
		MvcTestResult initializer = mvc.get().uri(DOCS + "/swagger-ui/swagger-initializer.js?url=" + other).exchange();

		assertThat(config).bodyText().doesNotContain("docs.example.com");
		assertThat(initializer).bodyText().doesNotContain("docs.example.com")
			.doesNotContain("queryConfigEnabled\" : true");
	}

	@Test
	void theOpenApiDocumentGivesTheValueLimits() {
		JsonNode schemas = document().path("components").path("schemas");

		assertThat(schemas.path("LoginRequest").path("properties").path("password").path("maxLength").asInt())
			.isEqualTo(256);
		assertThat(schemas.path("ExchangeRequest").path("properties").path("loginVerifier").path("pattern").asString())
			.isEqualTo("[A-Za-z0-9._~-]{43,128}");
		assertThat(schemas.path("InvokerDownload").path("properties").path("keys").path("maxItems").asInt())
			.isEqualTo(InvokerConfig.MAX_DOWNLOAD_KEYS);
	}

	@Test
	void theOpenApiDocumentDescribesTheCauseAndTheRepairOfAWarningAndNamesEachCause() {
		JsonNode fields = document().path("components").path("schemas").path("WorkflowFinding").path("properties");

		assertThat(fields.path("repair").path("description").asString()).as("the description of repair").isNotBlank();
		assertThat(fields.path("cause").path("description").asString()).as("the description of cause")
			.contains(EACH_CAUSE);
	}

	@Test
	void theOpenApiDocumentDescribesTheCauseAndTheRepairOfAnErrorOfARunAndNamesEachCause() {
		JsonNode fields = document().path("components").path("schemas").path("RunError").path("properties");

		assertThat(fields.path("code").path("description").asString()).as("the description of code")
			.contains("stop-script");
		assertThat(fields.path("repair").path("description").asString()).as("the description of repair").isNotBlank();
		assertThat(fields.path("cause").path("description").asString()).as("the description of cause")
			.contains(EACH_CAUSE);
	}

	@Test
	void theSwaggerUiLibraryHasNoPageOutsideTheApiDocumentation() {
		String sessionJwt = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);

		for (String page : List.of(ApiDocsOffTest.WEBJAR_PAGE, ApiDocsOffTest.WEBJAR_PAGE_WITH_VERSION)) {
			assertThat(mvc.get().uri(page).header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt).exchange())
				.as(page).hasStatus(HttpStatus.NOT_FOUND);
		}
	}

	@Test
	void theOtherEndpointsKeepTheirTokens() {
		assertThat(mvc.get().uri("/api/settings").exchange()).hasStatus(HttpStatus.UNAUTHORIZED);
		assertThat(mvc.get().uri("/api/invokers").exchange()).hasStatus(HttpStatus.UNAUTHORIZED);
		assertThat(mvc.get().uri(LoginRequests.ME_PATH).exchange()).hasStatus(HttpStatus.UNAUTHORIZED);
	}

	@Test
	void theOpenApiDocumentShowsNoStoredDataAndNoCredential() {
		String sessionJwt = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		assertThat(InvokerRequests.upload(mvc, sessionJwt, InvokerRequests.xmlFile("desk.xml", InvokerFiles.example())))
			.hasStatusOk();

		String json = LoginRequests.bodyOf(mvc.get().uri(DOCS).exchange());
		String yaml = LoginRequests.bodyOf(mvc.get().uri(DOCS + ".yaml").exchange());

		for (String text : List.of(json, yaml)) {
			assertThat(text).doesNotContain("Example Desk")
				.doesNotContain(InvokerFiles.DESK_URL)
				.doesNotContain("\"" + SetupContext.FIRST_ADMIN_PASSWORD + "\"")
				.doesNotContain(sessionJwt);
		}
		assertThat(json).doesNotContain("\"example\"").doesNotContain("\"examples\"");
	}

	private JsonNode document() {
		MvcTestResult docs = mvc.get().uri(DOCS).exchange();
		assertThat(docs).as("the OpenAPI document").hasStatusOk();
		return JSON.readTree(LoginRequests.bodyOf(docs));
	}

	private String descriptionAndParametersOf(String method, String path) {
		JsonNode operation = document().path("paths").path(path).path(method);
		return operation.path("description").asString() + operation.path("parameters");
	}

	private static List<String> security(JsonNode paths, String method, String path) {
		JsonNode security = paths.path(path).path(method).path("security");
		assertThat(security.isArray()).as(method + " " + path + " names its token").isTrue();
		List<String> tokens = new ArrayList<>();
		for (JsonNode requirement : security) {
			tokens.addAll(requirement.propertyNames());
		}
		return tokens;
	}

}
