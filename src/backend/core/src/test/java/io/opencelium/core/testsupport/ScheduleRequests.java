package io.opencelium.core.testsupport;

import java.time.Instant;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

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

	public static final String SWITCH_PATH = PATH + "/switch";

	public static final String DELETE_PATH = PATH + "/delete";

	public static final String ALL_QUERY = "all=true";

	public static final String PAUSE_SETTING = "workflows.schedules-paused";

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

	public static MvcTestResult change(MockMvcTester mvc, String sessionJwt, String key, String body) {
		return mvc.patch().uri(PATH + "/{key}", key).header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt)
			.contentType(MediaType.APPLICATION_JSON).content(body).exchange();
	}

	public static MvcTestResult delete(MockMvcTester mvc, String sessionJwt, String key) {
		return mvc.delete().uri(PATH + "/{key}", key).header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt)
			.exchange();
	}

	public static MvcTestResult switchList(MockMvcTester mvc, String sessionJwt, String body) {
		return mvc.post().uri(SWITCH_PATH).header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt)
			.contentType(MediaType.APPLICATION_JSON).content(body).exchange();
	}

	public static MvcTestResult deleteList(MockMvcTester mvc, String sessionJwt, String body) {
		return mvc.post().uri(DELETE_PATH).header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt)
			.contentType(MediaType.APPLICATION_JSON).content(body).exchange();
	}

	public static MvcTestResult list(MockMvcTester mvc, String sessionJwt) {
		return mvc.get().uri(PATH).header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt).exchange();
	}

	public static void setThePauseOfAllSchedules(MockMvcTester mvc, boolean paused) {
		SettingsRequests.set(mvc, PAUSE_SETTING, String.valueOf(paused));
	}

	/// The query is without the `?`, and its values must need no URL escape.
	public static MvcTestResult listWithQuery(MockMvcTester mvc, String sessionJwt, String query) {
		return mvc.get().uri(PATH + "?" + query).header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt).exchange();
	}

	public static String workflowQuery(String workflowKey) {
		return "workflow=" + workflowKey;
	}

	/// The 3 texts must need no JSON escape.
	public static String makeBody(String workflowKey, String name, String cron, boolean enabled) {
		return "{\"workflow\": \"" + workflowKey + "\", \"name\": \"" + name + "\", \"cron\": \"" + cron
				+ "\", \"enabled\": " + enabled + "}";
	}

	/// The keys must need no JSON escape.
	public static String switchBody(boolean enabled, String... keys) {
		return "{\"keys\": " + jsonArrayOf(keys) + ", \"enabled\": " + enabled + "}";
	}

	/// The keys must need no JSON escape.
	public static String deleteBody(String... keys) {
		return "{\"keys\": " + jsonArrayOf(keys) + "}";
	}

	private static String jsonArrayOf(String... keys) {
		return Arrays.stream(keys).map(key -> "\"" + key + "\"").collect(Collectors.joining(", ", "[", "]"));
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

	public static List<Map<String, @Nullable Object>> entriesOf(MvcTestResult list) {
		assertThat(list).as("the list of the schedules").hasStatusOk()
			.hasContentTypeCompatibleWith(MediaType.APPLICATION_JSON);
		return WorkflowRequests.entriesOf(list);
	}

	public static Map<String, @Nullable Object> lastRun(@Nullable Object run, String requestedAt, String state) {
		Map<String, @Nullable Object> fields = new LinkedHashMap<>();
		fields.put("run", run);
		fields.put("requestedAt", requestedAt);
		fields.put("state", state);
		return fields;
	}

	public static Map<String, @Nullable Object> skipped(int count, @Nullable String lastAt, @Nullable String code) {
		Map<String, @Nullable Object> fields = new LinkedHashMap<>();
		fields.put("count", count);
		fields.put("lastAt", lastAt);
		fields.put("code", code);
		return fields;
	}

	public static Map<String, @Nullable Object> noSkippedStart() {
		return skipped(0, null, null);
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

	public static void assertNamesTheKeys(MvcTestResult response, HttpStatus status, String code, String... keys) {
		LoginRequests.assertProblem(response, status, code);
		assertThat(response).bodyJson().hasPath("$.keys");
		assertThat(JsonPath.<List<String>>read(LoginRequests.bodyOf(response), "$.keys")).as("keys")
			.containsExactlyInAnyOrder(keys);
	}

}
