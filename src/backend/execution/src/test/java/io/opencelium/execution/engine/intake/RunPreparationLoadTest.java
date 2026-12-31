package io.opencelium.execution.engine.intake;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

import io.opencelium.common.invoker.ConfigItem;
import io.opencelium.common.invoker.Operation;
import io.opencelium.common.transport.ConnectorData;
import io.opencelium.common.transport.JobMessage;
import io.opencelium.common.transport.ReportedError;
import io.opencelium.common.workflow.OrderEntry;
import io.opencelium.common.workflow.OrderEntry.Step;
import io.opencelium.execution.authentication.RunStop;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.testsupport.fixture.NodeConnectorFixture;
import io.opencelium.execution.testsupport.fixture.NodeFixture;
import io.opencelium.execution.testsupport.fixture.WorkflowFixture;

import static io.opencelium.execution.testsupport.assertion.MemoryAssertions.assertAllocatesLessThan;
import static io.opencelium.execution.testsupport.assertion.ReportedErrorAssertions.assertErrors;
import static io.opencelium.execution.testsupport.fixture.NodeConnectorFixture.aConnector;
import static io.opencelium.execution.testsupport.fixture.NodeConnectorFixture.step;
import static io.opencelium.execution.testsupport.fixture.ResponseFixture.MB;
import static io.opencelium.execution.testsupport.fixture.SealedJobMessages.AN_HOUR_BEFORE;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The preparation goes through the items of a connector 1 time, and not again for each node or for each authentication
 * step. An OpenCelium user chooses the number of the nodes, of the steps and of the items, and nothing limits 2 of them
 * together. Without this rule, 1 start holds a processor for minutes, and nobody can stop a run in this time.
 * <p>
 * In the same way, a large public value in the URLs of many steps has 1 limit for all steps together.
 * <p>
 * Each test measures the memory that the preparation takes for its objects: a look at all items makes a new set or a new
 * map of them, and the address of a URL needs a copy of each value in it.
 */
class RunPreparationLoadTest {

	private static final String TICKETS = "https://tickets.example.com:443";

	private static final int STEPS = 2_000;

	/** The placeholders of a header that needs each authentication step. */
	private static final String TOKENS = IntStream.range(0, STEPS)
		.mapToObj(i -> "{token" + i + "}")
		.collect(Collectors.joining());

	private static final EvaluationThreads EVALUATION_THREADS = new EvaluationThreads();

	private final RunPreparation preparation = new RunPreparation(NodeFixture.actionWith(EVALUATION_THREADS),
			Optional.empty());

	@AfterAll
	static void stopTheThreads() {
		EVALUATION_THREADS.close();
	}

	/** With 1 set of the public items for each step, the preparation takes more than 1,000 MB. */
	@Test
	void errorsOfReadsTheItems1TimeWhen1NodeNeedsManyAuthenticationSteps() {
		assertPreparationAllocatesLessThan(100 * MB, aRunWith(1, aConnectorWithSteps("{url}/login"), TOKENS));
	}

	/**
	 * The tenth step takes the count of all steps above the limit of 10,485,760 characters, so the preparation reads the
	 * value only 10 times. With 1 count for each step, it takes more than 5,000 MB, and it finds no error.
	 */
	@Test
	void errorsOfGivesNoAddressAndReadsTheLargeValueOnlyUpToTheLimitWhenManyAuthenticationStepsNameIt() {
		NodeConnectorFixture connector = aConnectorWithSteps("{url}/{large}").withPublicItem("large", "a".repeat(1_100_000));
		JobMessage message = aRunWith(1, connector, TOKENS);

		assertAllocatesLessThan(500 * MB, () -> assertErrors(errorsOf(message),
				"getTickets_1 /draft/nodes/getTickets_1/connector no-address"));
	}

	/** With 1 map of the items and 1 set of the public items for each node, the preparation takes more than 1,000 MB. */
	@Test
	void errorsOfReadsTheItems1TimeWhenManyNodesHave1ConnectorWithManyItems() {
		assertPreparationAllocatesLessThan(100 * MB, aRunWith(1_000, aConnector(TICKETS), "{team}"));
	}

	/** @return the connector with the steps of {@link #TOKENS}, which all have this URL */
	private static NodeConnectorFixture aConnectorWithSteps(String url) {
		NodeConnectorFixture connector = aConnector(TICKETS)
			.withSteps(IntStream.range(0, STEPS).mapToObj(i -> step("login" + i, url)).toArray(Operation[]::new));
		IntStream.range(0, STEPS).forEach(i -> connector.withPrivateItem("token" + i, "{#login" + i + ".body.$.token}"));
		return connector;
	}

	private void assertPreparationAllocatesLessThan(long bytes, JobMessage message) {
		assertAllocatesLessThan(bytes, () -> assertEquals(List.of(), errorsOf(message)));
	}

	/** @return the connector with 20,000 more public items, which no node needs */
	private static ConnectorData withManyItems(ConnectorData connector) {
		List<ConfigItem> config = new ArrayList<>(connector.config());
		IntStream.range(0, 20_000)
			.forEach(i -> config.add(new ConfigItem("item" + i, "public", null, null, null, null)));
		return new ConnectorData(config, connector.authentication(), connector.publicValues(),
				connector.acceptedAddresses(), connector.timeoutSeconds(), connector.tlsCertificateCheck(),
				connector.proxy(), connector.limits(), connector.refusalRules(), connector.secrets());
	}

	/** @param header the value of a header of each node, with the placeholders of the items that the node needs */
	private static JobMessage aRunWith(int nodes, NodeConnectorFixture connector, String header) {
		List<String> aliases = IntStream.rangeClosed(1, nodes).mapToObj(i -> "getTickets_" + i).toList();
		WorkflowFixture workflow = WorkflowFixture
			.withOrder(aliases.stream().map(Step::new).toArray(OrderEntry[]::new))
			.withConnector("tickets", withManyItems(connector.data()));
		aliases.forEach(alias -> workflow.withNode(alias, NodeFixture.operationOf("GET", "{url}/tickets",
				"\"request\": { \"header\": { \"X-Team\": \"" + header + "\" } }")));
		return workflow.jobMessage();
	}

	private List<ReportedError> errorsOf(JobMessage message) {
		return preparation.errorsOf(message, preparation.scriptsOf(message, new RunStop()), AN_HOUR_BEFORE).orElseThrow();
	}

}
