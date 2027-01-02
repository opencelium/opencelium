package io.opencelium.core.testsupport;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import com.jayway.jsonpath.JsonPath;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

public final class WorkerRequests {

	public static final String PATH = "/api/workers";

	public static final String STATE = "state";

	public static final String WARNING = "warning";

	public static final String ID = "id";

	public static final String NAME = "name";

	public static final String VERSION = "version";

	public static final String LAST_HEARTBEAT_AT = "lastHeartbeatAt";

	public static final String NEW = "new";

	public static final String ONLINE = "online";

	public static final String NOT_REACHABLE = "not-reachable";

	private WorkerRequests() {
	}

	public static MvcTestResult list(MockMvcTester mvc, String sessionJwt) {
		return mvc.get().uri(PATH).header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt).exchange();
	}

	public static MvcTestResult add(MockMvcTester mvc, String sessionJwt, String workerId) {
		return mvc.post()
			.uri(PATH + "/{id}/add", workerId)
			.header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt)
			.exchange();
	}

	public static MvcTestResult remove(MockMvcTester mvc, String sessionJwt, String workerId) {
		return mvc.delete()
			.uri(PATH + "/{id}", workerId)
			.header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt)
			.exchange();
	}

	public static Map<String, Object> brokerOf(MvcTestResult list) {
		assertThat(list).as("the worker list").hasStatusOk();
		return JsonPath.read(LoginRequests.bodyOf(list), "$.broker");
	}

	public static List<Map<String, Object>> workersOf(MvcTestResult list) {
		assertThat(list).as("the worker list").hasStatusOk().bodyJson().hasPath("$.workers");
		return JsonPath.read(LoginRequests.bodyOf(list), "$.workers");
	}

	/// Empty when the list does not have the worker.
	public static Map<String, Object> entryOf(MockMvcTester mvc, String sessionJwt, String workerId) {
		return workersOf(list(mvc, sessionJwt)).stream()
			.filter(entry -> workerId.equals(entry.get(ID)))
			.findFirst()
			.orElse(Map.of());
	}

	/// `null` when the list does not have the worker.
	public static @Nullable Object stateOf(MockMvcTester mvc, String sessionJwt, String workerId) {
		return entryOf(mvc, sessionJwt, workerId).get(STATE);
	}

	public static void awaitTheState(MockMvcTester mvc, String sessionJwt, String workerId, String state) {
		await("the state " + state + " of the worker").atMost(BrokerOfCore.LONGEST_WAIT)
			.until(() -> stateOf(mvc, sessionJwt, workerId), state::equals);
	}

	public static void awaitTheHeartbeatAt(MockMvcTester mvc, String sessionJwt, String workerId, Instant time) {
		await("the heartbeat in the list").atMost(BrokerOfCore.LONGEST_WAIT)
			.until(() -> entryOf(mvc, sessionJwt, workerId).get(LAST_HEARTBEAT_AT), time.toString()::equals);
	}

}
