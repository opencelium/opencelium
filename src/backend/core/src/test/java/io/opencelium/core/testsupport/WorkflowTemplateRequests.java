package io.opencelium.core.testsupport;

import java.nio.charset.StandardCharsets;
import java.util.Map;

import org.bson.Document;
import org.jspecify.annotations.Nullable;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static org.assertj.core.api.Assertions.assertThat;

public final class WorkflowTemplateRequests {

	public static final String PATH = "/api/workflow-templates";

	public static final String USE_PATH = PATH + "/{key}/workflows";

	public static final String FILE_PATH = PATH + "/{key}/file";

	public static final String DIRECT_DOWNLOAD_PATH = PATH + "/download";

	public static final String UPLOAD_PATH = PATH + "/upload";

	public static final String DELETE_PATH = PATH + "/delete";

	public static final String ACCESS_PATH = PATH + "/{key}/access";

	public static final String COLLECTION = "workflow_templates";

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private WorkflowTemplateRequests() {
	}

	public static ObjectNode body(String name, String workflowKey) {
		return JSON.createObjectNode().put("name", name).put("workflow", workflowKey);
	}

	public static MvcTestResult make(MockMvcTester mvc, String sessionJwt, String body) {
		return make(mvc, sessionJwt, MediaType.APPLICATION_JSON_VALUE, body);
	}

