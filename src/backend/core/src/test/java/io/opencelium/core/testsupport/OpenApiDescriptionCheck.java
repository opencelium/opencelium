package io.opencelium.core.testsupport;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.http.HttpStatus;
import tools.jackson.databind.JsonNode;

/**
 * The check of the mandatory items of an OpenAPI document, which fails the build when an endpoint lacks one. It gives 1
 * line for each missing item, with the method and the path of the endpoint, so the report names each item.
 * <ul>
 * <li>Each endpoint group has a description. Each endpoint is in exactly 1 endpoint group, and it has a summary, a
 * description and the field {@code security}, which names its token or no token.</li>
 * <li>Each parameter, each status code and each body field has a description, in each body of a request and of a
 * response and in each schema of the components. A field whose schema is a reference to a schema with a description
 * needs none of its own. No endpoint has a status code {@code default}.</li>
 * <li>The text of a status code is not its reason phrase, for example {@code Conflict}: springdoc puts the reason
 * phrase in place of a missing text, and an endpoint without a status code gets {@code 200 OK}.</li>
 * </ul>
 */
public final class OpenApiDescriptionCheck {

	private static final String REF = "$ref";

	private static final String SCHEMAS_REF = "#/components/schemas/";

	private static final Set<String> COMPOSITIONS = Set.of("allOf", "oneOf", "anyOf");

	private final JsonNode document;

	private final List<String> missing = new ArrayList<>();

	private OpenApiDescriptionCheck(JsonNode document) {
		this.document = document;
	}

	/** @return 1 line for each missing item, or an empty list when the document has each item */
	public static List<String> missingItems(JsonNode document) {
		OpenApiDescriptionCheck check = new OpenApiDescriptionCheck(document);
		check.checkTags();
		check.checkPaths();
		check.checkComponents();
		return List.copyOf(check.missing);
	}

	private void checkTags() {
		for (JsonNode tag : document.path("tags")) {
			requireText(tag, "description", "endpoint group " + tag.path("name").asString());
		}
	}

	private void checkPaths() {
		for (Map.Entry<String, JsonNode> path : document.path("paths").properties()) {
			for (Map.Entry<String, JsonNode> method : path.getValue().properties()) {
				checkOperation(method.getKey().toUpperCase() + " " + path.getKey(), method.getValue());
			}
		}
	}

	private void checkOperation(String endpoint, JsonNode operation) {
		JsonNode tags = operation.path("tags");
		if (tags.size() != 1) {
			missing.add(endpoint + ": is in " + tags.size() + " endpoint groups, not in 1");
		}
		for (JsonNode tag : tags) {
			if (!hasTag(tag.asString())) {
				missing.add(endpoint + ": the endpoint group " + tag.asString() + " has no description");
			}
		}
		requireText(operation, "summary", endpoint);
		requireText(operation, "description", endpoint);
		if (!operation.has("security")) {
			missing.add(endpoint + ": names no token");
		}
		for (JsonNode parameter : operation.path("parameters")) {
			requireText(parameter, "description", endpoint + ": parameter " + parameter.path("name").asString());
		}
		for (Map.Entry<String, JsonNode> media : operation.path("requestBody").path("content").properties()) {
			checkSchema(endpoint + ": request body " + media.getKey(), media.getValue().path("schema"));
		}
		for (Map.Entry<String, JsonNode> response : operation.path("responses").properties()) {
			String status = endpoint + ": status code " + response.getKey();
			if (response.getKey().equals("default")) {
				missing.add(status + " is not a status code");
			}
			requireText(response.getValue(), "description", status);
			if (isReasonPhrase(response.getKey(), response.getValue().path("description").asString(""))) {
				missing.add(status + ": has only the reason phrase as its description");
			}
			for (Map.Entry<String, JsonNode> media : response.getValue().path("content").properties()) {
				checkSchema(status + " " + media.getKey(), media.getValue().path("schema"));
			}
		}
	}

	private void checkComponents() {
		for (Map.Entry<String, JsonNode> schema : document.path("components").path("schemas").properties()) {
			String name = "schema " + schema.getKey();
			requireText(schema.getValue(), "description", name);
			checkSchema(name, schema.getValue());
		}
	}

	/** Each field of an inline schema, of its items and of its parts; a referenced schema is a component. */
	private void checkSchema(String where, JsonNode schema) {
		if (schema.isMissingNode() || schema.has(REF)) {
			return;
		}
		for (Map.Entry<String, JsonNode> field : schema.path("properties").properties()) {
			String name = where + ": field " + field.getKey();
			if (!hasText(field.getValue(), "description") && !refersToDescribedSchema(field.getValue())) {
				missing.add(name + " has no description");
			}
			checkSchema(name, field.getValue());
		}
		checkSchema(where + "[]", schema.path("items"));
		for (String composition : COMPOSITIONS) {
			for (JsonNode part : schema.path(composition)) {
				checkSchema(where, part);
			}
		}
	}

	private boolean refersToDescribedSchema(JsonNode schema) {
		String ref = schema.path(REF).asString("");
		return ref.startsWith(SCHEMAS_REF) && hasText(
				document.path("components").path("schemas").path(ref.substring(SCHEMAS_REF.length())), "description");
	}

	private boolean hasTag(String name) {
		for (JsonNode tag : document.path("tags")) {
			if (tag.path("name").asString().equals(name)) {
				return hasText(tag, "description");
			}
		}
		return false;
	}

	private void requireText(JsonNode node, String field, String where) {
		if (!hasText(node, field)) {
			missing.add(where + ": has no " + field);
		}
	}

	private static boolean isReasonPhrase(String statusCode, String description) {
		if (!statusCode.chars().allMatch(Character::isDigit)) {
			return false;
		}
		HttpStatus status = HttpStatus.resolve(Integer.parseInt(statusCode));
		return status != null && description.equals(status.getReasonPhrase());
	}

	private static boolean hasText(JsonNode node, String field) {
		return !node.path(field).asString("").isBlank();
	}

}
