package io.opencelium.core.testsupport;

import java.util.List;
import java.util.Map;

import com.jayway.jsonpath.JsonPath;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import static org.assertj.core.api.Assertions.assertThat;

public final class WorkerRequests {

	public static final String PATH = "/api/workers";

	public static final String STATE = "state";

	public static final String WARNING = "warning";

	public static final String ID = "id";

	public static final String NAME = "name";

	public static final String VERSION = "version";

	public static final String LAST_HEARTBEAT_AT = "lastHeartbeatAt";

	private WorkerRequests() {
	}

	public static MvcTestResult list(MockMvcTester mvc, String sessionJwt) {
		return mvc.get().uri(PATH).header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt).exchange();
	}

	public static Map<String, Object> brokerOf(MvcTestResult list) {
		assertThat(list).as("the worker list").hasStatusOk();
		return JsonPath.read(LoginRequests.bodyOf(list), "$.broker");
	}

	public static List<Map<String, Object>> workersOf(MvcTestResult list) {
		assertThat(list).as("the worker list").hasStatusOk().bodyJson().hasPath("$.workers");
		return JsonPath.read(LoginRequests.bodyOf(list), "$.workers");
	}

}
