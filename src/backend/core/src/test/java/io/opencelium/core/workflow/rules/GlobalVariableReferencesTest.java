package io.opencelium.core.workflow.rules;

import java.util.Collections;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import io.opencelium.core.workflow.GlobalVariableReference;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The places of the references to global variables in a stored workflow, for the start of a run. A run record keeps the
 * path of each error, and a workflow can have megabytes in 1 key around many texts. So a text gets the JSON Pointer of its
 * node when the keys on the way to it have more than 5,000 characters. All paths together have a limit too, because core
 * makes them before the checks of the run.
 */
class GlobalVariableReferencesTest {

	private static final String NODE = "/draft/nodes/request_1";

	/** The number of characters of the steps from the draft to a text in the field with the long key, without the key. */
	private static final int OTHER_CHARACTERS = "draftnodesrequest_1requestbody".length();

	@Test
	void eachNameOfATextHasThePathOfTheTextWhenTheKeysHave5000Characters() {
		String key = "k".repeat(5_000 - OTHER_CHARACTERS);

		List<GlobalVariableReference> references = referencesIn(Map.of(key, "{#global.team} {#global.limit} {#global.team}"));

		String path = NODE + "/request/body/" + key;
		assertThat(references).containsExactly(new GlobalVariableReference("team", "request_1", path),
				new GlobalVariableReference("limit", "request_1", path));
	}

	@Test
	void eachNameOfATextHasThePathOfTheNodeWhenTheKeysHaveMoreThan5000Characters() {
		String key = "k".repeat(5_001 - OTHER_CHARACTERS);

		List<GlobalVariableReference> references = referencesIn(Map.of(key, "{#global.team} {#global.limit}"));

		assertThat(references).containsExactly(new GlobalVariableReference("team", "request_1", NODE),
				new GlobalVariableReference("limit", "request_1", NODE));
	}

	/** 3,000 texts below a key of 4,900 characters: their paths would have almost 15 million characters. */
	@Test
	void theLastTextsHaveThePathOfTheNodeWhenThePathsOfAllTextsAreTooLongTogether() {
		List<GlobalVariableReference> references = referencesIn(
				Map.of("k".repeat(4_900), Collections.nCopies(3_000, "{#global.team}")));

		assertThat(references).as("the references").hasSize(3_000);
		assertThat(references.getFirst().path()).as("the path of the first text").endsWith("k/0");
		assertThat(references.getLast().path()).as("the path of the last text").isEqualTo(NODE);
		assertThat(references.stream().map(GlobalVariableReference::path).distinct().mapToLong(String::length).sum())
			.as("the characters of all paths").isLessThan(10_010_000);
	}

	private static List<GlobalVariableReference> referencesIn(Map<String, ?> body) {
		return WorkflowRules.globalVariableReferencesOf(Map.of("request_1", Map.of("type", "request", "method", "POST",
				"url", "https://api.example.com/tickets", "request", Map.of("body", body))));
	}

}
