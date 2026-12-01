package io.opencelium.core.testsupport;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;

import com.jayway.jsonpath.JsonPath;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.core.setup.SetupContext;
import io.opencelium.core.testsupport.fixture.TotpFixture;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The requests of a login, of the current OpenCelium user, of a refresh, of a logout, of the exchange of a login
 * code, of the TOTP setup and of its confirmation, for a full-application test with MockMvc. The default admin of the
 * setup exists in each self-host test database: core makes it at the start of an empty database.
 */
public final class LoginRequests {

	public static final String LOGIN_PATH = "/api/auth";

	public static final String ME_PATH = "/api/auth/me";

	public static final String REFRESH_PATH = "/api/auth/refresh";

	public static final String LOGOUT_PATH = "/api/auth/logout";

	/** The exchange of the login code of a redirect login for the 2 tokens of its session. */
	public static final String LOGIN_CODE_PATH = "/api/auth/login-code";

	/** The start of the TOTP setup of the current OpenCelium user. */
	public static final String TOTP_SETUP_PATH = "/api/auth/totp/setup";

	/** The confirmation of the TOTP setup of the current OpenCelium user with a TOTP code. */
	public static final String TOTP_CONFIRM_PATH = "/api/auth/totp/confirm";

	private LoginRequests() {
	}

	/** A login with the name and the password, as the HTTP client sends it. */
	public static MvcTestResult logIn(MockMvcTester mvc, String username, String password) {
		return mvc.post().uri(LOGIN_PATH).contentType(MediaType.APPLICATION_JSON).content(loginBody(username, password))
				.exchange();
	}

	/** The JSON body of a login; the values must need no JSON escape. */
	public static String loginBody(String username, String password) {
		return "{\"username\": \"" + username + "\", \"password\": \"" + password + "\"}";
	}

	/** A successful login of the default admin, with the admin password {@code 1234}. */
	public static MvcTestResult logInAsTheDefaultAdmin(MockMvcTester mvc) {
		MvcTestResult login = logIn(mvc, SetupContext.DEFAULT_ADMIN_USERNAME, SetupContext.FIRST_ADMIN_PASSWORD);
		assertThat(login).as("the login of the default admin").hasStatusOk();
		return login;
	}

	/** The session JWT of a login of the default admin, with the admin password {@code 1234}. */
	public static String sessionJwtOfTheDefaultAdmin(MockMvcTester mvc) {
		return sessionJwtOf(logInAsTheDefaultAdmin(mvc));
	}

	/** The value of the field {@code sessionJwt} in the response of a login or of a refresh. */
	public static String sessionJwtOf(MvcTestResult response) {
		return JsonPath.read(bodyOf(response), "$.sessionJwt");
	}

	/** The value of the field {@code refreshToken} in the response of a login or of a refresh. */
	public static String refreshTokenOf(MvcTestResult response) {
		assertThat(response).as("a response with a refresh token").bodyJson().hasPath("$.refreshToken");
		return JsonPath.read(bodyOf(response), "$.refreshToken");
	}

	/** The body of the response as UTF-8 text, the encoding of a JSON response. */
	public static String bodyOf(MvcTestResult result) {
		return new String(result.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
	}

	/**
	 * The response is an error in the problem-details form, with the status code in the status line and in the body,
	 * the error code in the field {@code code}, and no token.
	 */
	public static void assertProblem(MvcTestResult response, HttpStatus status, String code) {
		assertThat(response).hasStatus(status).hasContentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON);
		assertThat(response).bodyJson().extractingPath("$.status").isEqualTo(status.value());
		assertThat(response).bodyJson().extractingPath("$.code").isEqualTo(code);
		assertThat(response).bodyJson().doesNotHavePath("$.sessionJwt").doesNotHavePath("$.refreshToken");
	}

	/** A request for the current OpenCelium user, with the token as the bearer token. */
	public static MvcTestResult me(MockMvcTester mvc, String token) {
		return mvc.get().uri(ME_PATH).header(HttpHeaders.AUTHORIZATION, "Bearer " + token).exchange();
	}

	/** The value of the field {@code totpOn} in the response for the current OpenCelium user: a JSON boolean. */
	public static boolean totpOnOf(MvcTestResult response) {
		assertThat(response).as("a response with the field totpOn").bodyJson().hasPath("$.totpOn");
		Object totpOn = JsonPath.read(bodyOf(response), "$.totpOn");
		assertThat(totpOn).as("the field totpOn").isInstanceOf(Boolean.class);
		return (Boolean) totpOn;
	}

