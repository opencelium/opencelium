package io.opencelium.execution.data;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.opencelium.common.workflow.OrderEntry;
import io.opencelium.common.workflow.OrderEntry.If;
import io.opencelium.common.workflow.OrderEntry.Loop;
import io.opencelium.common.workflow.OrderEntry.Step;
import io.opencelium.execution.ocel.ValueAnswer;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.path.PathLimits;
import io.opencelium.execution.path.ReceivedResponse;
import io.opencelium.execution.testsupport.fixture.RequestFixture;
import io.opencelium.execution.testsupport.fixture.ResponseFixture;
import io.opencelium.execution.testsupport.fixture.RunFixture;
import io.opencelium.execution.testsupport.fixture.RunStartFixture;

import static io.opencelium.execution.testsupport.assertion.JsonAssertions.jsonOf;
import static io.opencelium.execution.testsupport.fixture.ResponseFixture.MB;
import static io.opencelium.execution.testsupport.fixture.ResponseFixture.json;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * A small run to try questions by hand. The first test prints the answer of each question of {@link #ITEMS},
 * {@link #QUESTIONS_IN_ROUND_1} and {@link #QUESTIONS}: a value as JSON, {@code secret} for a value with the secret mark,
 * or the reason or the error. The second test prints the values that the run keeps after the end of a node. To see
 * another result, change the questions, {@link #REFERENCES} or {@link #LIMITS}, and run
 * {@code ./gradlew :execution:test --tests "*ExecutionDataExampleTest" --info}.
 * <p>
 * A webhook with {@link #WEBHOOK} started the run of the first test, and that run has the global variable {@code limit}
 * and the secret global variable {@code token}. The plaintext of the secret starts with {@code Credential-}, so a search of
 * the output for this text must find nothing. The run of the second test has no data from its start.
 * <p>
 * The nodes of the run, in their order:
 * <ul>
 * <li>{@code createCI_1} is an {@code operation} node. Its connector has the public item {@code url} and the protected
 * item {@code password}. It sent {@link #CREATE} and got the status code 201, the header {@code Location} and a JSON
 * body.</li>
 * <li>{@code raw_1} is a {@code request} node, which has no connector. It sent {@link #SEND}, whose header
 * {@code Authorization} got the secret.</li>
 * <li>{@code if_1} has a condition that is false, so {@code skipped_1} in its first branch did not execute.</li>
 * <li>{@code large_1} got a JSON body of 2 MB with an {@code id}.</li>
 * <li>{@code loop_1} has 3 rounds, with the elements of {@link #ELEMENTS}. In each round:
 * <ul>
 * <li>{@code createCI_2} is in an IF. It got the {@code id} 5001 in round 0 and 5003 in round 2, and it did not execute
 * in round 1.</li>
 * <li>{@code loop_2} is the inner LOOP. Its node {@code createPort_1} got the {@code id} 1 and 2 in round 0 and 3 in
 * round 2. In round 1, the inner LOOP has 0 rounds.</li>
 * <li>{@code updateCI_2} asks the questions of the round, in round 1.</li>
 * </ul>
 * </li>
 * <li>{@code reader_1} is the last node, and it asks the other questions.</li>
 * </ul>
 */
class ExecutionDataExampleTest {

	/** The largest body in MB, the time in seconds, and the memory of a path in MB. */
	private static final PathLimits LIMITS = new PathLimits(20, 5, 1000);

	/** The alias of a node, and the item that it reads with a placeholder in an expression. */
	private static final List<Map.Entry<String, String>> ITEMS = List.of(
			Map.entry("createCI_1", "url"),
			Map.entry("createCI_1", "password"),
			Map.entry("raw_1", "url"));

	private static final String TOKEN = "{#global.token}";

	private static final List<String> QUESTIONS = List.of(
			"{#webhook.body.$.id}",
			"{#global.limit}",
			"{#createCI_1.rq.body.$.Title}",
			"{#createCI_1.rq.header.$.Authorization}",
			"{#createCI_1.rs.status}",
			"{#createCI_1.rs.header.$.Location}",
			"{#createCI_1.rs.body.$.id}",
			TOKEN,
			"{#raw_1.rq.header.$.Authorization}",
			"{#raw_1.rq.header.$.Accept}",
			"{#raw_1.rq.header}",
			"{#raw_1.rq.body.$.id}");

	private static final List<String> QUESTIONS_IN_ROUND_1 = List.of(
			"{#loop_1.item.$.id}",
			"{#loop_1.index}");

	private static final String ELEMENTS = "[ { \"id\": 101 }, { \"id\": 102 }, { \"id\": 103 } ]";

	private static final List<OrderEntry> ORDER = List.of(new Step("createCI_1"), new Step("raw_1"),
			new If("if_1", List.of(new Step("skipped_1")), List.of()), new Step("large_1"),
			new Loop("loop_1",
					List.of(new If("if_2", List.of(new Step("createCI_2")), List.of()),
							new Loop("loop_2", List.of(new Step("createPort_1"))), new Step("updateCI_2"))),
			new Step("reader_1"));

	/** The references of each node. The run knows them from its start. */
	private static final Map<String, List<String>> REFERENCES = Map.of(
			"raw_1", List.of(TOKEN),
			"if_1", List.of("{#createCI_1.rs.status}"),
			"skipped_1", List.of("{#createCI_1.rs.body.$.name}"),
			"updateCI_2", QUESTIONS_IN_ROUND_1,
			"reader_1", QUESTIONS);

	private static final WebhookRequest WEBHOOK = new WebhookRequest(Map.of("source", "tickets"),
			Map.of("Content-Type", List.of("application/json")), "{ \"id\": 815 }");

	private static final NodeRequest CREATE = RequestFixture.request("""
			{
			  "header": { "Authorization": "{token}" },
			  "body": { "Title": "Router 7 in A 7", "Room": "A 7" }
			}""");

	/**
	 * The node has the headers {@code Accept} and {@code Authorization}, and the second one is
	 * <code>Bearer {#global.token}</code>. So the engine gives the run a mark and not the headers.
	 */
	private static final NodeRequest SEND = RequestFixture.requestWithSecretIn("header",
			"{ \"body\": { \"id\": 42 } }");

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
		String plaintext = "Credential-" + UUID.randomUUID();
		Map<String, String> answers = new LinkedHashMap<>();
		try (EvaluationThreads threads = new EvaluationThreads()) {
			RunFixture run = RunStartFixture.aStart(REFERENCES)
				.withLimits(LIMITS)
				.withOrder(ORDER)
				.withWebhook(WEBHOOK)
				.withGlobalVariable("limit", 50)
				.withSecretGlobalVariable("token", () -> plaintext)
				.withPublicValues("createCI_1", Map.of("url", "https://cmdb.example.com"))
				.run(threads);
			ITEMS.forEach(item -> answers.put("{" + item.getValue() + "} in " + item.getKey(),
					textOf(run.askItem(item.getKey(), item.getValue()))));
			run.nodeEnds("createCI_1", CREATE, CREATED);
			answers.put(TOKEN + " in raw_1", textOf(run.ask("raw_1", TOKEN)));
			run.nodeEnds("raw_1", SEND, ResponseFixture.withoutBody())
				.nodeEnds("large_1", ResponseFixture.jsonOfBytes(2 * MB));
			startTheRounds(run);
			QUESTIONS_IN_ROUND_1.forEach(
					question -> answers.put(question, textOf(run.ask("updateCI_2", List.of(1), question))));
			endTheRounds(run);
			QUESTIONS.forEach(question -> answers.put(question, textOf(run.ask(question))));
		}

		answers.forEach((question, answer) -> System.out.println(question + " -> " + answer));

		assertAll(() -> assertEquals("\"https://cmdb.example.com\"", answers.get("{url} in createCI_1")),
				() -> assertEquals("no-item", answers.get("{password} in createCI_1")),
				() -> assertEquals("no-item", answers.get("{url} in raw_1")),
				() -> assertEquals("815", answers.get("{#webhook.body.$.id}")),
				() -> assertEquals("50", answers.get("{#global.limit}")),
				() -> assertEquals("\"Router 7 in A 7\"", answers.get("{#createCI_1.rq.body.$.Title}")),
				() -> assertEquals("\"{token}\"", answers.get("{#createCI_1.rq.header.$.Authorization}")),
				() -> assertEquals("201", answers.get("{#createCI_1.rs.status}")),
				() -> assertEquals("\"/ci/4711\"", answers.get("{#createCI_1.rs.header.$.Location}")),
				() -> assertEquals("4711", answers.get("{#createCI_1.rs.body.$.id}")),
				() -> assertEquals("secret", answers.get("{#global.token} in raw_1")),
				() -> assertEquals("secret", answers.get("{#global.token}")),
				() -> assertEquals("secret-in-request", answers.get("{#raw_1.rq.header.$.Authorization}")),
				() -> assertEquals("secret-in-request", answers.get("{#raw_1.rq.header.$.Accept}")),
				() -> assertEquals("secret-in-request", answers.get("{#raw_1.rq.header}")),
				() -> assertEquals("42", answers.get("{#raw_1.rq.body.$.id}")),
				() -> assertFalse(answers.toString().contains(plaintext), "the plaintext in the output"),
				() -> assertEquals("102", answers.get("{#loop_1.item.$.id}")),
				() -> assertEquals("1", answers.get("{#loop_1.index}")));
	}

	/** The nodes in the 3 rounds of {@code loop_1} have their results, and no round has ended. */
	private static void startTheRounds(RunFixture run) {
		run.loopStarts("loop_1", List.of(), ELEMENTS)
			.nodeEnds("createCI_2", List.of(0), json("{\"id\": 5001}"))
			.readsEnd("createCI_2", List.of(1))
			.nodeEnds("createCI_2", List.of(2), json("{\"id\": 5003}"));
		createPorts(run, 0, List.of(1, 2));
		createPorts(run, 1, List.of());
		createPorts(run, 2, List.of(3));
	}

	/** {@code loop_2} has 1 round for each {@code id} in this round of {@code loop_1}. */
	private static void createPorts(RunFixture run, int round, List<Integer> ids) {
		run.loopStarts("loop_2", List.of(round), ids);
		for (int port = 0; port < ids.size(); port++) {
			run.nodeEnds("createPort_1", List.of(round, port), json("{\"id\": " + ids.get(port) + "}"))
				.roundEnds("loop_2", List.of(round, port));
		}
		run.loopEnds("loop_2", List.of(round));
	}

	private static void endTheRounds(RunFixture run) {
		run.roundEnds("loop_1", List.of(0))
			.roundEnds("loop_1", List.of(1))
			.roundEnds("loop_1", List.of(2))
			.loopEnds("loop_1", List.of());
	}

	/**
	 * Only {@code skipped_1} reads the name, no node reads the room of the request or {@code large_1}, and
	 * {@code loop_1} has an empty list here.
	 */
	@Test
	void keptValuesHasOnlyTheValuesWithALaterReaderWhenTheNodesOfTheExampleEnd() {
		Map<String, Set<String>> kept = new LinkedHashMap<>();
		try (EvaluationThreads threads = new EvaluationThreads()) {
			RunFixture run = RunFixture.start(threads, LIMITS, ORDER, REFERENCES)
				.nodeEnds("createCI_1", CREATE, CREATED);
			kept.put("createCI_1", run.data().keptValues());
			run.readsEnd("if_1").readsEnd("skipped_1");
			kept.put("skipped_1", run.data().keptValues());
			run.nodeEnds("large_1", ResponseFixture.jsonOfBytes(2 * MB));
			kept.put("large_1", run.data().keptValues());
			run.loopStarts("loop_1", List.of(), "[]").loopEnds("loop_1", List.of());
			run.nodeEnds("reader_1", ResponseFixture.withoutBody());
			kept.put("reader_1", run.data().keptValues());
		}

		kept.forEach((node, values) -> System.out.println("The kept values after " + node + ": " + values));

		assertAll(
				() -> assertEquals(Set.of("\"Router 7 in A 7\"", "\"{token}\"", "201", "\"/ci/4711\"", "4711",
						"\"Router 7\""), kept.get("createCI_1")),
				() -> assertEquals(Set.of("\"Router 7 in A 7\"", "\"{token}\"", "201", "\"/ci/4711\"", "4711"),
						kept.get("skipped_1")),
				() -> assertEquals(Set.of("\"Router 7 in A 7\"", "\"{token}\"", "201", "\"/ci/4711\"", "4711"),
						kept.get("large_1")),
				() -> assertEquals(Set.of(), kept.get("reader_1")));
	}

	private static String textOf(ValueAnswer answer) {
		return switch (answer) {
			case ValueAnswer.Value value -> value.secret() ? "secret" : jsonOf(value.value());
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
