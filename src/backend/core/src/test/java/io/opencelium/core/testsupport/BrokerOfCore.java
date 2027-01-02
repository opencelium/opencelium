package io.opencelium.core.testsupport;

import java.time.Duration;
import java.util.List;
import java.util.Set;

import org.springframework.test.web.servlet.assertj.MockMvcTester;

import io.opencelium.execution.testsupport.LocalRabbitMq;
import io.opencelium.execution.testsupport.LocalRabbitMq.BrokerUser;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

public final class BrokerOfCore {

	/// Core reads the settings every 5 seconds, and a worker sends each 10 seconds. The rest is for a busy computer.
	public static final Duration LONGEST_WAIT = Duration.ofSeconds(40);

	public static final String CONNECTED = "connected";

	private static final String NOT_SET = "not-set";

	private static final String NOT_REACHABLE = "not-reachable";

	private static final String QUEUES_OF_HEARTBEATS = "opencelium.heartbeats.";

	private BrokerOfCore() {
	}

	/// Does nothing while core has a connection, so the tests of a class share it.
	public static void connect(MockMvcTester mvc, String admin, LocalRabbitMq broker, BrokerUser user) {
		if (!CONNECTED.equals(stateOf(mvc, admin))) {
			remove(mvc, admin);
			set(mvc, admin, broker, broker.host(), broker.port(), user);
			awaitTheState(mvc, admin, CONNECTED);
		}
	}

	/// As [#connect]. RabbitMQ gives a heartbeat only to a queue that exists, so a test that sends a heartbeat 1 time needs
	/// the queue of core before.
	public static void connectWithAQueue(MockMvcTester mvc, String admin, LocalRabbitMq broker, BrokerUser user) {
		connect(mvc, admin, broker, user);
		assertThat(queuesIn(broker)).as("the queues of core for the heartbeats").hasSize(1);
	}

	public static void set(MockMvcTester mvc, String admin, LocalRabbitMq broker, String host, int port,
			BrokerUser user) {
		assertThat(SettingsRequests.change(mvc, admin, """
				{"broker": {"host": "%s", "port": %d, "tls": false, "virtual-host": "%s", "username": "%s", "password": "%s"}}"""
			.formatted(host, port, broker.virtualHost(), user.name(), user.password()))).as("the change of the broker")
			.hasStatusOk();
	}

	/// Waits until no state of the earlier broker can look like a state of the next one.
	public static void remove(MockMvcTester mvc, String admin) {
		assertThat(SettingsRequests.change(mvc, admin, SettingsRequests.changeBody("broker.host", "null")))
			.as("the reset of the broker")
			.hasStatusOk();
		awaitTheState(mvc, admin, NOT_SET);
	}

	public static void awaitTheState(MockMvcTester mvc, String admin, String state) {
		await("the state of the broker connection").atMost(LONGEST_WAIT)
			.until(() -> stateOf(mvc, admin), state::equals);
	}

	/// The state after the answer of the broker to the first try. Before it, the state is `not-reachable`.
	public static String awaitTheAnswerOfTheBroker(MockMvcTester mvc, String admin) {
		return await("the answer of the broker").atMost(LONGEST_WAIT)
			.until(() -> stateOf(mvc, admin), state -> !Set.of(NOT_SET, NOT_REACHABLE).contains(state));
	}

	public static List<String> queuesIn(LocalRabbitMq broker) {
		return broker.queues().keySet().stream().filter(name -> name.startsWith(QUEUES_OF_HEARTBEATS)).toList();
	}

	/// The ID of the only core on the broker, which the name of its queue has.
	public static String coreIdIn(LocalRabbitMq broker) {
		List<String> queues = queuesIn(broker);
		assertThat(queues).as("the queues of core for the heartbeats").hasSize(1);
		return queues.getFirst().substring(QUEUES_OF_HEARTBEATS.length());
	}

	private static String stateOf(MockMvcTester mvc, String admin) {
		return (String) WorkerRequests.brokerOf(WorkerRequests.list(mvc, admin)).get(WorkerRequests.STATE);
	}

}