	/** A refresh of the session, with the token as the bearer token. */
	public static MvcTestResult refresh(MockMvcTester mvc, String token) {
		return mvc.post().uri(REFRESH_PATH).header(HttpHeaders.AUTHORIZATION, "Bearer " + token).exchange();
	}

	/** A logout, with the token as the bearer token. */
	public static MvcTestResult logOut(MockMvcTester mvc, String token) {
		return mvc.post().uri(LOGOUT_PATH).header(HttpHeaders.AUTHORIZATION, "Bearer " + token).exchange();
	}

	/**
	 * The exchange of a login code, as the HTTP client sends it after a redirect login: the token as the bearer token,
	 * and the login verifier in the JSON body.
	 */
	public static MvcTestResult exchange(MockMvcTester mvc, String token, String loginVerifier) {
		return exchangeWithBody(mvc, token, exchangeBody(loginVerifier));
	}

	/** An exchange with the token as the bearer token and the text as the JSON body, also a text that is not JSON. */
	public static MvcTestResult exchangeWithBody(MockMvcTester mvc, String token, String body) {
		return mvc.post().uri(LOGIN_CODE_PATH).header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
				.contentType(MediaType.APPLICATION_JSON).content(body).exchange();
	}

	/** The JSON body of an exchange; the login verifier must need no JSON escape. */
	public static String exchangeBody(String loginVerifier) {
		return "{\"loginVerifier\": \"" + loginVerifier + "\"}";
	}

	/** The start of the TOTP setup, with the token as the bearer token and without a body. */
	public static MvcTestResult totpSetup(MockMvcTester mvc, String token) {
		return mvc.post().uri(TOTP_SETUP_PATH).header(HttpHeaders.AUTHORIZATION, "Bearer " + token).exchange();
	}

	/** The value of the field {@code totpSecret} in the response of a TOTP setup: the Base32 text of the secret. */
	public static String totpSecretOf(MvcTestResult response) {
		assertThat(response).as("a response with a TOTP secret").bodyJson().hasPath("$.totpSecret");
		return JsonPath.read(bodyOf(response), "$.totpSecret");
	}

	/** The value of the field {@code otpauthUri} in the response of a TOTP setup. */
	public static String otpauthUriOf(MvcTestResult response) {
		assertThat(response).as("a response with an otpauth URI").bodyJson().hasPath("$.otpauthUri");
		return JsonPath.read(bodyOf(response), "$.otpauthUri");
	}

	/** The confirmation of the TOTP setup with the TOTP code, with the token as the bearer token. */
	public static MvcTestResult totpConfirm(MockMvcTester mvc, String token, String code) {
		return totpConfirmWithBody(mvc, token, totpConfirmBody(code));
	}

	/** A confirmation with the token as the bearer token and the text as the JSON body, also a text that is no JSON. */
	public static MvcTestResult totpConfirmWithBody(MockMvcTester mvc, String token, String body) {
		return mvc.post().uri(TOTP_CONFIRM_PATH).header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
				.contentType(MediaType.APPLICATION_JSON).content(body).exchange();
	}

	/** The JSON body of a confirmation; the code must need no JSON escape. */
	public static String totpConfirmBody(String code) {
		return "{\"code\": \"" + code + "\"}";
	}

	/**
	 * The texts of the field {@code recoveryCodes} in the response of a confirmation. Each recovery code is a JSON
	 * text, so that its leading zeros stay.
	 */
	public static List<String> recoveryCodesOf(MvcTestResult response) {
		assertThat(response).as("a response with recovery codes").bodyJson().hasPath("$.recoveryCodes");
		List<Object> codes = JsonPath.read(bodyOf(response), "$.recoveryCodes");
		assertThat(codes).as("the recovery codes")
			.allSatisfy(code -> assertThat(code).isInstanceOf(String.class));
		return codes.stream().map(String.class::cast).toList();
	}

	/**
	 * Turns on TOTP for the OpenCelium user of the token, as a person does with an authenticator app: a TOTP setup,
	 * and its confirmation with the TOTP code that the app shows at the instant for the TOTP secret of the setup.
	 *
	 * @param at the time of the clock of the application
	 * @return the response of the confirmation, with the recovery codes
	 */
	public static MvcTestResult turnOnTotp(MockMvcTester mvc, String token, Instant at) {
		MvcTestResult setup = totpSetup(mvc, token);
		assertThat(setup).as("the TOTP setup").hasStatusOk();
		MvcTestResult confirm = totpConfirm(mvc, token, TotpFixture.code(totpSecretOf(setup), at));
		assertThat(confirm).as("the confirmation of the TOTP setup").hasStatusOk();
		return confirm;
	}

}
