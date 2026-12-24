package io.opencelium.core.testsupport;

import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The requests of the settings API, as the HTTP client sends them, with a token as the bearer token.
 */
public final class SettingsRequests {

	public static final String PATH = "/api/settings";

	/** The path of the templates of the list settings. */
	public static final String TEMPLATES_PATH = PATH + "/templates";

	private SettingsRequests() {
	}

	/** A read of the settings, with the token as the bearer token. */
	public static MvcTestResult read(MockMvcTester mvc, String token) {
		return mvc.get().uri(PATH).header(HttpHeaders.AUTHORIZATION, "Bearer " + token).exchange();
	}

	/** A read of the templates of the list settings, with the token as the bearer token. */
	public static MvcTestResult templates(MockMvcTester mvc, String token) {
		return mvc.get().uri(TEMPLATES_PATH).header(HttpHeaders.AUTHORIZATION, "Bearer " + token).exchange();
	}

	/** A change of the settings with the JSON body, as the HTTP client sends it, with the token as the bearer token. */
	public static MvcTestResult change(MockMvcTester mvc, String token, String body) {
		return change(mvc, token, MediaType.APPLICATION_JSON, body);
	}

	/** A change of the settings with the JSON body and the media type, with the token as the bearer token. */
	public static MvcTestResult change(MockMvcTester mvc, String token, MediaType mediaType, String body) {
		return mvc.patch().uri(PATH).header(HttpHeaders.AUTHORIZATION, "Bearer " + token).contentType(mediaType)
				.content(body).exchange();
	}

	/**
	 * The default admin, who changes the settings of the installation and of the tenant, changes 1 setting, and core must
	 * keep the change.
	 *
	 * @param json the value of the setting as JSON text, for example {@code null} for a reset
	 */
	public static void set(MockMvcTester mvc, String settingKey, String json) {
		MvcTestResult change = change(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), changeBody(settingKey, json));
		assertThat(change).as("the change of the setting %s", settingKey).hasStatusOk();
	}

	/**
	 * The JSON path of the value of a setting in a read or in the response to a change: the field of the setting in
	 * the object of its setting group, for example {@code $['broker']['port']} for the setting key
	 * {@code broker.port}.
	 */
	public static String valuePath(String settingKey) {
		return "$['" + groupOf(settingKey) + "']['" + nameOf(settingKey) + "']";
	}

	/**
	 * The body of a change of 1 setting: the object of its setting group with the field of the setting, for example
	 * {@code {"broker": {"port": 5673}}} for the setting key {@code broker.port} and the JSON value {@code 5673}.
	 *
	 * @param json the value of the setting as JSON text, for example {@code null} for a reset
	 */
	public static String changeBody(String settingKey, String json) {
		return "{\"" + groupOf(settingKey) + "\": {\"" + nameOf(settingKey) + "\": " + json + "}}";
	}

	/** The setting group of the setting key: the part before its dot. */
	private static String groupOf(String settingKey) {
		return settingKey.substring(0, settingKey.indexOf('.'));
	}

	/** The name of the setting in its setting group: the part of the setting key after its dot. */
	private static String nameOf(String settingKey) {
		return settingKey.substring(settingKey.indexOf('.') + 1);
	}

}
