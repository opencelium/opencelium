package io.opencelium.core.config.apidocs;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import io.opencelium.core.testsupport.OpenApiDescriptionCheck;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The build check of the OpenAPI document names each missing mandatory item, and it passes a document that has each
 * item.
 */
class OpenApiDescriptionCheckTest {

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private static final String COMPLETE = """
			{
			  "tags": [{"name": "Things", "description": "The things."}],
			  "paths": {
			    "/api/things/{id}": {
			      "put": {
			        "tags": ["Things"], "summary": "Change a thing", "description": "Changes a thing.",
			        "security": [{"sessionJwt": []}],
			        "parameters": [{"name": "id", "in": "path", "description": "The thing ID."}],
			        "requestBody": {"content": {"application/json": {"schema": {"$ref": "#/components/schemas/Thing"}}}},
			        "responses": {
			          "200": {"description": "The changed thing.",
			            "content": {"application/json": {"schema": {"type": "object",
			              "properties": {"thing": {"$ref": "#/components/schemas/Thing"}}}}}},
			          "404": {"description": "thing-not-found: no thing has the ID."}
			        }
			      }
			    }
			  },
			  "components": {"schemas": {"Thing": {"description": "A thing.",
			    "properties": {"name": {"type": "string", "description": "The name."},
			      "parts": {"type": "array", "description": "The parts.",
			        "items": {"type": "object", "properties": {"size": {"type": "integer", "description": "The size."}}}}}}}}
			}
			""";

	@Test
	void aDocumentWithEachMandatoryItemPasses() {
		assertThat(OpenApiDescriptionCheck.missingItems(JSON.readTree(COMPLETE))).isEmpty();
	}

	@Test
	void eachMissingItemIsNamedWithItsEndpoint() {
		String incomplete = """
				{
				  "tags": [{"name": "Things"}],
				  "paths": {
				    "/api/things/{id}": {
				      "put": {
				        "tags": ["Things", "More"],
				        "parameters": [{"name": "id", "in": "path"}],
				        "responses": {
				          "200": {"content": {"application/json": {"schema": {"type": "object",
				            "properties": {"name": {"type": "string"}}}}}},
				          "409": {"description": "Conflict"},
				          "default": {"description": "Another error."}
				        }
				      }
				    }
				  },
				  "components": {"schemas": {"Thing": {"properties": {"parts": {"type": "array",
				    "items": {"type": "object", "properties": {"size": {"type": "integer"}}}}}}}}
				}
				""";

		JsonNode document = JSON.readTree(incomplete);

		assertThat(OpenApiDescriptionCheck.missingItems(document)).containsExactlyInAnyOrder(
				"endpoint group Things: has no description",
				"PUT /api/things/{id}: is in 2 endpoint groups, not in 1",
				"PUT /api/things/{id}: the endpoint group Things has no description",
				"PUT /api/things/{id}: the endpoint group More has no description",
				"PUT /api/things/{id}: has no summary",
				"PUT /api/things/{id}: has no description",
				"PUT /api/things/{id}: names no token",
				"PUT /api/things/{id}: parameter id: has no description",
				"PUT /api/things/{id}: status code 200: has no description",
				"PUT /api/things/{id}: status code 200 application/json: field name has no description",
				"PUT /api/things/{id}: status code 409: has only the reason phrase as its description",
				"PUT /api/things/{id}: status code default is not a status code",
				"schema Thing: has no description",
				"schema Thing: field parts has no description",
				"schema Thing: field parts[]: field size has no description");
	}

}
