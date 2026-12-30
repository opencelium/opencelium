package io.opencelium.core.connector.variables;

import java.util.UUID;

import org.springframework.test.web.servlet.assertj.MockMvcTester;

import io.opencelium.core.testsupport.GlobalVariableRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

/// Each text stays an error when a protected item can hold a reference to a secret global variable.
enum BrokenReference {

	UNKNOWN_NAME("url", "{#global.NAME}/api", "global-variable-not-usable"),

	PATH("url", "{#global.NAME.$.url}", "invalid-reference"),

	NO_END("url", "{#global.NAME", "invalid-reference"),

	EMPTY_TEXT("team", "{#global.NAME}", "global-variable-not-usable"),

	NULL("team", "{#global.NAME}", "global-variable-not-usable"),

	OBJECT("team", "{#global.NAME}", "global-variable-not-usable"),

	LIST("team", "{#global.NAME}", "global-variable-not-usable"),

	NUMBER_WITH_MORE_THAN_1000_DIGITS("team", "{#global.NAME}", "global-variable-not-usable"),

	WORKFLOW_LIMIT("team", "{#global.NAME}", "global-variable-not-usable"),

	SECRET_IN_A_PUBLIC_ITEM("team", "{#global.NAME}", "global-variable-not-usable"),

	NO_SECRET_IN_A_PROTECTED_ITEM("apiKey", "{#global.NAME}", "global-variable-not-usable"),

	TEXT_AROUND_A_SECRET("apiKey", "Bearer {#global.NAME}", "global-variable-not-usable"),

	MORE_THAN_100_REFERENCES("team", "{#global.NAME}".repeat(101), "too-many-references");

	private final String item;

	private final String text;

	private final String problem;

	BrokenReference(String item, String text, String problem) {
		this.item = item;
		this.text = text;
		this.problem = problem;
	}

	String item() {
		return item;
	}

	String problem() {
		return problem;
	}

	String makeTextFor(MockMvcTester mvc, LoggedInUser owner) {
		String name = GlobalVariableRequests.aName();
		String body = switch (this) {
			case UNKNOWN_NAME -> null;
			case PATH -> GlobalVariableRequests.body(name, "{\"url\": \"https://desk.example.com\"}").toString();
			case EMPTY_TEXT -> GlobalVariableRequests.body(name, "\"\"").toString();
			case NULL -> GlobalVariableRequests.body(name, "null").toString();
			case OBJECT -> GlobalVariableRequests.body(name, "{\"team\": \"blue\"}").toString();
			case LIST -> GlobalVariableRequests.body(name, "[\"blue\"]").toString();
			case NUMBER_WITH_MORE_THAN_1000_DIGITS -> GlobalVariableRequests.body(name, "1E+2000").toString();
			case WORKFLOW_LIMIT ->
				GlobalVariableRequests.limitedBody(name, "\"blue\"", aWorkflowOf(mvc, owner)).toString();
			case SECRET_IN_A_PUBLIC_ITEM, TEXT_AROUND_A_SECRET -> GlobalVariableRequests
				.secretBody(name, "Key-" + UUID.randomUUID(), "https://desk.example.com")
				.toString();
			case NO_END, NO_SECRET_IN_A_PROTECTED_ITEM, MORE_THAN_100_REFERENCES ->
				GlobalVariableRequests.body(name, "\"https://desk.example.com\"").toString();
		};
		if (body != null) {
			GlobalVariableRequests.keyOf(GlobalVariableRequests.make(mvc, owner.sessionJwt(), body));
		}
		return text.replace("NAME", name);
	}

	private static String aWorkflowOf(MockMvcTester mvc, LoggedInUser owner) {
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(),
				WorkflowFixture.withoutARequest().put("name", "Sync tickets").toString()));
	}

}
