package io.opencelium.core.config;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;

public final class ApiDocs {

	public static final String ENABLED = "springdoc.api-docs.enabled";

	public static final String DOCS_PATH = ApiPath.PREFIX + "/docs";

	public static final String YAML_PATH = DOCS_PATH + ".yaml";

	public static final String UI_PATH = DOCS_PATH + "/ui";

	public static final String SESSION_JWT = "sessionJwt";

	public static final String REFRESH_TOKEN = "refreshToken";

	public static final String LOGIN_CODE = "loginCode";

	public static final String PROBLEM_JSON = MediaType.APPLICATION_PROBLEM_JSON_VALUE;

	/** After the text on the access level in the answer 403 of a change. */
	public static final String LOCKED_SENDER = " Or the OpenCelium user is locked, also the owner.";

	/** As {@link #LOCKED_SENDER}, for a change that needs an access level below admin. */
	public static final String INACTIVE_SENDER = LOCKED_SENDER + " Or it is not the owner, its token has the role ADMIN,"
			+ " and the OpenCelium user does not have this role any more.";

	public static final String DELETED_SENDER = " An OpenCelium user who was deleted after its login, also the owner, gets"
			+ " the answer to a request without a valid token.";

	private ApiDocs() {
	}

	public static boolean isWritten(String description) {
		return description != null && !description.isBlank();
	}

	/** springdoc puts the reason phrase of the status code in place of a missing text. */
	public static boolean isWritten(String description, String statusCode) {
		HttpStatus status = HttpStatus.resolve(Integer.parseInt(statusCode));
		return isWritten(description) && (status == null || !description.equals(status.getReasonPhrase()));
	}

}
