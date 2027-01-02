package io.opencelium.core.workflow.rules;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;

import io.opencelium.core.workflow.GlobalVariableReference;
import io.opencelium.core.workflow.OpenPlace;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A run record keeps the path of each error, and a workflow can have megabytes in 1 key around many texts. So a long path
 * becomes the path of the node. All paths together have a limit too, because core makes them before the checks of the run.
 */
class GlobalVariableReferencesTest {

	private static final String NODE = "/draft/nodes/request_1";

	/** The number of characters of the steps from the draft to a text in the field with the long key, without the key. */
	private static final int OTHER_CHARACTERS = "draftnodesrequest_1requestbody".length();

	private static final Map<String, ?> STOP_SCRIPT = Map.of("$oc_script",
			Map.of("code", "throw new Error('Not converted: two-lists. Replace this script.');"));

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

	@Test
	void anOpenPlaceHasThePathOfItsPlaceWhenTheKeysHave5000Characters() {
		String key = "k".repeat(5_000 - OTHER_CHARACTERS);

		assertThat(openPlacesIn(Map.of(key, STOP_SCRIPT))).containsExactly(openPlaceAt(NODE + "/request/body/" + key));
	}

	/** An open place becomes an error of a run too, so its path has the same rule. */
	@Test
	void anOpenPlaceHasThePathOfTheNodeWhenTheKeysHaveMoreThan5000Characters() {
		String key = "k".repeat(5_001 - OTHER_CHARACTERS);

		assertThat(openPlacesIn(Map.of(key, STOP_SCRIPT))).containsExactly(openPlaceAt(NODE));
	}

	@Test
	void openPlacesOfGives100OpenPlacesWhenTheWorkflowHas101() {
		List<String> all = IntStream.rangeClosed(1, 101).mapToObj(number -> NODE + "/request/body/n" + number).toList();

		List<OpenPlace> openPlaces = openPlacesIn(IntStream.rangeClosed(1, 101)
			.boxed()
			.collect(Collectors.toMap(number -> "n" + number, _ -> STOP_SCRIPT)));

		assertThat(openPlaces).extracting(OpenPlace::path).hasSize(100).doesNotHaveDuplicates().isSubsetOf(all);
	}

	/** The warnings of a save end after 1,000,000 characters in the paths, here after 25 open places. A run names more. */
	@Test
	void openPlacesOfGivesEachOpenPlaceWhen100StandBelowAKeyWith40000Characters() {
		List<OpenPlace> openPlaces = openPlacesIn(Map.of("k".repeat(40_000), Collections.nCopies(100, STOP_SCRIPT)));

		assertThat(openPlaces).hasSize(100).containsOnly(openPlaceAt(NODE));
	}

	private static OpenPlace openPlaceAt(String path) {
		return new OpenPlace("request_1", path, "two-lists", "The condition compares 2 lists.",
				"Select 1 element of 1 list, for example with [0], or examine each element in a LOOP.");
	}

	private static List<GlobalVariableReference> referencesIn(Map<String, ?> body) {
		return WorkflowRules.globalVariableReferencesOf(nodesWith(body));
	}

	private static List<OpenPlace> openPlacesIn(Map<String, ?> body) {
		return WorkflowRules.openPlacesOf(nodesWith(body));
	}

	private static Map<String, ?> nodesWith(Map<String, ?> body) {
		return Map.of("request_1", Map.of("type", "request", "method", "POST", "url", "https://api.example.com/tickets",
				"request", Map.of("body", body)));
	}

}
