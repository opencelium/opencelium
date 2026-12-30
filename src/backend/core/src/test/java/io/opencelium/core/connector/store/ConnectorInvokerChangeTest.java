package io.opencelium.core.connector.store;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

import com.jayway.jsonpath.JsonPath;
import org.bson.Document;
import org.json.JSONException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.skyscreamer.jsonassert.JSONAssert;
import org.skyscreamer.jsonassert.JSONCompareMode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.IndexField;
import org.springframework.data.mongodb.core.index.IndexInfo;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.core.tenant.TenantDocument;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.ConnectorRequests;
import io.opencelium.core.testsupport.InvokerChanges;
import io.opencelium.core.testsupport.InvokerRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.fixture.InvokerFiles;
import io.opencelium.core.user.store.UserDocument;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * An invoker change, also an upload with {@code replace=true}, changes no value of a connector of that invoker: the
 * connector document keeps its values and its revision number, and the read keeps the accepted addresses of the make.
 * The read of the connector by its owner shows the values and the missing items by the items that the invoker has at
 * the time of the read. Each new required item without a value is in {@code missing}. A value in the secret storage
 * and the stored text of an item that the invoker now marks as {@code protected} are {@code ****}, and {@code values}
 * shows no value of an item that the invoker no longer has. A connector without a test shows {@code not-tested} and
 * the connector session {@code none}.
 * <p>
 * The {@code connectors} collection has an index that is not unique on the tenant and the invoker key, so the search
 * for the invoker keys in use by the delete of an invoker reads no other connector.
 * <p>
 * The invoker of the connector is {@link InvokerFiles#connectorExample()}. The OpenCelium users of the tests have no
 * role.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class ConnectorInvokerChangeTest {

	private static final String CONNECTORS = "connectors";

	/** The file name of the upload and of the upload with {@code replace=true}. */
	private static final String FILE_NAME = "connector-desk.xml";

	/** The value of the item {@code url} in the make: not the default of the invoker. */
	private static final String DESK_URL = "https://desk.example.org";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, ConnectorInvokerChangeTest.class, () -> dataDir);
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
	 * The make gives a value to each public and protected item of the invoker. The upload with {@code replace=true} then
	 * changes the invoker: {@code team} becomes protected, {@code $secret} becomes public, {@code api.version} is gone,
	 * and the new items {@code region}, public, and {@code token}, protected, are required.
	 */
	@Test
	void readNamesTheNewRequiredItemsMasksEachProtectedValueAndShowsNoRemovedValueWhenAnUploadWithReplaceChangesTheInvoker()
			throws JSONException {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String invokerKey = InvokerChanges.upload(mvc, owner, FILE_NAME, InvokerFiles.connectorExample());
		String apiKey = uniqueValue("Key");
		String secret = uniqueValue("Secret");
		String team = uniqueValue("Team");
		String version = uniqueValue("Version");
		String connectorKey = ConnectorRequests.keyOf(ConnectorRequests.make(mvc, owner.sessionJwt(),
				ConnectorRequests.body("Desk Prod", invokerKey, Map.of("url", DESK_URL, "apiKey", apiKey, "label",
						"Desk EU", "team", team, "api.version", version, "$secret", secret)).toString()));
		Document storedBefore = storedConnector(connectorKey);

		MvcTestResult replace = InvokerRequests.uploadWithReplace(mvc, owner.sessionJwt(),
				InvokerRequests.xmlFile(FILE_NAME, changedConnectorInvoker()));
		assertThat(InvokerRequests.keysOf(replace)).as("the invoker keys of the upload").containsExactly(invokerKey);
		assertThat(JsonPath.<String>read(LoginRequests.bodyOf(replace), "$[0].result")).as("the result of the upload")
			.isEqualTo("replaced");

		MvcTestResult read = ConnectorRequests.read(mvc, owner.sessionJwt(), connectorKey);

		assertThat(read).as("the read").hasStatusOk();
		assertThat(read.getResponse().getHeaders(HttpHeaders.ETAG)).as("the header ETag").containsExactly("\"1\"");
		JSONAssert.assertEquals("""
				{
				  "key": "%s",
				  "name": "Desk Prod",
				  "description": null,
				  "invoker": "%s",
				  "timeoutSeconds": 30,
				  "tlsCertificateCheck": true,
				  "proxy": { "mode": "inherit" },
				  "limits": null,
				  "owner": "%s",
				  "values": {
				    "url": "https://desk.example.org",
				    "apiKey": "****",
				    "label": "Desk EU",
				    "team": "****",
				    "$secret": "****"
				  },
				  "missing": ["region", "token"],
				  "addresses": ["https://desk.example.org:443"],
				  "test": {"status": "not-tested", "testedAt": null, "reason": null, "statusCode": null, "step": null,
				    "message": null},
				  "session": {"status": "none", "expiresAt": null}
				}
				""".formatted(connectorKey, invokerKey, usernameOf(owner)), LoginRequests.bodyOf(read),
				JSONCompareMode.NON_EXTENSIBLE);
		assertThat(LoginRequests.bodyOf(read)).as("the body of the read")
			.doesNotContain(apiKey)
			.doesNotContain(secret)
			.doesNotContain(team)
			.doesNotContain(version);
		Document storedAfter = storedConnector(connectorKey);
		assertThat(storedAfter.getList("values", Document.class)).as("the stored values after the invoker change")
			.isEqualTo(storedBefore.getList("values", Document.class));
		assertThat(storedAfter.get("revision")).as("the stored revision number after the invoker change")
			.isEqualTo(storedBefore.get("revision"));
	}

	/** The test finds the index by its fields, so the name and the direction of the index are free. */
	@Test
	void startupCreatesAnIndexThatIsNotUniqueOnTheTenantAndTheInvokerKeyOfTheConnectors() {
		List<IndexInfo> indexes = mongo.indexOps(CONNECTORS).getIndexInfo();

		assertThat(indexes).as("the indexes of the collection %s", CONNECTORS)
			.filteredOn(index -> index.getIndexFields().stream().map(IndexField::getKey).toList()
				.equals(List.of(TenantDocument.TENANT_ID, ConnectorDocument.INVOKER)))
			.singleElement()
			.satisfies(index -> assertThat(index.isUnique()).as("unique").isFalse());
	}

	/**
	 * {@link InvokerFiles#connectorExample()} with the same invoker name: {@code team} is protected, {@code $secret} is
	 * public, {@code api.version} is gone, and the new required items {@code region}, public, and {@code token},
	 * protected, are in its place.
	 */
	private static String changedConnectorInvoker() {
		String file = InvokerFiles.connectorExample();
		file = replaceOnce(file, "<item name=\"team\" access=\"public\"/>", "<item name=\"team\" access=\"protected\"/>");
		file = replaceOnce(file, "<item name=\"$secret\" access=\"protected\"/>",
				"<item name=\"$secret\" access=\"public\"/>");
		return replaceOnce(file, "<item name=\"api.version\" access=\"public\">v2</item>",
				"<item name=\"region\" access=\"public\" required=\"true\"/>"
						+ "<item name=\"token\" access=\"protected\" required=\"true\"/>");
	}

	/** The text with the part in place of the old part, which the text must have exactly 1 time. */
	private static String replaceOnce(String text, String oldPart, String newPart) {
		assertThat(text.split(Pattern.quote(oldPart), -1)).as("the parts around %s", oldPart)
			.hasSize(2);
		return text.replace(oldPart, newPart);
	}

	/** The connector document, as the test MongoDB client reads it: the connector key is the document ID. */
	private Document storedConnector(String key) {
		Document stored = mongo.getCollection(CONNECTORS).find(new Document("_id", key)).first();
		assertThat(stored).as("the stored connector %s", key).isNotNull();
		assertThat(stored.getList("values", Document.class)).as("the stored values of the connector %s", key)
			.isNotEmpty();
		return stored;
	}

	/** The username of the OpenCelium user as the database holds it now, the field {@code owner} of a read. */
	private String usernameOf(LoggedInUser user) {
		UserDocument stored = mongo.findById(user.userId(), UserDocument.class);
		assertThat(stored).as("the stored user").isNotNull();
		return stored.username();
	}

	/** A value that occurs in no other place; letters, digits and hyphens only. */
	private static String uniqueValue(String prefix) {
		return prefix + "-" + UUID.randomUUID();
	}

}
