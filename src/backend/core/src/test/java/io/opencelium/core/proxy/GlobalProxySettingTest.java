package io.opencelium.core.proxy;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import com.jayway.jsonpath.JsonPath;
import org.bson.Document;
import org.bson.types.Binary;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.json.JsonMapper;

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.common.secret.SecretReference;
import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.Bytes;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.SettingsRequests;
import io.opencelium.core.testsupport.TenantTasks;
import io.opencelium.core.testsupport.fixture.UserFixture;

import static io.opencelium.core.testsupport.SettingsRequests.valuePath;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The tenant admin saves and reads the global proxy of the current tenant through the settings API, in the tenant
 * setting {@code proxy.servers}: a list with at most 1 item, with the ID of the item, the proxy URL, the proxy
 * username, the proxy password and the no-proxy hosts. Each response shows {@code ****} in place of the proxy
 * password, and the secret storage of the tenant keeps it: no response, no document of another collection and no log
 * line holds it. Another OpenCelium user gets {@code access-denied}, and a change that also gives an installation
 * setting gets the status code 400; core then changes nothing.
 * <p>
 * A change without a proxy password keeps the kept proxy password when it has the same proxy URL. With a new proxy
 * URL and a proxy username, the change must give the proxy password again: without it, the change gets
 * {@code invalid-settings}, and the global proxy keeps its proxy URL and its proxy password. Without a proxy username,
 * the global proxy has no proxy password: a change that gives a proxy password without a proxy username is not valid,
 * and a change without a proxy username deletes the kept proxy password, also with a new proxy URL. A first save can
 * give a proxy username without a proxy password.
 * <p>
 * Core refuses an item that breaks a rule of the proxy fields or of the global proxy, and keeps the global proxy of
 * the tenant: a proxy URL with another scheme than {@code http} or with more than 255 characters, an ID with more than
 * 40 characters, a proxy username with more than 255 characters or a control character, a proxy password with more
 * than 255 characters, the mask as the proxy password, more than 100 no-proxy hosts, and a second item.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class GlobalProxySettingTest {

	private static final String KEY = "proxy.servers";

	private static final String TENANT_SETTINGS = "tenant_settings";

	private static final String TENANT_SECRETS = "tenant_secrets";

	private static final String URL = "http://proxy.acme.com:3128";

	private static final String NEW_URL = "http://proxy2.acme.com:3128";

	private static final String USERNAME = "oc-proxy";

	private static final String ID = "main";

	private static final List<String> NO_PROXY_HOSTS = List.of("localhost", "*.acme.com");

	private static final JsonMapper JSON = JsonMapper.builder().build();

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, GlobalProxySettingTest.class, () -> dataDir);
	}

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

	private final String password = newPassword();

	@BeforeEach
	void removeTheSettingsOfAnotherTest() {
		for (String collection : List.of("settings", "secrets", TENANT_SETTINGS, TENANT_SECRETS)) {
			mongo.getCollection(collection).deleteMany(new Document());
		}
	}

	@Test
	void patchShowsTheGlobalProxyWithTheMaskInPlaceOfTheProxyPasswordWhenTheTenantAdminSavesIt(
			CapturedOutput output) {
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);

		MvcTestResult change = save(admin, proxy(ID, URL, USERNAME, password, NO_PROXY_HOSTS));

		assertThat(change).hasStatusOk();
		assertShowsTheGlobalProxy(change, URL);
		assertThat(change).bodyText().doesNotContain(password);
		MvcTestResult read = SettingsRequests.read(mvc, admin);
		assertThat(read).hasStatusOk();
		assertShowsTheGlobalProxy(read, URL);
		assertThat(read).bodyText().doesNotContain(password);
		assertThat(output.getAll()).as("the log").doesNotContain(password);
	}

	@Test
	void patchKeepsTheProxyPasswordInTheSecretStorageOfTheTenantWhenTheTenantAdminSavesIt() {
		MvcTestResult change = save(LoginRequests.sessionJwtOfTheDefaultAdmin(mvc),
				proxy(ID, URL, USERNAME, password, NO_PROXY_HOSTS));

		assertThat(change).hasStatusOk();
		String secretId = theOnlyTenantSecretId();
		assertThat(tenantSecret(secretId)).as("the secret of the tenant").isEqualTo(password);
		assertThat(mongo.getCollection("secrets").countDocuments()).as("the secrets of the installation").isZero();
		for (String collection : mongo.getCollectionNames()) {
			for (Document document : mongo.getCollection(collection).find()) {
				assertNoPlaintext(document, collection, password);
			}
		}
	}

	@Test
	void templatesGivesTheGlobalProxyWithAtMostOneItemAndTheProxyFields() {
		MvcTestResult templates = SettingsRequests.templates(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc));

		assertThat(templates).hasStatusOk();
		assertThat(templates).bodyJson().extractingPath(valuePath(KEY) + "['max-items']").isEqualTo(1);
		assertThat(templates).bodyJson().extractingPath(valuePath(KEY) + "['fields']").asMap()
			.containsOnlyKeys("id", "url", "username", "password", "no-proxy-hosts");
	}

	@Test
	void patchGivesAccessDeniedAndKeepsTheGlobalProxyWhenTheUserIsNotTheTenantAdmin(CapturedOutput output) {
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		String secretId = saveTheGlobalProxy(admin);
		String otherPassword = newPassword();

		MvcTestResult change = save(sessionJwtOfANewUser("carol"),
				proxy(ID, NEW_URL, USERNAME, otherPassword, List.of()));

		LoginRequests.assertProblem(change, HttpStatus.FORBIDDEN, "access-denied");
		assertKeptTheGlobalProxy(admin, secretId);
		assertThat(output.getAll()).as("the log").doesNotContain(otherPassword).doesNotContain(password);
	}

	@Test
	void getGivesAccessDeniedWithoutTheGlobalProxyWhenTheUserIsNotTheTenantAdmin() {
		saveTheGlobalProxy(LoginRequests.sessionJwtOfTheDefaultAdmin(mvc));

		MvcTestResult read = SettingsRequests.read(mvc, sessionJwtOfANewUser("dave"));

		LoginRequests.assertProblem(read, HttpStatus.FORBIDDEN, "access-denied");
		assertThat(read).bodyText().doesNotContain(URL).doesNotContain(USERNAME).doesNotContain("proxy.acme.com");
	}

	@Test
	void patchGivesStatus400AndKeepsTheGlobalProxyWhenTheChangeAlsoHasAnInstallationSetting() {
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		String secretId = saveTheGlobalProxy(admin);
		String body = "{\"broker\": {\"port\": 5673}, \"proxy\": {\"servers\": ["
				+ proxy(ID, NEW_URL, USERNAME, newPassword(), List.of()) + "]}}";

		MvcTestResult change = SettingsRequests.change(mvc, admin, body);

		assertThat(change).hasStatus(HttpStatus.BAD_REQUEST);
		assertKeptTheGlobalProxy(admin, secretId);
		assertThat(SettingsRequests.read(mvc, admin)).bodyJson().extractingPath(valuePath("broker.port"))
			.as("the installation setting of the change").isEqualTo(5672);
		assertThat(mongo.getCollection("settings").countDocuments()).as("the installation settings").isZero();
	}

	@Test
	void patchGivesInvalidSettingsAndKeepsTheOldProxyUrlWhenANewProxyUrlHasNoProxyPassword() {
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		String secretId = saveTheGlobalProxy(admin);

		MvcTestResult change = save(admin, proxy(ID, NEW_URL, USERNAME, null, NO_PROXY_HOSTS));

		assertInvalidSettings(change);
		assertKeptTheGlobalProxy(admin, secretId);
	}

	@Test
	void patchKeepsTheProxyPasswordWhenTheChangeHasTheSameProxyUrlWithoutIt() {
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		String secretId = saveTheGlobalProxy(admin);
		List<String> otherHosts = List.of("localhost", "*.acme.com", "10.0.0.7");

		MvcTestResult change = save(admin, proxy(ID, URL, USERNAME, null, otherHosts));

		assertThat(change).hasStatusOk();
		assertThat(change).bodyJson().extractingPath(field("password")).isEqualTo("****");
		assertThat(change).bodyJson().extractingPath(field("no-proxy-hosts")).isEqualTo(otherHosts);
		assertThat(theOnlyTenantSecretId()).as("the kept secret").isEqualTo(secretId);
		assertThat(tenantSecret(secretId)).as("the kept proxy password").isEqualTo(password);
	}

	@Test
	void patchReplacesTheProxyPasswordWhenANewProxyUrlGivesIt() {
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		String oldSecretId = saveTheGlobalProxy(admin);
		String newPassword = newPassword();

		MvcTestResult change = save(admin, proxy(ID, NEW_URL, USERNAME, newPassword, NO_PROXY_HOSTS));

		assertThat(change).hasStatusOk();
		assertThat(change).bodyJson().extractingPath(field("url")).isEqualTo(NEW_URL);
		assertThat(change).bodyJson().extractingPath(field("password")).isEqualTo("****");
		String newSecretId = theOnlyTenantSecretId();
		assertThat(newSecretId).as("the new secret").isNotEqualTo(oldSecretId);
		assertThat(tenantSecret(newSecretId)).as("the new proxy password").isEqualTo(newPassword);
	}

	@Test
	void patchDeletesTheProxyPasswordWhenTheChangeHasNoProxyUsername() {
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		saveTheGlobalProxy(admin);

		MvcTestResult change = save(admin, proxy(ID, URL, null, null, NO_PROXY_HOSTS));

		assertThat(change).hasStatusOk();
		Map<String, Object> proxy = JsonPath.read(LoginRequests.bodyOf(change), valuePath(KEY) + "[0]");
		assertThat(proxy).containsEntry("url", URL);
		assertThat(proxy.get("username")).as("the proxy username").isNull();
		assertThat(proxy.get("password")).as("the proxy password").isNull();
		assertThat(tenantSecretIds()).as("the secrets of the tenant").isEmpty();
	}

	@Test
	void patchDeletesTheProxyPasswordWhenANewProxyUrlHasNoProxyUsername() {
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		saveTheGlobalProxy(admin);

		MvcTestResult change = save(admin, proxy(ID, NEW_URL, null, null, NO_PROXY_HOSTS));

		assertThat(change).hasStatusOk();
		Map<String, Object> proxy = JsonPath.read(LoginRequests.bodyOf(change), valuePath(KEY) + "[0]");
		assertThat(proxy).containsEntry("url", NEW_URL);
		assertThat(proxy.get("username")).as("the proxy username").isNull();
		assertThat(proxy.get("password")).as("the proxy password").isNull();
		assertThat(tenantSecretIds()).as("the secrets of the tenant").isEmpty();
	}

	@Test
	void patchDeletesTheProxyPasswordWhenTheChangeRemovesTheGlobalProxy() {
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		saveTheGlobalProxy(admin);

		MvcTestResult change = SettingsRequests.change(mvc, admin, SettingsRequests.changeBody(KEY, "[]"));

		assertThat(change).hasStatusOk();
		Object servers = JsonPath.read(LoginRequests.bodyOf(change), valuePath(KEY));
		assertThat(servers == null || ((List<?>) servers).isEmpty()).as("no global proxy in %s", servers).isTrue();
		assertThat(tenantSecretIds()).as("the secrets of the tenant").isEmpty();
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("validProxies")
	void patchSavesTheGlobalProxyWhenTheItemIsInsideTheLimits(String limit, String proxy, String url) {
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);

		MvcTestResult change = save(admin, proxy);

		assertThat(change).hasStatusOk();
		assertThat(SettingsRequests.read(mvc, admin)).bodyJson().extractingPath(field("url")).isEqualTo(url);
	}

	static Stream<Arguments> validProxies() {
		String url255 = urlWithLength(255);
		return Stream.of(
				arguments("a proxy URL without a port", proxy(ID, "http://proxy.acme.com", USERNAME, newPassword(),
						NO_PROXY_HOSTS), "http://proxy.acme.com"),
				arguments("a proxy URL with an IP address",
						proxy(ID, "http://10.20.30.40:8080", USERNAME, newPassword(), NO_PROXY_HOSTS),
						"http://10.20.30.40:8080"),
				arguments("a proxy URL with 255 characters", proxy(ID, url255, USERNAME, newPassword(), NO_PROXY_HOSTS),
						url255),
				arguments("an ID with 40 characters", proxy("p".repeat(40), URL, USERNAME, newPassword(), List.of()),
						URL),
				arguments("a proxy username and a proxy password with 255 characters",
						proxy(ID, URL, "u".repeat(255), passwordWithLength(255), List.of()), URL),
				arguments("100 no-proxy hosts", proxy(ID, URL, USERNAME, newPassword(), hosts(100)), URL),
				arguments("no proxy username and no proxy password", proxy(ID, URL, null, null, NO_PROXY_HOSTS), URL),
				arguments("a proxy username without a proxy password", proxy(ID, URL, USERNAME, null, NO_PROXY_HOSTS),
						URL),
				arguments("no no-proxy hosts", proxy(ID, URL, USERNAME, newPassword(), null), URL));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("invalidProxies")
	void patchGivesInvalidSettingsAndKeepsTheGlobalProxyWhenTheItemBreaksARule(String rule, String proxies,
			CapturedOutput output) {
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		String secretId = saveTheGlobalProxy(admin);

		MvcTestResult change = SettingsRequests.change(mvc, admin, SettingsRequests.changeBody(KEY, proxies));

		assertInvalidSettings(change);
		assertKeptTheGlobalProxy(admin, secretId);
		for (String passwordOfTheChange : passwordsIn(proxies)) {
			assertThat(change).bodyText().doesNotContain(passwordOfTheChange);
			assertThat(output.getAll()).as("the log").doesNotContain(passwordOfTheChange);
		}
	}

	static Stream<Arguments> invalidProxies() {
		return Stream.of(
				arguments("a proxy URL with https",
						list(proxy(ID, "https://proxy.acme.com:3128", USERNAME, newPassword(), NO_PROXY_HOSTS))),
				arguments("a proxy URL with 256 characters",
						list(proxy(ID, urlWithLength(256), USERNAME, newPassword(), NO_PROXY_HOSTS))),
				arguments("no proxy URL", list(proxy(ID, null, USERNAME, newPassword(), NO_PROXY_HOSTS))),
				arguments("2 items", list(proxy(ID, URL, USERNAME, newPassword(), NO_PROXY_HOSTS),
						proxy("second", NEW_URL, USERNAME, newPassword(), NO_PROXY_HOSTS))),
				arguments("an empty ID", list(proxy("", URL, USERNAME, newPassword(), NO_PROXY_HOSTS))),
				arguments("an ID with 41 characters",
						list(proxy("p".repeat(41), URL, USERNAME, newPassword(), NO_PROXY_HOSTS))),
				arguments("a proxy password without a proxy username",
						list(proxy(ID, URL, null, newPassword(), NO_PROXY_HOSTS))),
				arguments("an empty proxy username", list(proxy(ID, URL, "", newPassword(), NO_PROXY_HOSTS))),
				arguments("a proxy username with a line feed",
						list(proxy(ID, URL, "oc\nproxy", newPassword(), NO_PROXY_HOSTS))),
				arguments("a proxy username with 256 characters",
						list(proxy(ID, URL, "u".repeat(256), newPassword(), NO_PROXY_HOSTS))),
				arguments("an empty proxy password", list(proxy(ID, URL, USERNAME, "", NO_PROXY_HOSTS))),
				arguments("the mask as the proxy password", list(proxy(ID, URL, USERNAME, "****", NO_PROXY_HOSTS))),
				arguments("a proxy password with 256 characters",
						list(proxy(ID, URL, USERNAME, passwordWithLength(256), NO_PROXY_HOSTS))),
				arguments("101 no-proxy hosts", list(proxy(ID, URL, USERNAME, newPassword(), hosts(101)))),
				arguments("a no-proxy host that is not a host",
						list(proxy(ID, URL, USERNAME, newPassword(), List.of("localhost", "acme.com:443")))));
	}

	/**
	 * The tenant admin saves the global proxy of the class with the proxy URL, the proxy username, the proxy password
	 * and the no-proxy hosts. The assertion fails when the save does not succeed.
	 *
	 * @return the ID of the secret of the tenant with the proxy password
	 */
	private String saveTheGlobalProxy(String admin) {
		MvcTestResult save = save(admin, proxy(ID, URL, USERNAME, password, NO_PROXY_HOSTS));
		assertThat(save).as("the save of the global proxy").hasStatusOk();
		return theOnlyTenantSecretId();
	}

	/**
	 * The global proxy of {@link #saveTheGlobalProxy} is unchanged: a read shows its proxy URL and its proxy username
	 * with the mask, and the secret storage of the tenant keeps the same secret with its proxy password.
	 */
	private void assertKeptTheGlobalProxy(String admin, String secretId) {
		MvcTestResult read = SettingsRequests.read(mvc, admin);
		assertThat(read).as("the read after the change").hasStatusOk();
		assertShowsTheGlobalProxy(read, URL);
		assertThat(theOnlyTenantSecretId()).as("the kept secret").isEqualTo(secretId);
		assertThat(tenantSecret(secretId)).as("the kept proxy password").isEqualTo(password);
	}

	/** The response shows the 1 global proxy with the proxy URL, the fields of the class and the mask. */
	private static void assertShowsTheGlobalProxy(MvcTestResult response, String url) {
		assertThat(response).bodyJson().extractingPath(valuePath(KEY)).asArray().hasSize(1);
		assertThat(response).bodyJson().extractingPath(field("id")).isEqualTo(ID);
		assertThat(response).bodyJson().extractingPath(field("url")).isEqualTo(url);
		assertThat(response).bodyJson().extractingPath(field("username")).isEqualTo(USERNAME);
		assertThat(response).bodyJson().extractingPath(field("password")).isEqualTo("****");
		assertThat(response).bodyJson().extractingPath(field("no-proxy-hosts")).isEqualTo(NO_PROXY_HOSTS);
	}

	/** The error {@code invalid-settings} that names the setting key of the global proxy. */
	private static void assertInvalidSettings(MvcTestResult change) {
		LoginRequests.assertProblem(change, HttpStatus.BAD_REQUEST, "invalid-settings");
		assertThat(change).bodyJson().extractingPath("$.errors").asArray().hasSize(1);
		assertThat(change).bodyJson().extractingPath("$.errors[0].key").isEqualTo(KEY);
	}

	private MvcTestResult save(String sessionJwt, String proxy) {
		return SettingsRequests.change(mvc, sessionJwt, SettingsRequests.changeBody(KEY, list(proxy)));
	}

	/** The session JWT of a new OpenCelium user without a role, who is not the tenant admin. */
	private String sessionJwtOfANewUser(String username) {
		String userPassword = "Pw-" + UUID.randomUUID();
		UserFixture.aUser(username, userPassword).storeIn(tenantRunner, documents);
		MvcTestResult login = LoginRequests.logIn(mvc, username, userPassword);
		assertThat(login).as("the login of a user without a role").hasStatusOk();
		return LoginRequests.sessionJwtOf(login);
	}

	/** The ID of the 1 secret of the self-host tenant; the assertion fails when the tenant has another number. */
	private String theOnlyTenantSecretId() {
		List<String> ids = tenantSecretIds();
		assertThat(ids).as("the secrets of the tenant").hasSize(1);
		return ids.get(0);
	}

	/** The ID of each secret of the self-host tenant, the document ID in the collection of the tenant secrets. */
	private List<String> tenantSecretIds() {
		List<String> ids = new ArrayList<>();
		mongo.getCollection(TENANT_SECRETS)
			.find(new Document("tenantId", TenantId.SELF_HOST.value()))
			.forEach(secret -> ids.add(secret.getString("_id")));
		return ids;
	}

	/** The value of a secret of the self-host tenant, which the secret storage decrypts. */
	private String tenantSecret(String id) {
		byte[] value = TenantTasks.call(tenantRunner, TenantId.SELF_HOST,
				() -> secrets.read(new SecretReference(TenantId.SELF_HOST, id)));
		return new String(value, StandardCharsets.UTF_8);
	}

	/** The JSON path of a field of the global proxy in a response of the settings API. */
	private static String field(String name) {
		return valuePath(KEY) + "[0]['" + name + "']";
	}

	/**
	 * The JSON object of a global proxy; each field that is {@code null} is not in the object.
	 *
	 * @param noProxyHosts the no-proxy hosts, or {@code null} for an item without the field
	 */
	private static String proxy(String id, String url, String username, String password, List<String> noProxyHosts) {
		Map<String, Object> proxy = new LinkedHashMap<>();
		proxy.put("id", id);
		proxy.put("url", url);
		proxy.put("username", username);
		proxy.put("password", password);
		proxy.put("no-proxy-hosts", noProxyHosts);
		proxy.values().removeIf(value -> value == null);
		return JSON.writeValueAsString(proxy);
	}

	/** The JSON array of the global proxies. */
	private static String list(String... proxies) {
		return "[" + String.join(", ", proxies) + "]";
	}

	/** Each proxy password of the JSON array of a change, except the mask. */
	private static List<String> passwordsIn(String proxies) {
		List<String> passwords = JsonPath.read(proxies, "$[*].password");
		return passwords.stream().filter(value -> !value.isEmpty() && !"****".equals(value)).toList();
	}

	/** A proxy URL of exactly the length, with a host name of labels of at most 63 characters and the port 3128. */
	private static String urlWithLength(int length) {
		String start = "http://" + "a".repeat(63) + "." + "b".repeat(63) + "." + "c".repeat(63) + ".";
		String end = ":3128";
		return start + "d".repeat(length - start.length() - end.length()) + end;
	}

	/** The no-proxy hosts {@code host-1.acme.com} to {@code host-<count>.acme.com}. */
	private static List<String> hosts(int count) {
		return IntStream.rangeClosed(1, count).mapToObj(number -> "host-" + number + ".acme.com").toList();
	}

	/** A new random proxy password, so that the plaintext of each case is unique and fixed nowhere in the code. */
	private static String newPassword() {
		return "Proxy-" + UUID.randomUUID();
	}

	/** A new random proxy password of exactly the length. */
	private static String passwordWithLength(int length) {
		StringBuilder value = new StringBuilder();
		while (value.length() < length) {
			value.append(UUID.randomUUID());
		}
		return value.substring(0, length);
	}

	/** Each value of the document, also inside a subdocument, a list or as bytes, does not hold the plaintext. */
	private static void assertNoPlaintext(Object value, String place, String plaintext) {
		if (value instanceof Document document) {
			document.forEach((key, field) -> assertNoPlaintext(field, place + "." + key, plaintext));
		}
		else if (value instanceof List<?> list) {
			list.forEach(item -> assertNoPlaintext(item, place, plaintext));
		}
		else if (value instanceof String text) {
			assertThat(text).as(place).doesNotContain(plaintext);
		}
		else if (value instanceof Binary binary) {
			assertThat(Bytes.contains(binary.getData(), plaintext.getBytes(StandardCharsets.UTF_8))).as(place)
				.isFalse();
		}
	}

}