	public static MvcTestResult make(MockMvcTester mvc, String sessionJwt, String mediaType, String body) {
		return mvc.post().uri(PATH).header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt)
			.header(HttpHeaders.CONTENT_TYPE, mediaType).content(body.getBytes(StandardCharsets.UTF_8)).exchange();
	}

	public static ObjectNode useBody(String name, Map<String, String> connectorsByPlace) {
		ObjectNode body = JSON.createObjectNode().put("name", name);
		ObjectNode connectors = body.putObject("connectors");
		connectorsByPlace.forEach(connectors::put);
		return body;
	}

	public static MvcTestResult use(MockMvcTester mvc, String sessionJwt, String key, String body) {
		return use(mvc, sessionJwt, key, MediaType.APPLICATION_JSON_VALUE, body);
	}

	public static MvcTestResult use(MockMvcTester mvc, String sessionJwt, String key, String mediaType, String body) {
		return mvc.post().uri(USE_PATH, key).header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt)
			.header(HttpHeaders.CONTENT_TYPE, mediaType).content(body.getBytes(StandardCharsets.UTF_8)).exchange();
	}

	public static MvcTestResult read(MockMvcTester mvc, String sessionJwt, String key) {
		return mvc.get().uri(PATH + "/{key}", key).header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt)
			.exchange();
	}

	public static MvcTestResult list(MockMvcTester mvc, String sessionJwt) {
		return mvc.get().uri(PATH).header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt).exchange();
	}

	public static MvcTestResult listAll(MockMvcTester mvc, String sessionJwt) {
		return mvc.get().uri(PATH + "?all=true").header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt).exchange();
	}

	/// `ifMatch` is `null` for a request without the header.
	public static MvcTestResult change(MockMvcTester mvc, String sessionJwt, String key, @Nullable String ifMatch,
			String body) {
		return change(mvc, sessionJwt, key, ifMatch, MediaType.APPLICATION_JSON_VALUE, body);
	}

	public static MvcTestResult change(MockMvcTester mvc, String sessionJwt, String key, @Nullable String ifMatch,
			String mediaType, String body) {
		MockMvcTester.MockMvcRequestBuilder request = mvc.patch().uri(PATH + "/{key}", key)
			.header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt)
			.header(HttpHeaders.CONTENT_TYPE, mediaType)
			.content(body.getBytes(StandardCharsets.UTF_8));
		return (ifMatch == null ? request : request.header(HttpHeaders.IF_MATCH, ifMatch)).exchange();
	}

	public static MvcTestResult delete(MockMvcTester mvc, String sessionJwt, String key) {
		return mvc.delete().uri(PATH + "/{key}", key).header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt)
			.exchange();
	}

	public static MvcTestResult deleteList(MockMvcTester mvc, String sessionJwt, String... keys) {
		return deleteWithBody(mvc, sessionJwt, keysBody(keys));
	}

	public static MvcTestResult deleteWithBody(MockMvcTester mvc, String sessionJwt, String body) {
		return mvc.post().uri(DELETE_PATH).header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt)
			.contentType(MediaType.APPLICATION_JSON).content(body.getBytes(StandardCharsets.UTF_8)).exchange();
	}

	public static String keysBody(String... keys) {
		ObjectNode body = JSON.createObjectNode();
		ArrayNode list = body.putArray("keys");
		for (String key : keys) {
			list.add(key);
		}
		return body.toString();
	}

	public static MvcTestResult downloadFile(MockMvcTester mvc, String sessionJwt, String key) {
		return mvc.get().uri(FILE_PATH, key).header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt).exchange();
	}

	public static MvcTestResult downloadDirectly(MockMvcTester mvc, String sessionJwt, String body) {
		return downloadDirectly(mvc, sessionJwt, MediaType.APPLICATION_JSON_VALUE, body);
	}

	public static MvcTestResult downloadDirectly(MockMvcTester mvc, String sessionJwt, String mediaType, String body) {
		return mvc.post().uri(DIRECT_DOWNLOAD_PATH).header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt)
			.header(HttpHeaders.CONTENT_TYPE, mediaType).content(body.getBytes(StandardCharsets.UTF_8)).exchange();
	}

	public static MvcTestResult readAccess(MockMvcTester mvc, String sessionJwt, String key) {
		return mvc.get().uri(ACCESS_PATH, key).header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt).exchange();
	}

	public static MvcTestResult share(MockMvcTester mvc, String sessionJwt, String key, String body) {
		return mvc.put().uri(ACCESS_PATH, key).header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt)
			.contentType(MediaType.APPLICATION_JSON).content(body.getBytes(StandardCharsets.UTF_8)).exchange();
	}

	/// Core must accept the share. The level `none` removes the ACL entry.
	public static void shareWith(MockMvcTester mvc, MongoTemplate mongo, LoggedInUser sender, LoggedInUser user,
			String level, String key) {
		String body = InvokerRequests.shareBody(LoginRequests.usernameOf(mongo, user), level);
		assertThat(share(mvc, sender.sessionJwt(), key, body)).as("the share of the workflow template").hasStatusOk();
	}

	/// Core must accept the share. The level `none` removes the ACL entry.
	public static void shareWithEveryone(MockMvcTester mvc, LoggedInUser sender, String level, String key) {
		assertThat(share(mvc, sender.sessionJwt(), key, InvokerRequests.shareWithEveryoneBody(level)))
			.as("the share of the workflow template with everyone")
			.hasStatusOk();
	}

	/// The template file of the draft of a workflow, whose nodes name the places. An invoker name can be `null`.
	public static ObjectNode file(String name, Map<String, String> invokersByPlace, ObjectNode workflow) {
		ObjectNode file = JSON.createObjectNode().put("format", 1).put("name", name).putNull("description");
		ObjectNode connectors = file.putObject("connectors");
		invokersByPlace.forEach((place, invoker) -> connectors.putObject(place).put("invoker", invoker));
		file.set("draft", workflow.get("draft"));
		return file;
	}

	public static MvcTestResult upload(MockMvcTester mvc, String sessionJwt, String file) {
		return upload(mvc, sessionJwt, MediaType.APPLICATION_JSON_VALUE, file);
	}

	public static MvcTestResult upload(MockMvcTester mvc, String sessionJwt, String mediaType, String file) {
		return mvc.post().uri(UPLOAD_PATH).header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt)
			.header(HttpHeaders.CONTENT_TYPE, mediaType).content(file.getBytes(StandardCharsets.UTF_8)).exchange();
	}

	/// Makes a workflow template without a place, for a test that needs no workflow.
	public static String makeWithName(MockMvcTester mvc, LoggedInUser owner, String name) {
		return keyOf(upload(mvc, owner.sessionJwt(), file(name, Map.of(), WorkflowFixture.withASequence()).toString()));
	}

	public static Map<String, Object> fileOf(MvcTestResult download, String fileName) {
		assertThat(download).as("the download").hasStatusOk()
			.hasContentTypeCompatibleWith(MediaType.APPLICATION_JSON);
		String header = download.getResponse().getHeader(HttpHeaders.CONTENT_DISPOSITION);
		assertThat(header).as("the header Content-Disposition").isNotNull();
		ContentDisposition disposition = ContentDisposition.parse(header);
		assertThat(disposition.isAttachment()).as("the download as an attachment").isTrue();
		assertThat(disposition.getFilename()).as("the file name").isEqualTo(fileName);
		return WorkflowRequests.fieldsOf(download);
	}

	public static String keyOf(MvcTestResult make) {
		assertThat(make).as("the make of the workflow template").hasStatus(HttpStatus.CREATED);
		Object key = WorkflowRequests.fieldsOf(make).get("key");
		assertThat(key).as("the template key of the make").asString().isNotBlank();
		return (String) key;
	}

	public static long countOf(MongoTemplate mongo, LoggedInUser owner) {
		return mongo.getCollection(COLLECTION).countDocuments(new Document("owner", owner.userId()));
	}

	public static Document onlyOneOf(MongoTemplate mongo, LoggedInUser owner) {
		assertThat(countOf(mongo, owner)).as("the workflow templates of the owner").isEqualTo(1);
		return mongo.getCollection(COLLECTION).find(new Document("owner", owner.userId())).first();
	}

	public static Document stored(MongoTemplate mongo, String key) {
		Document stored = find(mongo, key);
		assertThat(stored).as("the stored workflow template %s", key).isNotNull();
		return stored;
	}

	public static @Nullable Document find(MongoTemplate mongo, String key) {
		return mongo.getCollection(COLLECTION).find(new Document("_id", key)).first();
	}

	/// Puts the stored workflow template in a state that no request gives.
	public static void setField(MongoTemplate mongo, String key, String field, Object value) {
		long changed = mongo.getCollection(COLLECTION)
			.updateOne(new Document("_id", key), new Document("$set", new Document(field, value)))
			.getModifiedCount();
		assertThat(changed).as("the stored workflow templates with the new value of %s", field).isEqualTo(1L);
	}

}
