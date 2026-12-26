package io.opencelium.execution.engine.intake;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.IntStream;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

import io.opencelium.common.invoker.Operation;
import io.opencelium.common.transport.JobMessage;
import io.opencelium.common.workflow.OrderEntry;
import io.opencelium.common.workflow.OrderEntry.Step;
import io.opencelium.execution.node.NodeAction;
import io.opencelium.execution.node.NodePreparationResult;
import io.opencelium.execution.node.PreparedNode;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.testsupport.fixture.NodeConnectorFixture;
import io.opencelium.execution.testsupport.fixture.NodeFixture;
import io.opencelium.execution.testsupport.fixture.WorkflowFixture;

import static io.opencelium.execution.testsupport.assertion.MemoryAssertions.assertKeepsLessThan;
import static io.opencelium.execution.testsupport.fixture.NodeConnectorFixture.aConnector;
import static io.opencelium.execution.testsupport.fixture.NodeConnectorFixture.response;
import static io.opencelium.execution.testsupport.fixture.ResponseFixture.MB;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * The nodes of a run with 1 connector share the data of this connector, except the operation of the invoker, which each
 * node has for itself. An OpenCelium user chooses the number of the nodes and the number of the items, and nothing limits
 * the 2 numbers together. So a copy of the items for each node could fill the memory of the process with 1 start.
 */
class NodeInputsTest {

	private static final String TICKETS = "https://tickets.example.com:443";

	private static final int NODES = 200;

	private static final int ITEMS = 5_000;

	private static final EvaluationThreads EVALUATION_THREADS = new EvaluationThreads();

	private final NodeAction action = NodeFixture.actionWith(EVALUATION_THREADS);

	@AfterAll
	static void stopTheThreads() {
		EVALUATION_THREADS.close();
	}

	/** With 1 copy for each node, the names and the values need approximately 80 MB. */
	@Test
	void ofGivesNodesWhosePreparationKeepsTheItems1TimeWhenManyNodesHave1ConnectorWithManyItems() {
		JobMessage message = aRunWithManyNodesAndItems();

		assertKeepsLessThan(20 * MB, () -> prepareAll(message));
	}

	@Test
	void ofGivesEachNodeItsOwnOperationWhen3NodesHave1Connector() {
		Operation first = aConnector(TICKETS).withResponses(response("200")).operation();
		Operation second = aConnector(TICKETS).withResponses(response("404")).operation();
		String node = NodeFixture.operationOf("{url}/tickets");
		JobMessage message = WorkflowFixture
			.withOrder(new Step("getTickets_1"), new Step("getTickets_2"), new Step("getTickets_3"))
			.withNode("getTickets_1", node)
			.withNode("getTickets_2", node)
			.withNode("getTickets_3", node)
			.withConnector("tickets", aConnector(TICKETS).data())
			.withOperation("getTickets_1", first)
			.withOperation("getTickets_2", second)
			.jobMessage();
		NodeInputs inputs = new NodeInputs(message);

		List<Operation> operations = WorkflowNode.allIn(message)
			.stream()
			.map(of -> inputs.of(of).connector().operation())
			.toList();

		assertEquals(first, operations.get(0));
		assertEquals(second, operations.get(1));
		assertNull(operations.get(2), "the operation of a node whose operation the invoker does not have");
	}

	private List<PreparedNode> prepareAll(JobMessage message) {
		NodeInputs inputs = new NodeInputs(message);
		List<PreparedNode> prepared = new ArrayList<>();
		for (WorkflowNode node : WorkflowNode.allIn(message)) {
			NodePreparationResult result = action.prepare(inputs.of(node));
			prepared.add(assertInstanceOf(PreparedNode.class, result));
		}
		return prepared;
	}

	private static JobMessage aRunWithManyNodesAndItems() {
		NodeConnectorFixture connector = aConnector(TICKETS);
		IntStream.range(0, ITEMS).forEach(i -> connector.withPublicItem("item" + i, "blue"));
		List<String> aliases = IntStream.rangeClosed(1, NODES).mapToObj(i -> "getTickets_" + i).toList();
		WorkflowFixture workflow = WorkflowFixture
			.withOrder(aliases.stream().map(Step::new).toArray(OrderEntry[]::new))
			.withConnector("tickets", connector.data());
		aliases.forEach(alias -> workflow.withNode(alias, NodeFixture.operationOf("{url}/tickets")));
		return workflow.jobMessage();
	}

}
