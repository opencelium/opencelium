package io.opencelium.core.testsupport;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import com.jayway.jsonpath.JsonPath;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import static org.assertj.core.api.Assertions.assertThat;

public final class ScheduleRequests {

	public static final String PATH = "/api/schedules";

	public static final String PREVIEW_PATH = PATH + "/preview";

	private static final String TIME_ZONE = "timeZone";

	private static final String NEXT_TIMES = "nextTimes";

	private ScheduleRequests() {
	}

	public static MvcTestResult preview(MockMvcTester mvc, String sessionJwt, String body) {
		return mvc.post().uri(PREVIEW_PATH).header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt)
			.contentType(MediaType.APPLICATION_JSON).content(body).exchange();
	}

	public static MvcTestResult make(MockMvcTester mvc, String sessionJwt, String body) {
		return mvc.post().uri(PATH).header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt)
			.contentType(MediaType.APPLICATION_JSON).content(body).exchange();
	}

	public static MvcTestResult read(MockMvcTester mvc, String sessionJwt, String key) {
		return mvc.get().uri(PATH + "/{key}", key).header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt)
			.exchange();
	}

	/// The 3 texts must need no JSON escape.
	public static String makeBody(String workflowKey, String name, String cron, boolean enabled) {
		return "{\"workflow\": \"" + workflowKey + "\", \"name\": \"" + name + "\", \"cron\": \"" + cron
				+ "\", \"enabled\": " + enabled + "}";
	}

	public static String keyOf(MvcTestResult make) {
		assertThat(make).as("the make of the schedule").hasStatus(HttpStatus.CREATED)
			.hasContentTypeCompatibleWith(MediaType.APPLICATION_JSON);
		assertThat(make).bodyJson().extractingPath("$.key").asString().isNotBlank();
		return JsonPath.read(LoginRequests.bodyOf(make), "$.key");
	}

	public static Map<String, @Nullable Object> fieldsOf(MvcTestResult read) {
		assertThat(read).as("the read of the schedule").hasStatusOk()
			.hasContentTypeCompatibleWith(MediaType.APPLICATION_JSON);
		return WorkflowRequests.fieldsOf(read);
	}

	/// The 2 values must need no JSON escape.
	public static String previewBody(String workflowKey, String cron) {
		return "{\"workflow\": \"" + workflowKey + "\", \"cron\": \"" + cron + "\"}";
	}

	public static String timeZoneOf(MvcTestResult preview) {
		assertThat(preview).as("the preview").hasStatusOk().hasContentTypeCompatibleWith(MediaType.APPLICATION_JSON);
		return JsonPath.read(LoginRequests.bodyOf(preview), "$." + TIME_ZONE);
	}

	public static List<Instant> timesOf(MvcTestResult preview) {
		assertThat(preview).as("the preview").hasStatusOk().hasContentTypeCompatibleWith(MediaType.APPLICATION_JSON);
		assertThat(WorkflowRequests.fieldsOf(preview)).as("the fields of the preview")
			.containsOnlyKeys(TIME_ZONE, NEXT_TIMES);
		return JsonPath.<List<String>>read(LoginRequests.bodyOf(preview), "$." + NEXT_TIMES)
			.stream()
			.map(Instant::parse)
			.toList();
	}

	public static void assertNamesOnly(MvcTestResult response, String field, String problem) {
		LoginRequests.assertProblem(response, HttpStatus.BAD_REQUEST, "invalid-schedule");
		assertThat(response).bodyJson().hasPath("$.errors");
		assertThat(JsonPath.<List<Map<String, String>>>read(LoginRequests.bodyOf(response), "$.errors")).as("errors")
			.containsExactly(Map.of("field", field, "problem", problem));
	}

}
