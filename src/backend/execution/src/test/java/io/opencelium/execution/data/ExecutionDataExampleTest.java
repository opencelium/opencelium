package io.opencelium.execution.data;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import io.opencelium.execution.ocel.ValueAnswer;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.path.PathLimits;
import io.opencelium.execution.path.ReceivedResponse;
import io.opencelium.execution.testsupport.fixture.ResponseFixture;
import io.opencelium.execution.testsupport.fixture.RunFixture;

import static io.opencelium.execution.testsupport.assertion.JsonAssertions.jsonOf;
import static io.opencelium.execution.testsupport.fixture.ResponseFixture.MB;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * A small run to try questions by hand. The first test prints the answer of each question of {@link #QUESTIONS}: a value
 * as JSON, or the reason or the error. The second test prints the values that the run keeps after the end of a node. To
 * see another result, change {@link #QUESTIONS}, {@link #REFERENCES} or {@link #LIMITS}, and run
 * {@code ./gradlew :execution:test --tests "*ExecutionDataExampleTest" --info}.
 * <p>
 * The nodes of the run, in their order:
 * <ul>
 * <li>{@code createCI_1} made a CI and got the status code 201, the header {@code Location} and a JSON body.</li>
 * <li>{@code if_1} has a condition that is false, so {@code skipped_1} in its first branch did not execute.</li>
 * <li>{@code large_1} got a JSON body of 2 MB with an {@code id}.</li>
 * <li>{@code reader_1} is the last node, and it asks the questions.</li>
 * </ul>
 */
class ExecutionDataExampleTest {

	/** The largest body in MB, the time in seconds, and the memory of a path in MB. */
	private static final PathLimits LIMITS = new PathLimits(20, 5, 1000);

	private static final List<String> QUESTIONS = List.of(
			"{#createCI_1.rs.status}",
			"{#createCI_1.rs.header.$.Location}",
			"{#createCI_1.rs.body.$.id}");

	/** The references of each node. The run knows them from its start. */
	private static final Map<String, List<String>> REFERENCES = Map.of(
			"if_1", List.of("{#createCI_1.rs.status}"),
			"skipped_1", List.of("{#createCI_1.rs.body.$.name}"),
			"reader_1", QUESTIONS);

	private static final ReceivedResponse CREATED = new ReceivedResponse(201,
			Map.of("Content-Type", List.of("application/json"), "Location", List.of("/ci/4711")), """
					{
					  "id": 4711,
					  "name": "Router 7",
					  "room": null,
					  "ports": [ { "name": "eth0" }, { "name": "eth1" } ]
					}""");

	@Test
	void answerGivesTheValueOfEachQuestionWhenTheNodesOfTheExampleHaveTheirResults() {
		Map<String, String> answers = new LinkedHashMap<>();
		try (EvaluationThreads threads = new EvaluationThreads()) {
			RunFixture run = RunFixture.start(threads, LIMITS, REFERENCES)
				.nodeEnds("createCI_1", CREATED)
				.nodeEnds("large_1", ResponseFixture.jsonOfBytes(2 * MB));
			QUESTIONS.forEach(question -> answers.put(question, textOf(run.ask(question))));
		}

		answers.forEach((question, answer) -> System.out.println(question + " -> " + answer));

		assertAll(() -> assertEquals("201", answers.get("{#createCI_1.rs.status}")),
				() -> assertEquals("\"/ci/4711\"", answers.get("{#createCI_1.rs.header.$.Location}")),
				() -> assertEquals("4711", answers.get("{#createCI_1.rs.body.$.id}")));
	}

	/** Only {@code skipped_1} reads the name, and no node reads {@code large_1}. */
	@Test
	void keptValuesHasOnlyTheValuesWithALaterReaderWhenTheNodesOfTheExampleEnd() {
		Map<String, Set<String>> kept = new LinkedHashMap<>();
		try (EvaluationThreads threads = new EvaluationThreads()) {
			RunFixture run = RunFixture.start(threads, LIMITS, REFERENCES).nodeEnds("createCI_1", CREATED);
			kept.put("createCI_1", run.data().keptValues());
			run.readsEnd("if_1").readsEnd("skipped_1");
			kept.put("skipped_1", run.data().keptValues());
			run.nodeEnds("large_1", ResponseFixture.jsonOfBytes(2 * MB));
			kept.put("large_1", run.data().keptValues());
			run.nodeEnds("reader_1", ResponseFixture.withoutBody());
			kept.put("reader_1", run.data().keptValues());
		}

		kept.forEach((node, values) -> System.out.println("The kept values after " + node + ": " + values));

		assertAll(
				() -> assertEquals(Set.of("201", "\"/ci/4711\"", "4711", "\"Router 7\""), kept.get("createCI_1")),
				() -> assertEquals(Set.of("201", "\"/ci/4711\"", "4711"), kept.get("skipped_1")),
				() -> assertEquals(Set.of("201", "\"/ci/4711\"", "4711"), kept.get("large_1")),
				() -> assertEquals(Set.of(), kept.get("reader_1")));
	}

	private static String textOf(ValueAnswer answer) {
		return switch (answer) {
			case ValueAnswer.Value value -> jsonOf(value.value());
			case ValueAnswer.Missing missing -> nameOf(missing.reason());
			case ValueAnswer.SecretInRequest _ -> "secret-in-request";
			case ValueAnswer.AboveLimit above -> "above-limit: " + nameOf(above.limit());
		};
	}

	/** For example {@code not-executed}. */
	private static String nameOf(Enum<?> constant) {
		return constant.name().toLowerCase().replace('_', '-');
	}

}
