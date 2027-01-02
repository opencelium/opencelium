package io.opencelium.core.workflow.legacy;

import java.util.Map;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fixture.OldTemplateFiles;

import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.condition;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.container;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.httpRequest;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.method;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.methodOfOpenCelium4;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.webhook;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.withEndpoint;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.withFields;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.withFromAndTo;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.withHeader;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.withSteps;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.withXmlResponse;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/// The places of an old reference, and the step that reads it. `#FFCFB5` is the color of `tickets_read_1`.
class ReferenceConversionTest {

	private static final String COLOR = "#FFCFB5";

	private static final String OTHER_COLOR = "#9EC798";

	private static final String MARKER = "Marker4711";

	private static final String READER = "objects_make_1";

	private static final String NODE = "/draft/nodes/" + READER;

	@Test
	void convertGivesTheReferenceInEachPartOfTheRequestWhenTheOldRequestHasItThere() {
		ObjectNode reader = withFields(withHeader(withEndpoint(method("1", "objects.make"),
				"{url}/tickets/{%#FFCFB5.(response).body.$.id%}/notes?id={%#FFCFB5.(response).body.$.ids[]%}"
						+ "&region={{global.region.code}}&state=open"),
				"{ \"X-Ticket\": \"#FFCFB5.(response).header.$.Location\", \"X-Kind\": \"a\" }"), """
						{ "title": "New", "params": { "ids": [ 5, "#FFCFB5.(response).body.$.id" ] } }""");

		ConvertedTemplate converted = ConvertedTemplate.of(withSteps(tickets(), reader));

		assertThat(converted.node(READER)).containsEntry("url",
				"{url}/tickets/{#tickets_read_1.rs.body.$.id}/notes");
		assertThat(converted.requestOf(READER)).isEqualTo(WorkflowRequests.fieldsOf("""
				{ "query": { "id": "{#tickets_read_1.rs.body.$.ids[*]}", "region": "{#global.region.$.code}",
				             "state": "open" },
				  "header": { "X-Ticket": "{#tickets_read_1.rs.header.$.Location}", "X-Kind": "a" },
				  "body": { "title": "New", "params": { "ids": [ 5, "{#tickets_read_1.rs.body.$.id}" ] } } }
				"""));
		assertThat(converted.stopScripts()).isEmpty();
		assertThat(converted.warnings()).isEmpty();
	}

