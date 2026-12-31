package io.opencelium.core.testsupport;

import java.nio.charset.StandardCharsets;
import java.util.Map;

import org.bson.Document;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;

import static org.assertj.core.api.Assertions.assertThat;

public final class WorkflowTemplateRequests {

	public static final String PATH = "/api/workflow-templates";

	public static final String USE_PATH = PATH + "/{key}/workflows";

	public static final String FILE_PATH = PATH + "/{key}/file";

	public static final String DIRECT_DOWNLOAD_PATH = PATH + "/download";

	public static final String UPLOAD_PATH = PATH + "/upload";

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

	/// Puts the stored workflow template in a state that no request gives.
	public static void setField(MongoTemplate mongo, String key, String field, Object value) {
		long changed = mongo.getCollection(COLLECTION)
			.updateOne(new Document("_id", key), new Document("$set", new Document(field, value)))
			.getModifiedCount();
		assertThat(changed).as("the stored workflow templates with the new value of %s", field).isEqualTo(1L);
	}

}
