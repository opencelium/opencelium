package io.opencelium.core.auth.session;

import java.util.List;
import java.util.Optional;
import java.util.TreeSet;

import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.HandlerMapping;

import io.opencelium.core.auth.AuthError;
import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.config.ApiPath;
import io.opencelium.core.icon.IconKind;
import io.opencelium.core.icon.SubjectIconService;
import io.opencelium.core.user.UserDocument;
import io.opencelium.core.user.UserService;

/**
 * The HTTP endpoints of a session after the login: the exchange of a login code, the refresh, the logout and the data
 * of the current OpenCelium user. Each endpoint keeps its own filter chain ({@link FilterChainConfig}): the exchange
 * takes a login code, the refresh and the logout take a refresh token, and the current user takes a session JWT.
 * <p>
 * A refusal gets an error response with a code ({@link AuthError}) and 1 log line with the path and the reason. No log
 * line and no {@code toString} of a body holds a token, a login code, a login verifier or its hash.
 */
@RestController
final class SessionController {

	private static final String BASE = ApiPath.PREFIX + "/auth";

	static final String LOGIN_CODE_PATH = BASE + "/login-code";

	static final String REFRESH_PATH = BASE + "/refresh";

	static final String LOGOUT_PATH = BASE + "/logout";

	static final String ME_PATH = BASE + "/me";

	/**
	 * The form of a login verifier: 43 to 128 characters, the letters {@code A} to {@code Z} and {@code a} to
	 * {@code z}, the digits, and {@code -}, {@code .}, {@code _} and {@code ~}. 43 characters at least, so that it
	 * cannot be guessed from the hash in the login code, which the browser can read; ASCII only, so that the hash of a
	 * character outside ASCII does not equal the hash of another character.
	 */
	static final String LOGIN_VERIFIER_FORM = "[A-Za-z0-9._~-]{43,128}";

	private static final Log log = LogFactory.getLog(SessionController.class);

	private final SessionService sessions;

	private final UserService users;

	private final SubjectIconService icons;

	SessionController(SessionService sessions, UserService users, SubjectIconService icons) {
		this.sessions = sessions;
		this.users = users;
		this.icons = icons;
	}

	/** A wrong login verifier uses nothing: the login code stays valid. */
	@PostMapping(LOGIN_CODE_PATH)
	ResponseEntity<TokenResponse> exchange(Authentication login, @Valid @RequestBody ExchangeRequest request) {
		return ResponseEntity.ok(TokenResponse.of(sessions.exchange(tokenOf(login), request.loginVerifier())));
	}

	@PostMapping(REFRESH_PATH)
	ResponseEntity<TokenResponse> refresh(Authentication login) {
		return ResponseEntity.ok(TokenResponse.of(sessions.refresh(tokenOf(login))));
	}

	/** The response has the status code 204 and no body, also for a session that ended already. */
	@PostMapping(LOGOUT_PATH)
	ResponseEntity<Void> logOut(Authentication login) {
		sessions.end(tokenOf(login));
		return ResponseEntity.noContent().build();
	}

	/**
	 * The roles are those of the session JWT, and the field {@code icon} is the fingerprint of the icon of the user, or
	 * {@code null} without an icon. A user that does not exist any more gets {@code session-ended}, as a
	 * refresh of that session does; the session record stays until the next refresh deletes it.
	 */
	@GetMapping(ME_PATH)
	ResponseEntity<?> me(@AuthenticationPrincipal UserPrincipal principal) {
		Optional<UserDocument> found = users.findById(principal.userId());
		if (found.isEmpty()) {
			return refuse(ME_PATH, AuthError.SESSION_ENDED, "the OpenCelium user " + principal.userId()
					+ " of the session " + principal.sessionId() + " does not exist");
		}
		UserDocument user = found.get();
		return ResponseEntity.ok(new CurrentUser(user.id(), user.username(), user.email(),
				principal.tenantId().value(), List.copyOf(new TreeSet<>(principal.roles())), user.isTotpOn(),
				icons.fingerprintOf(IconKind.USERS, user.id()).orElse(null)));
	}

	@ExceptionHandler(InvalidLoginVerifierException.class)
	ResponseEntity<ProblemDetail> invalidLoginVerifier() {
		return refuse(LOGIN_CODE_PATH, AuthError.INVALID_LOGIN_VERIFIER,
				"the hash of the login verifier is not the hash of the login code");
	}

	/**
	 * The exchange and the refresh throw it. The path is the pattern that Spring matched, so it is 1 of the paths
	 * above and never a value of the request.
	 */
	@ExceptionHandler(SessionEndedException.class)
	ResponseEntity<ProblemDetail> sessionEnded(SessionEndedException ended, HttpServletRequest request) {
		String path = String.valueOf(request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE));
		return refuse(path, AuthError.SESSION_ENDED, ended.getMessage());
	}

	/**
	 * A body that is not JSON, also a body of another content type, a JSON body above
	 * {@value AuthError#MAX_BODY_BYTES} bytes, or a body that lacks the login verifier or whose login verifier has
	 * another form than {@value #LOGIN_VERIFIER_FORM}. Only the exchange reads a body. The default handler of Spring
	 * would log the refused value, a login verifier, so this one logs none.
	 */
	@ExceptionHandler({MethodArgumentNotValidException.class, HttpMessageNotReadableException.class,
			HttpMediaTypeNotSupportedException.class})
	ResponseEntity<ProblemDetail> refuseTheBody() {
		return refuse(LOGIN_CODE_PATH, AuthError.BAD_EXCHANGE, "the body is not valid");
	}

	private static ResponseEntity<ProblemDetail> refuse(String path, AuthError error, String reason) {
		log.info("A request to " + path + " was refused with the code " + error.code() + ": " + reason + ".");
		return error.response();
	}

	/** The login of the exchange, the refresh and the logout keeps its bearer token as the credentials. */
	private static Jwt tokenOf(Authentication login) {
		return (Jwt) login.getCredentials();
	}

	/**
	 * @param loginVerifier the login verifier of the HTTP client that started the login, of the form
	 *                      {@value SessionController#LOGIN_VERIFIER_FORM}. {@link #toString()} does not show it.
	 */
	record ExchangeRequest(@NotNull @Pattern(regexp = LOGIN_VERIFIER_FORM) String loginVerifier) {

		@Override
		public String toString() {
			return "ExchangeRequest[loginVerifier=****]";
		}

	}

	/**
	 * @param email  the email in lower case, or {@code null} when the user has none
	 * @param totpOn whether the user confirmed a TOTP setup: false without TOTP data and during an unconfirmed setup
	 * @param icon   the fingerprint of the icon of the user, or {@code null} without an icon; the body holds the field
	 *               in both cases
	 */
	@JsonInclude(JsonInclude.Include.ALWAYS)
	record CurrentUser(String id, String username, String email, String tenantId, List<String> roles,
			boolean totpOn, String icon) {

		CurrentUser {
			roles = List.copyOf(roles);
		}

	}

}
