package io.opencelium.execution.authentication;

import java.util.List;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** The parts of a request that a message about the request can name. */
class RequestFactsTest {

	/** The host can be the name of an internal system, and a filter in a path can hold a credential. */
	@Test
	void toStringShowsTheItemNamesAndOnlyTheNumberOfPathsWhenTheFactsHaveAHostAndAPath() {
		RequestFacts facts = new RequestFacts("desk.example.com", List.of("apiKey"),
				List.of("body.$.errors[?(@.user == 'jane')].code"));

		assertEquals("RequestFacts[items=[apiKey], paths=1]", facts.toString());
	}

}
