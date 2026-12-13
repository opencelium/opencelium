package io.opencelium.core.config;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;

/**
 * The names that the API documentation shares with the features: its bootstrap property, its paths, the names of the
 * tokens in the OpenAPI document and the media type of an error body. An endpoint names its token and its error body
 * with these values, so a change of a name is 1 change here.
 */
public final class ApiDocs {

	/** The bootstrap property that turns the API documentation on. */
	public static final String ENABLED = "springdoc.api-docs.enabled";

	/** The path of the OpenAPI document in JSON; the YAML form is at the same path with {@code .yaml}. */
	public static final String DOCS_PATH = ApiPath.PREFIX + "/docs";

	/** The path of the YAML form of the OpenAPI document. */
	public static final String YAML_PATH = DOCS_PATH + ".yaml";

	/** The path of the Swagger UI, which redirects to the page of the Swagger UI under {@value #DOCS_PATH}. */
	public static final String UI_PATH = DOCS_PATH + "/ui";

	/** The token of each endpoint without its own token: the session JWT of a login. */
	public static final String SESSION_JWT = "sessionJwt";

	/** The token of the refresh and of the logout. */
	public static final String REFRESH_TOKEN = "refreshToken";

	/** The token of the exchange of a login code. */
	public static final String LOGIN_CODE = "loginCode";

	/** The media type of each error body: the problem-details form of RFC 9457. */
	public static final String PROBLEM_JSON = MediaType.APPLICATION_PROBLEM_JSON_VALUE;

	private ApiDocs() {
	}

	/** @return true when the text of an endpoint is there and not blank */
	public static boolean isWritten(String description) {
		return description != null && !description.isBlank();
	}

	/**
	 * @return true when the text of a status code is there and is not the reason phrase of the status code, which
	 *         springdoc puts in place of a missing text
	 */
	public static boolean isWritten(String description, String statusCode) {
		HttpStatus status = HttpStatus.resolve(Integer.parseInt(statusCode));
		return isWritten(description) && (status == null || !description.equals(status.getReasonPhrase()));
	}

}
