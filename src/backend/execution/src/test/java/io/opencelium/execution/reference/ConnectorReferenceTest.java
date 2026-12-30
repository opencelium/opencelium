package io.opencelium.execution.reference;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.execution.reference.ConnectorValuePart.GlobalVariable;
import io.opencelium.execution.reference.ConnectorValuePart.Incorrect;
import io.opencelium.execution.reference.ConnectorValuePart.Text;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.params.provider.Arguments.arguments;

class ConnectorReferenceTest {

	@ParameterizedTest(name = "{0}")
	@MethodSource("references")
	void readTextGivesEachReferenceAndTheTextAroundItWhenTheReferencesAreCorrect(String text,
			List<ConnectorValuePart> parts) {
		assertEquals(parts, partsOf(text));
	}

	static Stream<Arguments> references() {
		return Stream.of(arguments("{#global.deskUrl}", List.of(new GlobalVariable("deskUrl"))),
				arguments("{#global.DESK-url_2}", List.of(new GlobalVariable("DESK-url_2"))),
				arguments("{#global.deskUrl}/api", List.of(new GlobalVariable("deskUrl"), new Text("/api"))),
				arguments("https://{#global.host}:{#global.port}/api",
						List.of(new Text("https://"), new GlobalVariable("host"), new Text(":"),
								new GlobalVariable("port"), new Text("/api"))),
				arguments("{#global.team}{#global.team}",
						List.of(new GlobalVariable("team"), new GlobalVariable("team"))),
				arguments("{{#global.team}}",
						List.of(new Text("{"), new GlobalVariable("team"), new Text("}"))),
				arguments("{#login.body.$.id}{#global.team}",
						List.of(new Text("{#login.body.$.id}"), new GlobalVariable("team"))));
	}

	@ParameterizedTest
	@ValueSource(strings = { "https://desk.example.com", " {url}/\\{team} ", "{eu:1}", "{#", "{#global}",
			"{#globals.team}", "{#login.body.$.access_token}", "{#createCI_1.rs.body.$.id}", "{##global.team}",
			"#global.team" })
	void readTextGivesTheTextAsItIsWhenItHasNoStartOfAReferenceToAGlobalVariable(String text) {
		assertEquals(List.of(new Text(text)), partsOf(text));
	}

	@ParameterizedTest
	@ValueSource(strings = { "{#global.desk.$.url}", "{#global.desk.$}", "{#global.desk.url}", "{#global.desk?}",
			"{#global.desk[0]}", "{#global.desk.$['a}b']}", "{#global.desk", "{#global.", "{#global.}",
			"{#global. desk}", "{#global.desk }", "{#global.desk url}", "{#global.{#global.desk}}",
			"https://{#global.desk.$.host}/api", "{#global.desk}{#global.team" })
	void readTextGivesAnIncorrectPartWhenAStartOfAReferenceHasAnotherForm(String text) {
		assertTrue(partsOf(text).contains(new Incorrect()));
	}

	@Test
	void toStringShowsNoTextAndNoNameWhenAPartHasOne() {
		assertAll(() -> assertFalse(new Text("a-credential").toString().contains("a-credential")),
				() -> assertFalse(new GlobalVariable("deskUrl").toString().contains("deskUrl")));
	}

	private static List<ConnectorValuePart> partsOf(String text) {
		List<ConnectorValuePart> parts = new ArrayList<>();
		ConnectorValuePart.readText(text).forEach(parts::add);
		return parts;
	}

}
