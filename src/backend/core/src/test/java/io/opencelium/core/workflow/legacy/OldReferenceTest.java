package io.opencelium.core.workflow.legacy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.node.ObjectNode;

import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.method;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.withFields;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.withSteps;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.withXmlResponse;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

/// The forms of an old reference as the full value of a field. `#FFCFB5` is the color of `tickets_read_1`.
class OldReferenceTest {

	private static final String COLOR = "#FFCFB5";

	private static final String READER = "objects_make_1";

	private static final String TITLE = "/draft/nodes/" + READER + "/request/body/title";

	@ParameterizedTest(name = "{0}: {1}")
	@CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
			a field of the response      | #FFCFB5.(response).body.$.result[0].id     | {#tickets_read_1.rs.body.$.result[0].id}
			braces around the reference  | {%#FFCFB5.(response).body.$.result[0].id%} | {#tickets_read_1.rs.body.$.result[0].id}
			a field of the request       | #FFCFB5.(request).body.$.title             | {#tickets_read_1.rq.body.$.title}
			a header of the response     | #FFCFB5.(response).header.$.Location       | {#tickets_read_1.rs.header.$.Location}
			a header with a hyphen       | #FFCFB5.(response).header.$.X-Request-Id   | {#tickets_read_1.rs.header.$.X-Request-Id}
			a header of the request      | #FFCFB5.(request).header.$.Accept          | {#tickets_read_1.rq.header.$.Accept}
			the status code              | #FFCFB5.(response).status                  | {#tickets_read_1.rs.status}
			success                      | #FFCFB5.(response).success.result[0].id    | {#tickets_read_1.rs.body.$.result[0].id}
			success with each element    | #FFCFB5.(response).success.result[].id     | {#tickets_read_1.rs.body.$.result[*].id}
			each element with []         | #FFCFB5.(response).body.$.result[].id      | {#tickets_read_1.rs.body.$.result[*].id}
			each element with [*]        | #FFCFB5.(response).body.$.result[*].id     | {#tickets_read_1.rs.body.$.result[*].id}
			each element of 2 lists      | #FFCFB5.(response).body.$.a[].b[2].c[]     | {#tickets_read_1.rs.body.$.a[*].b[2].c[*]}
			a name with a dollar sign    | #FFCFB5.(response).body.$.$poolId          | {#tickets_read_1.rs.body.$['$poolId']}
			a dollar sign in the path    | #FFCFB5.(response).body.$.a[0].$poolId.id  | {#tickets_read_1.rs.body.$.a[0]['$poolId'].id}
			names with a colon           | #FFCFB5.(response).body.$.amp:ap.amp:id    | {#tickets_read_1.rs.body.$['amp:ap']['amp:id']}
			success and a colon          | #FFCFB5.(response).success.amp:ap          | {#tickets_read_1.rs.body.$['amp:ap']}
			a global variable            | {{global.limit.max}}                       | {#global.limit.$.max}
			a path in a global variable  | {{global.limit.days[0].$max}}              | {#global.limit.$.days[0]['$max']}
			""")
	void convertGivesTheReferenceOfAWorkflowWhenTheValueIsAnOldReferenceWithARule(String rule, String old,
			String reference) {
		ConvertedTemplate converted = ConvertedTemplate.of(withAReader(tickets(), "{ \"id\": \"" + old + "\" }"));

		assertThat(converted.fieldsOfTheBody(READER)).containsEntry("id", reference);
		assertThat(converted.stopScripts()).isEmpty();
		assertThat(converted.warnings()).isEmpty();
	}

	@Test
	void convertGivesTheReferenceToTheFullGlobalVariableWhenTheOldReferenceHasNoPath() {
		ConvertedTemplate converted = ConvertedTemplate
			.of(withAReader(tickets(), "{ \"id\": \"{{global.limit}}\" }"));

		assertThat(converted.fieldsOfTheBody(READER)).containsEntry("id", "{#global.limit}");
		assertThat(converted.stopScripts()).isEmpty();
	}

	/// The correct reference in the same body shows that the stop script is only for the other form.
	@ParameterizedTest(name = "{0}: {1}")
	@CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
			an unknown color              | #00AA11.(response).body.$.id
			an unknown color in braces    | {%#00AA11.(response).body.$.id%}
			the response of an error      | #FFCFB5.(response).fail.message
			a letter without a LOOP       | #FFCFB5.(response).body.$.result[i].id
			a status code of the request  | #FFCFB5.(request).status
			an unknown part               | #FFCFB5.(response).cookie.$.id
			the name of a field of a LOOP | #FFCFB5.(response).body.$.result[0].name~
			2 references                  | #FFCFB5.(response).body.$.a;#FFCFB5.(response).body.$.b
			a variable that is not global | {{local.limit.max}}
			a variable without a kind     | {{limit}}
			""")
	void convertGivesAStopScriptInPlaceOfOnlyThisValueWhenTheOldReferenceHasNoRule(String rule, String old) {
		ConvertedTemplate converted = ConvertedTemplate
			.of(withAReader(tickets(), "{ \"title\": \"" + old + "\", \"id\": \"#FFCFB5.(response).body.$.id\" }"));

		assertThat(converted.stopScripts()).containsOnlyKeys(TITLE);
		assertThat(converted.warningTuples()).containsExactly(tuple(READER, TITLE, "stop-script"));
		assertThat(converted.fieldsOfTheBody(READER)).containsEntry("id", "{#tickets_read_1.rs.body.$.id}");
	}

	@Test
	void convertGivesAStopScriptWhen2MethodsHaveTheColorOfTheReference() {
		ConvertedTemplate converted = ConvertedTemplate
			.of(withSteps(tickets(), method("1", "tickets.find").put("color", "#9EC798"),
					method("2", "tickets.close").put("color", "#9EC798"), withFields(method("3", "objects.make"), """
							{ "title": "#9EC798.(response).body.$.id", "id": "#FFCFB5.(response).body.$.id" }""")));

		assertThat(converted.stopScripts()).containsOnlyKeys(TITLE);
		assertThat(converted.fieldsOfTheBody(READER)).containsEntry("id", "{#tickets_read_1.rs.body.$.id}");
	}

	/// A path reads only JSON, but the status code has no path.
	@Test
	void convertGivesAStopScriptOnlyForThePathIntoTheBodyWhenTheResponseIsXml() {
		ConvertedTemplate converted = ConvertedTemplate.of(withAReader(withXmlResponse(tickets()), """
				{ "title": "#FFCFB5.(response).body.$.ticket.id", "status": "#FFCFB5.(response).status" }"""));

		assertThat(converted.stopScripts()).containsOnlyKeys(TITLE);
		assertThat(converted.fieldsOfTheBody(READER)).containsEntry("status", "{#tickets_read_1.rs.status}");
	}

	private static ObjectNode tickets() {
		return method("0", "tickets.read").put("color", COLOR);
	}

	private static ObjectNode withAReader(ObjectNode first, String fields) {
		return withSteps(first, withFields(method("1", "objects.make"), fields));
	}

}
