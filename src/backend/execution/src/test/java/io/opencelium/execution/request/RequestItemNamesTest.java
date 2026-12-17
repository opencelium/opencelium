package io.opencelium.execution.request;

import java.util.List;

import org.junit.jupiter.api.Test;

import io.opencelium.common.invoker.Body;
import io.opencelium.common.invoker.Field;
import io.opencelium.common.invoker.Header;
import io.opencelium.common.invoker.Items;
import io.opencelium.common.invoker.Parameter;
import io.opencelium.common.invoker.Request;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The names of the items that a request names are the items that the Request Builder takes a value for: the
 * placeholders of the URL, of the default value of each parameter and of each field at each depth, also of
 * {@code items}, and of each header that the HTTP client does not set itself. The authentication steps that a request needs follow
 * from these names, so a name that the builder does not use would send a step that the request does not need. The query
 * of a GraphQL body is plain text, and a text with an incorrect placeholder gives the names before it.
 */
class RequestItemNamesTest {

	@Test
	void ofGivesTheNamesInTheOrderOfTheTextsWhenTheRequestNamesItemsInTheUrlAParameterAHeaderAndABody() {
		Body body = new Body("application/json", "object", null,
				List.of(field("subject", "{subject}"),
						new Field("owner", null, "object", null, false, null, List.of(field("id", "{ownerId}")), null,
								null),
						new Field("tags", null, "array", null, false, null, List.of(),
								new Items("object", null, null, List.of(field("name", "{tagName}")), null), null)),
				null);
		Request request = new Request("POST", "{url}/teams/:team/status",
				List.of(parameter("team", "path", "{teamId}"), parameter("limit", "query", "{limit}")),
				List.of(new Header("Authorization", null, "Bearer {accessToken}")), body);

		List<String> names = List.copyOf(RequestItemNames.of(request));

		assertEquals(List.of("url", "teamId", "limit", "accessToken", "subject", "ownerId", "tagName"), names);
	}

	@Test
	void ofGivesTheNamesOfTheItemsOfTheBodyWhenTheBodyIsAnArray() {
		Body body = new Body("application/json", "array", null, List.of(),
				new Items("object", null, null, List.of(field("id", "{rowId}")),
						null));
		Request request = new Request("POST", "{url}/rows", List.of(), List.of(), body);

		assertEquals(List.of("url", "rowId"), List.copyOf(RequestItemNames.of(request)));
	}

	@Test
	void ofGivesEachNameOnceWhenTheRequestNamesAnItemInManyPlaces() {
		Request request = new Request("GET", "{url}/{tenant}", List.of(parameter("tenant", "query", "{tenant}")),
				List.of(new Header("X-Tenant", null, "{tenant}")), null);

		assertEquals(List.of("url", "tenant"), List.copyOf(RequestItemNames.of(request)));
	}

	/** The query of a GraphQL body has braces that are no placeholders; the other fields of the body are read. */
	@Test
	void ofSkipsTheQueryTextAndReadsTheOtherFieldsWhenTheBodyIsGraphql() {
		Body body = new Body("application/json", "object", true,
				List.of(field("query", "query { user(id: $id) { name } }"), field("operationName", "{operation}")),
				null);
		Request request = new Request("POST", "{url}/graphql", List.of(), List.of(), body);

		assertEquals(List.of("url", "operation"), List.copyOf(RequestItemNames.of(request)));
	}

	@Test
	void ofReadsTheFieldQueryWhenTheBodyIsNotGraphql() {
		Body body = new Body("application/json", "object", null, List.of(field("query", "{searchText}")), null);
		Request request = new Request("POST", "{url}/search", List.of(), List.of(), body);

		assertEquals(List.of("url", "searchText"), List.copyOf(RequestItemNames.of(request)));
	}

	/** The HTTP client sets these headers itself, so the builder takes no value for them. */
	@Test
	void ofSkipsTheHeadersThatTheHttpClientSetsItselfWhenTheRequestNamesItemsInThem() {
		Request request = new Request("GET", "{url}/status", List.of(),
				List.of(new Header("Host", null, "{hostName}"), new Header("CONTENT-LENGTH", null, "{size}"),
						new Header("Authorization", null, "{token}")),
				null);

		assertEquals(List.of("url", "token"), List.copyOf(RequestItemNames.of(request)));
	}

	@Test
	void ofGivesTheNamesBeforeTheIncorrectPlaceholderWhenATextHasOne() {
		Request request = new Request("GET", "{url}/status", List.of(),
				List.of(new Header("X-First", null, "{first} {broken"),
						new Header("X-Second", null, "{second}{#login.body.$.token}")),
				null);

		assertEquals(List.of("url", "first", "second"), List.copyOf(RequestItemNames.of(request)));
	}

	@Test
	void ofGivesOnlyTheUrlWhenTheRequestHasNoParametersNoHeadersAndNoBody() {
		Request request = new Request("GET", "{url}/status", null, null, null);

		assertEquals(List.of("url"), List.copyOf(RequestItemNames.of(request)));
	}

	@Test
	void ofGivesEachNameOnceInTheOrderOfTheTextWhenATextNamesItemsMoreThanOnce() {
		assertEquals(List.of("clientId", "accessToken"),
				List.copyOf(RequestItemNames.of("{clientId}:{accessToken}:{clientId}")));
	}

	@Test
	void ofGivesNoNameWhenTheBraceOfATextIsEscaped() {
		assertEquals(List.of(), List.copyOf(RequestItemNames.of("\\{notAnItem}")));
	}

	/** A field of the type {@code string} with the default value. */
	private static Field field(String name, String value) {
		return new Field(name, null, "string", null, false, null, null, null, value);
	}

	private static Parameter parameter(String name, String place, String value) {
		return new Parameter(name, place, "string", null, false, null, null, null, value);
	}

}