	/// The text `{#draft}` of the old file is no reference, so it gets its escape.
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
			Ticket {%#FFCFB5.(response).body.$.id%} is open              | Ticket {#tickets_read_1.rs.body.$.id} is open
			{%#FFCFB5.(response).body.$.a%}-{%#FFCFB5.(response).status%} | {#tickets_read_1.rs.body.$.a}-{#tickets_read_1.rs.status}
			{team}: {{global.limit.max}} of {{global.limit.all}}         | {team}: {#global.limit.$.max} of {#global.limit.$.all}
			see {#draft}: {%#FFCFB5.(response).body.$.id%}               | see {##draft}: {#tickets_read_1.rs.body.$.id}
			""")
	void convertKeepsTheTextAroundTheReferencesWhenAValueHasMoreText(String old, String text) {
		ObjectNode reader = withFields(withHeader(method("1", "objects.make"), "{ \"X-Note\": \"" + old + "\" }"),
				"{ \"title\": \"" + old + "\" }");

		ConvertedTemplate converted = ConvertedTemplate.of(withSteps(tickets(), reader));

		assertThat(converted.requestOf(READER)).isEqualTo(WorkflowRequests
			.fieldsOf("{ \"header\": { \"X-Note\": \"" + text + "\" }, \"body\": { \"title\": \"" + text + "\" } }"));
		assertThat(converted.stopScripts()).isEmpty();
	}

	/// A colon in the path starts a path parameter, but a colon in a reference is a part of a name.
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
			{url}/teams:1/{%#FFCFB5.(response).body.$.amp:id%}      | {url}/teams\\:1/{#tickets_read_1.rs.body.$['amp:id']}
			{url}/notes/{#draft}/{%#FFCFB5.(response).body.$.id%}   | {url}/notes/{##draft}/{#tickets_read_1.rs.body.$.id}
			{url}/{{global.region.code}}/tickets                    | {url}/{#global.region.$.code}/tickets
			{%#FFCFB5.(response).body.$.href%}                      | {#tickets_read_1.rs.body.$.href}
			""")
	void convertGivesTheUrlWithTheReferenceAndTheOtherEscapesWhenThePathHasAnOldReference(String endpoint,
			String url) {
		ConvertedTemplate converted = ConvertedTemplate
			.of(withSteps(tickets(), withEndpoint(method("1", "objects.make"), endpoint),
					withEndpoint(httpRequest("2", "notify"),
							"https://api.example.com/messages/{%#FFCFB5.(response).body.$.id%}")));

		assertThat(converted.node(READER)).containsEntry("url", url);
		assertThat(converted.node("notify_1")).containsEntry("url",
				"https://api.example.com/messages/{#tickets_read_1.rs.body.$.id}");
		assertThat(converted.stopScripts()).isEmpty();
	}

	/// A value with a reference is no typed credential.
	@Test
	void convertKeepsTheHeaderAuthorizationWhenItsValueHasAnOldReference() {
		ObjectNode reader = withHeader(method("1", "objects.make"),
				"{ \"Authorization\": \"Bearer {%#FFCFB5.(response).body.$.token%}\" }");

		ConvertedTemplate converted = ConvertedTemplate.of(withSteps(tickets(), reader));

		assertThat(converted.requestOf(READER)).containsEntry("header",
				WorkflowRequests.fieldsOf("{ \"Authorization\": \"Bearer {#tickets_read_1.rs.body.$.token}\" }"));
		assertThat(converted.order()).extracting(ConvertedTemplate::aliasOf)
			.containsExactly("tickets_read_1", READER);
		assertThat(converted.stopScripts()).isEmpty();
	}

	@Test
	void convertGives1StopScriptWithoutTheOtherTextInPlaceOfTheFullValueWhenOnly1OfItsReferencesHasARule() {
		ObjectNode reader = withFields(method("1", "objects.make"), """
				{ "title": "%s {%%#FFCFB5.(response).body.$.id%%} {%%#00AA11.(response).body.$.id%%}",
				  "id": "{%%#FFCFB5.(response).body.$.id%%}" }""".formatted(MARKER));

		ConvertedTemplate converted = ConvertedTemplate.of(withSteps(tickets(), reader));

		assertThat(converted.stopScripts()).containsOnlyKeys(NODE + "/request/body/title");
		assertThat(converted.fieldsOfTheBody(READER)).containsEntry("id", "{#tickets_read_1.rs.body.$.id}");
		assertThat(converted.eachText()).doesNotContain(MARKER);
	}

	@Test
	void convertGivesAStopScriptInPlaceOfOnlyTheUrlWhenItsPathHasAnUnknownColor() {
		ObjectNode reader = withEndpoint(method("1", "objects.make"), "{url}/tickets/{%#00AA11.(response).body.$.id%}"
				+ "?id={%#FFCFB5.(response).body.$.id%}");

		ConvertedTemplate converted = ConvertedTemplate.of(withSteps(tickets(), reader));

		assertThat(converted.stopScripts()).containsOnlyKeys(NODE + "/url");
		assertThat(converted.warningTuples()).containsExactly(tuple(READER, NODE + "/url", "stop-script"));
		assertThat(converted.requestOf(READER)).containsEntry("query",
				WorkflowRequests.fieldsOf("{ \"id\": \"{#tickets_read_1.rs.body.$.id}\" }"));
	}

	/// Without the braces, the end of the reference is not clear. As a text, the request would go to another URL.
	@Test
	void convertGivesAStopScriptWhenAReferenceWithoutBracesIsOnlyAPartOfTheTextOrOfTheUrl() {
		ObjectNode reader = withFields(
				withEndpoint(method("1", "objects.make"), "{url}/tickets/#FFCFB5.(response).body.$.id/notes"), """
						{ "title": "Ticket #FFCFB5.(response).body.$.id is open",
						  "id": "#FFCFB5.(response).body.$.id" }""");

		ConvertedTemplate converted = ConvertedTemplate.of(withSteps(tickets(), reader));

		assertThat(converted.stopScripts()).containsOnlyKeys(NODE + "/url", NODE + "/request/body/title");
		assertThat(converted.fieldsOfTheBody(READER)).containsEntry("id", "{#tickets_read_1.rs.body.$.id}");
		assertThat(converted.eachText()).doesNotContain("is open");
		assertThat(converted.causes())
			.isEqualTo(Map.of(NODE + "/url", "unknown-source", NODE + "/request/body/title", "unknown-source"));
	}

	/// The old engine fills the URL before it is decoded, so it sends each of these references as a text.
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "%23FFCFB5.(response).body.$.id", "%7B%25%23FFCFB5.(response).body.$.id%25%7D",
			"%7B%25#FFCFB5.(response).body.$.id%25%7D", "%7B%7Bglobal.limit.max%7D%7D", "%24%7BticketId:string%7D" })
	void convertGivesAStopScriptInPlaceOfTheParameterWhenItsReferenceIsPercentEncoded(String value) {
		ObjectNode reader = withEndpoint(method("1", "objects.make"),
				"{url}/tickets?note=" + value + "&id={%#FFCFB5.(response).body.$.id%}");

		ConvertedTemplate converted = ConvertedTemplate.of(withSteps(tickets(), reader));

		assertThat(converted.stopScripts()).containsOnlyKeys(NODE + "/request/query/note");
		assertThat(converted.warningTuples())
			.containsExactly(tuple(READER, NODE + "/request/query/note", "stop-script"));
		assertThat(ConvertedTemplate.objectOf(converted.requestOf(READER).get("query"))).containsEntry("id",
				"{#tickets_read_1.rs.body.$.id}");
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("stepsWithoutAnEarlierRequest")
	void convertGivesAStopScriptWhenTheColorNamesAStepWithoutAnEarlierRequest(String step, int stopScripts,
			ObjectNode file) {
		ConvertedTemplate converted = ConvertedTemplate.of(file);

		assertThat(converted.stopScripts()).containsKey(NODE + "/request/body/title").hasSize(stopScripts);
		assertThat(converted.fieldsOfTheBody(READER)).containsEntry("id", "{#tickets_read_1.rs.body.$.id}");
		assertThat(converted.causes()).containsEntry(NODE + "/request/body/title", "unknown-source");
	}

	static Stream<Arguments> stepsWithoutAnEarlierRequest() {
		return Stream.of(
				arguments("a later method", 1,
						withSteps(tickets(), readerOfTheOtherColor(),
								method("3", "tickets.close").put("color", OTHER_COLOR))),
				arguments("the method with the reference", 1,
						withSteps(tickets(), readerOfTheOtherColor().put("color", OTHER_COLOR))),
				arguments("a webhook step", 2,
						withSteps(tickets(), webhook("1", "start.billing").put("color", OTHER_COLOR),
								readerOfTheOtherColor())),
				arguments("a method with an unknown type", 2,
						withSteps(tickets(), method("1", "files.copy").put("methodType", "FTP").put("color", OTHER_COLOR),
								readerOfTheOtherColor())));
	}

	private static ObjectNode readerOfTheOtherColor() {
		return withFields(method("2", "objects.make"), """
				{ "title": "#9EC798.(response).body.$.id", "id": "#FFCFB5.(response).body.$.id" }""");
	}

	/// The status code is not in the body, so it has a rule.
	@Test
	void convertGivesTheCauseXmlResponseAtEachPlaceWhenTheReferencesReadTheBodyOfAnXmlResponse() {
		ObjectNode reader = withFields(withHeader(withEndpoint(method("2", "objects.make"),
				"{url}/users/{%#9EC798.(response).body.$.id%}?id={%#9EC798.(response).body.$.id%}"
						+ "&status={%#9EC798.(response).status%}"),
				"{ \"X-User\": \"#9EC798.(response).body.$.id\" }"), """
						{ "title": "User {%#9EC798.(response).body.$.name%}",
						  "ids": [ 5, "#9EC798.(response).success.user.id" ],
						  "id": "#FFCFB5.(response).body.$.id" }""");

		ConvertedTemplate converted = ConvertedTemplate.of(withSteps(tickets(),
				withXmlResponse(method("1", "users.read").put("color", OTHER_COLOR)), reader));

		assertThat(ConvertedTemplate.objectOf(converted.requestOf(READER).get("query"))).containsEntry("status",
				"{#users_read_1.rs.status}");
		assertThat(converted.causes()).isEqualTo(Map.of(NODE + "/url", "xml-response", NODE + "/request/query/id",
				"xml-response", NODE + "/request/header/X-User", "xml-response", NODE + "/request/body/title",
				"xml-response", NODE + "/request/body/ids/1", "xml-response"));
	}

	@ParameterizedTest(name = "{0}: {1}")
	@CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
			an unknown color               | #00AA11.(response).body.$.id
			an unknown color in braces     | {%#00AA11.(response).body.$.id%}
			a color of 2 methods           | #B3E5FC.(response).body.$.id
			a color without its first sign | {%FFCFB5.(response).body.$.id%}
			a variable that is not global  | {{limits.max}}
			a webhook name with a space    | ${ticket id}
			a path with an empty name      | #FFCFB5.(response).body.$.a..b
			""")
	void convertGivesTheCauseUnknownSourceWhenTheColorIsUnknownOrTheReferenceIsIncorrect(String rule, String old) {
		ObjectNode reader = withFields(method("3", "objects.make"),
				"{ \"title\": \"" + old + "\", \"id\": \"#FFCFB5.(response).body.$.id\" }");

		ConvertedTemplate converted = ConvertedTemplate
			.of(withSteps(tickets(), method("1", "tickets.find").put("color", "#B3E5FC"),
					method("2", "tickets.close").put("color", "#B3E5FC"), reader));

		assertThat(converted.causes()).isEqualTo(Map.of(NODE + "/request/body/title", "unknown-source"));
	}

	@ParameterizedTest(name = "without {0}")
	@ValueSource(strings = { "method", "endpoint" })
	void convertGivesTheCauseUnknownSourceWhenTheColorIsOfAStepWithoutAnHttpMethodOrAUrl(String field) {
		ObjectNode incomplete = method("1", "tickets.close").put("color", OTHER_COLOR);
		((ObjectNode) incomplete.get("request")).remove(field);

		ConvertedTemplate converted = ConvertedTemplate.of(withSteps(tickets(), incomplete, readerOfTheOtherColor()));

		assertThat(converted.causes())
			.isEqualTo(Map.of("/draft/nodes/script_1", "refused", NODE + "/request/body/title", "unknown-source"));
	}

	/// The old engine gives an empty value for a method in an IF that did not execute. In the path of a URL, an empty
	/// value would name another object.
	@Test
	void convertPermitsAMissingValueOnlyOutsideThePathOfTheUrlWhenTheMethodIsInAnIfThatIsNotAroundTheReader() {
		ObjectNode reader = withFields(withHeader(withEndpoint(method("2", "objects.make"),
				"{url}/objects/{%#9EC798.(response).body.$.id%}?from={%#9EC798.(response).body.$.id%}"),
				"{ \"X-Status\": \"Status {%#9EC798.(response).status%}\" }"), """
						{ "id": "#9EC798.(request).body.$.id", "ticket": "#FFCFB5.(response).body.$.id" }""");

		ConvertedTemplate converted = ConvertedTemplate.of(withSteps(tickets(), condition("1"),
				method("1_0", "objects.find").put("color", OTHER_COLOR), reader));

		assertThat(converted.node(READER)).containsEntry("url", "{url}/objects/{#objects_find_1.rs.body.$.id}");
		assertThat(converted.requestOf(READER)).isEqualTo(WorkflowRequests.fieldsOf("""
				{ "query": { "from": "{#objects_find_1.rs.body.$.id?}" },
				  "header": { "X-Status": "Status {#objects_find_1.rs.status?}" },
				  "body": { "id": "{#objects_find_1.rq.body.$.id?}", "ticket": "{#tickets_read_1.rs.body.$.id}" } }
				"""));
		assertThat(converted.stopScripts()).isEmpty();
	}

	@Test
	void convertPermitsNoMissingValueWhenTheIfOfTheMethodIsAlsoAroundTheReader() {
		String fields = "{ \"id\": \"#9EC798.(response).body.$.id\" }";

		ConvertedTemplate converted = ConvertedTemplate.of(withSteps(condition("0"),
				method("0_0", "objects.find").put("color", OTHER_COLOR),
				withFields(method("0_1", "objects.make"), fields), condition("0_2"),
				withFields(method("0_2_0", "objects.make"), fields)));

		assertThat(converted.fieldsOfTheBody("objects_make_1")).as("in the same IF")
			.containsEntry("id", "{#objects_find_1.rs.body.$.id}");
		assertThat(converted.fieldsOfTheBody("objects_make_2")).as("in an IF in this IF")
			.containsEntry("id", "{#objects_find_1.rs.body.$.id}");
	}

	@Test
	void convertNamesTheMethodOfTheOtherContainerWhenTheStepsAreIn2Containers() {
		ObjectNode from = container(OldTemplateFiles.DESK, "Service Desk",
				methodOfOpenCelium4("0", "tickets.read").put("color", COLOR));
		ObjectNode to = container(OldTemplateFiles.CMDB, "CMDB",
				withFields(methodOfOpenCelium4("0", "objects.make"), """
						{ "id": "#FFCFB5.(response).success.result[0].id" }"""));

		ConvertedTemplate converted = ConvertedTemplate.of(withFromAndTo(from, to));

		assertThat(converted.fieldsOfTheBody(READER)).containsEntry("id", "{#tickets_read_1.rs.body.$.result[0].id}");
		assertThat(converted.stopScripts()).isEmpty();
	}

	/// The old engine fills the URL, and the text is decoded after that.
	@Test
	void convertDecodesTheTextsAroundTheReferencesWhenAValueOfTheQueryIsPercentEncoded() {
		ObjectNode reader = withEndpoint(method("1", "objects.make"), "{url}/tickets"
				+ "?filter=active%3Dtrue%5Eid%3D{%#FFCFB5.(response).body.$.id%}"
				+ "%5Eowner%3D{%#FFCFB5.(response).body.$.owner%}%5Estate%3Dopen"
				+ "&share=100%{%#FFCFB5.(response).body.$.share%}");

		ConvertedTemplate converted = ConvertedTemplate.of(withSteps(tickets(), reader));

		assertThat(ConvertedTemplate.objectOf(converted.requestOf(READER).get("query")))
			.containsEntry("filter", "active=true^id={#tickets_read_1.rs.body.$.id}"
					+ "^owner={#tickets_read_1.rs.body.$.owner}^state=open")
			.containsEntry("share", "100%{#tickets_read_1.rs.body.$.share}");
		assertThat(converted.stopScripts()).isEmpty();
	}

	/// Only `@{x}` is a paging value. An `@` before a reference is a part of the text, for example of an address.
	@Test
	void convertKeepsTheAtSignWhenAReferenceFollowsIt() {
		String byColor = "user@{%#FFCFB5.(response).body.$.domain%}";
		String byVariable = "user@{{global.mail.domain}}";
		ObjectNode reader = withFields(withHeader(withEndpoint(method("1", "objects.make"),
				"{url}/users/" + byColor + "/" + byVariable + "?to=" + byColor + "&from=" + byVariable),
				"{ \"X-To\": \"" + byColor + "\", \"X-From\": \"" + byVariable + "\" }"),
				"{ \"to\": \"" + byColor + "\", \"from\": \"" + byVariable + "\" }");

		ConvertedTemplate converted = ConvertedTemplate.of(withSteps(tickets(), reader));

		assertThat(converted.node(READER)).containsEntry("url",
				"{url}/users/user@{#tickets_read_1.rs.body.$.domain}/user@{#global.mail.$.domain}");
		assertThat(converted.requestOf(READER)).isEqualTo(WorkflowRequests.fieldsOf("""
				{ "query": { "to": "user@{#tickets_read_1.rs.body.$.domain}", "from": "user@{#global.mail.$.domain}" },
				  "header": { "X-To": "user@{#tickets_read_1.rs.body.$.domain}",
				              "X-From": "user@{#global.mail.$.domain}" },
				  "body": { "to": "user@{#tickets_read_1.rs.body.$.domain}", "from": "user@{#global.mail.$.domain}" } }
				"""));
		assertThat(converted.stopScripts()).isEmpty();
		assertThat(converted.warnings()).isEmpty();
	}

	private static ObjectNode tickets() {
		return method("0", "tickets.read").put("color", COLOR);
	}

}
