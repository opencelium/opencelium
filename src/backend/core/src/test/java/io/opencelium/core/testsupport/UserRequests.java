package io.opencelium.core.testsupport;

import java.util.List;
import java.util.Map;

import com.jayway.jsonpath.JsonPath;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The requests of the management of the OpenCelium users for a full-application test with MockMvc: the list of the
 * OpenCelium users, the make, the change and the delete of an OpenCelium user, the reset of its password and the reset
 * of its TOTP data, each with the session JWT of the sender as the bearer token, the body of a make, and the fields of
 * the user data and of the generated password in a response. The body of a make has the field {@value #USERNAME}, and
 * as options the fields {@value #EMAIL} and {@value #ROLES}. A delete has the user ID of the new owner in the query
 * parameter {@value #NEW_OWNER} as an option.
 * <p>
 * The user data of an OpenCelium user has the fields {@value #ID}, {@value #USERNAME}, {@value #EMAIL},
 * {@value #ROLES}, {@value #LOCKED}, {@value #TOTP_ON}, {@value #LOGIN_STRATEGY} and {@value #ICON}. The fields
 * {@value #ID}, {@value #USERNAME}, {@value #EMAIL}, {@value #ROLES}, {@value #TOTP_ON} and {@value #ICON} have the
 * names that the read of the current OpenCelium user gives to the same data.
 * <p>
 * It also gives the 2 changes of the own account of the sender: the change of its password and the change of its
 * email, each with the current password of the sender and its session JWT as the bearer token.
 */
public final class UserRequests {

	public static final String PATH = "/api/users";

	/** The change of the own password of the sender. */
	public static final String OWN_PASSWORD_PATH = PATH + "/me/password";

	/** The change of the own email of the sender. */
	public static final String OWN_EMAIL_PATH = PATH + "/me/email";

	/** The text in the path of an OpenCelium user that names the sender of the request in place of its user ID. */
	public static final String ME = "me";

	/** The query parameter of a delete with the user ID of the new owner. */
	public static final String NEW_OWNER = "newOwner";

	/** The current password of the sender, in the body of a change of its own password or of its own email. */
	public static final String CURRENT_PASSWORD = "currentPassword";

	/** The new password, in the body of a change of the own password. */
	public static final String NEW_PASSWORD = "newPassword";

	/** The user ID. */
	public static final String ID = "id";

	/** The username. */
	public static final String USERNAME = "username";

	/** The email in lower case, or {@code null} without an email. */
	public static final String EMAIL = "email";

	/** The roles: a JSON array of the role names. */
	public static final String ROLES = "roles";

	/** The lock state: a JSON boolean. */
	public static final String LOCKED = "locked";

	/** The TOTP state: a JSON boolean, {@code true} when the OpenCelium user confirmed a TOTP setup. */
	public static final String TOTP_ON = "totpOn";

	/** The login strategy of the OpenCelium user: {@value #LOCAL}, {@value #LDAP} or {@value #OIDC}. */
	public static final String LOGIN_STRATEGY = "loginStrategy";

	/** The fingerprint of the icon, or {@code null} without an icon. */
	public static final String ICON = "icon";

	/** The generated password, only in the response that gives it. */
	public static final String PASSWORD = "password";

	/** The login strategy of an OpenCelium user with a password in core and no OIDC link. */
	public static final String LOCAL = "local";

	/** The login strategy of an OpenCelium user with an LDAP link and no password in core. */
	public static final String LDAP = "ldap";

	/** The login strategy of an OpenCelium user with an OIDC link and no password in core. */
	public static final String OIDC = "oidc";

	/** The field of the error {@code invalid-user} with 1 item for each field of the body that is not valid. */
	public static final String ERRORS = "errors";

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private static final TypeReference<List<Map<String, Object>>> ITEMS = new TypeReference<>() {
	};

	private UserRequests() {
	}

	/** A read of the list of the OpenCelium users, with the session JWT as the bearer token. */
	public static MvcTestResult list(MockMvcTester mvc, String sessionJwt) {
		return mvc.get().uri(PATH).header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt).exchange();
	}

	/**
	 * A make of an OpenCelium user: a {@code POST} request to {@value #PATH} with the text as the body, the media type
	 * {@code application/json}, and the session JWT as the bearer token.
	 */
	public static MvcTestResult make(MockMvcTester mvc, String sessionJwt, String body) {
		return mvc.post().uri(PATH).header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt)
			.contentType(MediaType.APPLICATION_JSON).content(body).exchange();
	}

	/**
	 * A change of an OpenCelium user: a {@code PATCH} request to {@value #PATH}{@code /<user ID>} with the text as the
	 * body, the media type {@code application/json}, and the session JWT as the bearer token. The body names only the
	 * fields that change, each as an option: {@value #EMAIL}, {@value #ROLES} and {@value #LOCKED}.
	 *
	 * @param userId the user ID of the OpenCelium user to change, also a text that is no user ID
	 */
	public static MvcTestResult change(MockMvcTester mvc, String sessionJwt, String userId, String body) {
		return mvc.patch().uri(PATH + "/{id}", userId).header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt)
			.contentType(MediaType.APPLICATION_JSON).content(body).exchange();
	}

	/**
	 * A delete of an OpenCelium user without the query parameter {@value #NEW_OWNER}, so that the sender is the new
	 * owner: a {@code DELETE} request to {@value #PATH}{@code /<user ID>} with the session JWT as the bearer token.
	 *
	 * @param userId the user ID of the OpenCelium user to delete, also {@value #ME} and a text that is no user ID
	 */
	public static MvcTestResult delete(MockMvcTester mvc, String sessionJwt, String userId) {
		return mvc.delete().uri(PATH + "/{id}", userId).header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt)
			.exchange();
	}

	/**
	 * A delete of an OpenCelium user with the user ID of the new owner in the query parameter {@value #NEW_OWNER}: a
	 * {@code DELETE} request to {@value #PATH}{@code /<user ID>?newOwner=<user ID>} with the session JWT as the bearer
	 * token.
	 *
	 * @param userId     the user ID of the OpenCelium user to delete, also {@value #ME} and a text that is no user ID
	 * @param newOwnerId the user ID of the new owner, also a text that is no user ID
	 */
	public static MvcTestResult delete(MockMvcTester mvc, String sessionJwt, String userId, String newOwnerId) {
		return mvc.delete().uri(PATH + "/{id}?" + NEW_OWNER + "={newOwner}", userId, newOwnerId)
			.header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt).exchange();
	}

	/** The default admin changes the OpenCelium user, for example its lock, and the change must pass. */
	public static void changeAsTheDefaultAdmin(MockMvcTester mvc, LoggedInUser user, String body) {
		assertThat(change(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), user.userId(), body))
			.as("the change of the OpenCelium user by the default admin")
			.hasStatusOk();
	}

	/** The default admin deletes the OpenCelium user and gets its resources, and the delete must pass. */
	public static void deleteAsTheDefaultAdmin(MockMvcTester mvc, LoggedInUser user) {
		assertThat(delete(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), user.userId()))
			.as("the delete of the OpenCelium user by the default admin")
			.hasStatus(HttpStatus.NO_CONTENT);
	}

	/**
	 * A reset of the password of an OpenCelium user: a {@code POST} request to
	 * {@value #PATH}{@code /<user ID>/password-reset} without a body, with the session JWT as the bearer token. The
	 * response of a successful reset has the new generated password in the field {@value #PASSWORD}.
	 *
	 * @param userId the user ID of the OpenCelium user, also a text that is no user ID
	 */
	public static MvcTestResult resetPassword(MockMvcTester mvc, String sessionJwt, String userId) {
		return mvc.post().uri(PATH + "/{id}/password-reset", userId)
			.header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt).exchange();
	}

	/**
	 * A reset of the TOTP data of an OpenCelium user: a {@code DELETE} request to {@value #PATH}{@code /<user ID>/totp}
	 * with the session JWT as the bearer token.
	 *
	 * @param userId the user ID of the OpenCelium user, also a text that is no user ID
	 */
	public static MvcTestResult resetTotp(MockMvcTester mvc, String sessionJwt, String userId) {
		return mvc.delete().uri(PATH + "/{id}/totp", userId)
			.header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt).exchange();
	}

	/**
	 * A change of the own password of the sender: a {@code PUT} request to {@value #OWN_PASSWORD_PATH} with the body of
	 * {@link #ownPasswordBody}, the media type {@code application/json}, and the session JWT as the bearer token.
	 */
	public static MvcTestResult changeOwnPassword(MockMvcTester mvc, String sessionJwt, String currentPassword,
			String newPassword) {
		return changeOwnPasswordWithBody(mvc, sessionJwt, ownPasswordBody(currentPassword, newPassword));
	}

	/**
	 * A change of the own password with the text as the body, also a text that is not JSON, with the media type
	 * {@code application/json} and the session JWT as the bearer token.
	 */
	public static MvcTestResult changeOwnPasswordWithBody(MockMvcTester mvc, String sessionJwt, String body) {
		return mvc.put().uri(OWN_PASSWORD_PATH).header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt)
			.contentType(MediaType.APPLICATION_JSON).content(body).exchange();
	}

	/**
	 * The JSON body of a change of the own password, with the fields {@value #CURRENT_PASSWORD} and
	 * {@value #NEW_PASSWORD}. A JSON escape keeps each character of the values.
	 */
	public static String ownPasswordBody(String currentPassword, String newPassword) {
		ObjectNode body = JSON.createObjectNode();
		body.put(CURRENT_PASSWORD, currentPassword);
		body.put(NEW_PASSWORD, newPassword);
		return JSON.writeValueAsString(body);
	}

	/**
	 * A change of the own email of the sender: a {@code PUT} request to {@value #OWN_EMAIL_PATH} with the body of
	 * {@link #ownEmailBody}, the media type {@code application/json}, and the session JWT as the bearer token.
	 */
	public static MvcTestResult changeOwnEmail(MockMvcTester mvc, String sessionJwt, String currentPassword,
			String email) {
		return changeOwnEmailWithBody(mvc, sessionJwt, ownEmailBody(currentPassword, email));
	}

	/**
	 * A change of the own email with the text as the body, also a text that is not JSON, with the media type
	 * {@code application/json} and the session JWT as the bearer token.
	 */
	public static MvcTestResult changeOwnEmailWithBody(MockMvcTester mvc, String sessionJwt, String body) {
		return mvc.put().uri(OWN_EMAIL_PATH).header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt)
			.contentType(MediaType.APPLICATION_JSON).content(body).exchange();
	}

	/**
	 * The JSON body of a change of the own email, with the fields {@value #CURRENT_PASSWORD} and {@value #EMAIL}. A
	 * JSON escape keeps each character of the values.
	 */
	public static String ownEmailBody(String currentPassword, String email) {
		ObjectNode body = JSON.createObjectNode();
		body.put(CURRENT_PASSWORD, currentPassword);
		body.put(EMAIL, email);
		return JSON.writeValueAsString(body);
	}

	/**
	 * The JSON body of a make with the username and the email and no roles, so that the new OpenCelium user gets the
	 * default role. A JSON escape keeps each character of the values.
	 *
	 * @param username the username; {@code null} for a body without the field
	 * @param email    the email; {@code null} for a body without the field
	 */
	public static String makeBody(String username, String email) {
		ObjectNode body = JSON.createObjectNode();
		if (username != null) {
			body.put(USERNAME, username);
		}
		if (email != null) {
			body.put(EMAIL, email);
		}
		return JSON.writeValueAsString(body);
	}

	/**
	 * A JSON object with the fields in their order, for a body that {@link #makeBody} cannot give: a field with
	 * {@code null} is in the body as a JSON {@code null}, and a list is a JSON array, for example the field
	 * {@value #ROLES}. A JSON escape keeps each character of the values.
	 */
	public static String jsonBody(Map<String, ?> fields) {
		return JSON.writeValueAsString(fields);
	}

	/** The items of a successful read of the list of the OpenCelium users, which is a JSON array. */
	public static List<Map<String, Object>> itemsOf(MvcTestResult list) {
		assertThat(list).as("the read of the list of the OpenCelium users").hasStatusOk();
		assertThat(list).bodyJson().as("the list of the OpenCelium users").extractingPath("$").asArray();
		return JSON.readValue(LoginRequests.bodyOf(list), ITEMS);
	}

	/** The fields of the body of a response, which is a JSON object. */
	public static Map<String, Object> fieldsOf(MvcTestResult response) {
		assertThat(response).bodyJson().as("the body of the response").extractingPath("$").asMap();
		return JSON.readValue(LoginRequests.bodyOf(response), new TypeReference<Map<String, Object>>() {
		});
	}

	/** The value of the field {@value #ID} in the response of a make: the user ID of the new OpenCelium user. */
	public static String userIdOf(MvcTestResult make) {
		assertThat(make).as("a response with a user ID").bodyJson().hasPath("$." + ID);
		Object id = JsonPath.read(LoginRequests.bodyOf(make), "$." + ID);
		assertThat(id).as("the field " + ID).isInstanceOf(String.class);
		return (String) id;
	}

	/**
	 * The value of the field {@value #PASSWORD} in the response of a make or of a password reset: the generated password
	 * as a JSON text.
	 */
	public static String passwordOf(MvcTestResult make) {
		assertThat(make).as("a response with a generated password").bodyJson().hasPath("$." + PASSWORD);
		Object password = JsonPath.read(LoginRequests.bodyOf(make), "$." + PASSWORD);
		assertThat(password).as("the field " + PASSWORD).isInstanceOf(String.class);
		return (String) password;
	}

}
