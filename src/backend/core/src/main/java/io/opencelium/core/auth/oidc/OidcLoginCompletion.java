package io.opencelium.core.auth.oidc;

import java.time.Clock;
import java.util.Arrays;
import java.util.Optional;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.core.auth.session.AuthenticatedUser;
import io.opencelium.core.auth.session.SessionService;
import io.opencelium.core.auth.shared.LoginPlaces;
import io.opencelium.core.auth.shared.LoginPlacesBusyException;
import io.opencelium.core.config.DeploymentMode;
import io.opencelium.core.config.OpenCeliumProperties;
import io.opencelium.core.settings.SettingReader;
import io.opencelium.core.user.EmailTakenException;
import io.opencelium.core.user.MappedRoles;
import io.opencelium.core.user.OidcIdentity;
import io.opencelium.core.user.OidcUserService;
import io.opencelium.core.user.UserAccount;
import io.opencelium.core.user.UserLockedException;

/**
 * Completes an OIDC login at the answer of the IdP: it reads and deletes the login record of the state, gets the ID
 * token for the code of the IdP and checks it, finds or makes the OpenCelium user of the ID token, starts a session
 * and issues its login code. A refused answer starts no session.
 * <p>
 * The checks run in this order, and the first that fails gives the error:
 * <ol>
 * <li>The deployment mode must have the OIDC login strategy, and the provider ID must have the form of one and name an
 * OIDC provider: else {@code unknown-provider}. In the cloud mode core reads no setting and no tenant document, and it
 * makes no request to an IdP.</li>
 * <li>The state must have the form of a state that core makes, and it must name a login record of that OIDC provider,
 * which core reads and deletes in 1 operation, and the login must not have ended: else {@code login-expired}. A state of
 * another form causes no read of the database. A second answer finds no record. The record of another OIDC provider
 * stays.</li>
 * <li>The answer must have no error and must have a code: else {@code idp-error}.</li>
 * <li>A read of the discovery document must not have failed less than 10 seconds ago: else {@code idp-error}.</li>
 * <li>The login must get a place, because only a limited number of logins waits for an IdP at the same time: else
 * {@code idp-busy}. The login record is used up, so the person starts the login again.</li>
 * <li>The read of the discovery document, the token request and the request of the public keys must succeed: else
 * {@code idp-error}.</li>
 * <li>The ID token must pass its checks: else {@code invalid-id-token}.</li>
 * <li>The OpenCelium user of the ID token must not be locked: else {@code user-locked}. The user comes from the OIDC
 * link, or from the verified email when the OIDC provider has the email-link option.</li>
 * <li>A new OpenCelium user with the verified email of the ID token must not take the email of another OpenCelium user:
 * else {@code email-taken}.</li>
 * </ol>
 * An OIDC provider with role mapping also gives the roles of the groups of the ID token to the user feature, which sets
 * the roles of the OpenCelium user; the session of the login has the roles that the OpenCelium user has after that.
 * Each refusal writes 1 line to the log with the code and a fixed reason. The line names the provider ID only after the
 * check of its form, and it never has the state, the code, a token, the nonce, the PKCE verifier, the client secret or a
 * part of an answer of the IdP. Core reads the client secret from the secret provider just before the token request,
 * and zeroes its bytes after it, also when the request fails.
 */
@Service
class OidcLoginCompletion {

	private static final Log log = LogFactory.getLog(OidcLoginCompletion.class);

	private final DeploymentMode mode;

	private final SettingReader settings;

	private final SecretProvider secrets;

	private final OidcDiscoveryCache discovery;

	private final OidcIdTokenCheck idTokens;

	private final LoginPlaces places;

	private final OidcLoginRepository logins;

	private final OidcUserService users;

	private final SessionService sessions;

	private final Clock clock;

	OidcLoginCompletion(OpenCeliumProperties properties, SettingReader settings, SecretProvider secrets,
			OidcDiscoveryCache discovery, OidcIdTokenCheck idTokens,
			@Qualifier(OidcConfig.LOGIN_PLACES) LoginPlaces places, OidcLoginRepository logins, OidcUserService users,
			SessionService sessions, Clock clock) {
		this.mode = properties.deploymentMode();
		this.settings = settings;
		this.secrets = secrets;
		this.discovery = discovery;
		this.idTokens = idTokens;
		this.places = places;
		this.logins = logins;
		this.users = users;
		this.sessions = sessions;
		this.clock = clock;
	}

	/**
	 * @param providerId  the provider ID of the path of the redirect URI
	 * @param state       the state of the answer, or {@code null} when the answer has none
	 * @param code        the code of the IdP, or {@code null} when the answer has none
	 * @param error       the error code of the IdP, or {@code null} when the answer has none
	 * @param redirectUri the redirect URI at which the IdP answered, for the token request
	 * @return the login code of the new session, or the error that refuses the answer
	 */
	OidcLoginOutcome complete(String providerId, String state, String code, String error, String redirectUri) {
		return switch (mode) {
			case SELF_HOST -> completeInSelfHost(providerId, state, code, error, redirectUri);
			case CLOUD -> refuse(OidcLoginError.UNKNOWN_PROVIDER, "the cloud mode has no OIDC login strategy.");
		};
	}

	private OidcLoginOutcome completeInSelfHost(String providerId, String state, String code, String error,
			String redirectUri) {
		if (!OidcProviders.isProviderId(providerId)) {
			return refuse(OidcLoginError.UNKNOWN_PROVIDER, "the provider ID has no valid form.");
		}
		Optional<OidcProvider> found = OidcProvider.find(settings.items(OidcProviders.KEY), providerId);
		if (found.isEmpty() || found.get().clientSecret() == null) {
			return refuse(OidcLoginError.UNKNOWN_PROVIDER,
					"no OIDC provider with a client secret has the provider ID " + providerId + ".");
		}
		OidcProvider provider = found.get();
		if (!OidcAuthorizationRequest.hasStateForm(state)) {
			return refuse(OidcLoginError.LOGIN_EXPIRED,
					"the answer for the OIDC provider " + providerId + " has no state of the form that core makes.");
		}
		Optional<OidcLoginRecord> login = logins.take(providerId, state);
		if (login.isEmpty()) {
			return refuse(OidcLoginError.LOGIN_EXPIRED,
					"the state of the answer names no login of the OIDC provider " + providerId + ".");
		}
		if (!clock.instant().isBefore(login.get().expiresAt())) {
			return refuse(OidcLoginError.LOGIN_EXPIRED,
					"the login of the OIDC provider " + providerId + " ended before the answer.");
		}
		if (error != null) {
			return refuse(OidcLoginError.IDP_ERROR,
					"the IdP of the OIDC provider " + providerId + " answered with an error.");
		}
		if (code == null || code.isEmpty()) {
			return refuse(OidcLoginError.IDP_ERROR,
					"the answer of the IdP of the OIDC provider " + providerId + " has no code.");
		}
		Person person;
		try {
			// A kept failure ends the login here, before a wait for a place.
			discovery.kept(providerId, provider.issuerUrl());
			person = places.inAPlace(() -> personOf(provider, providerId, login.get(), code, redirectUri));
		}
		catch (LoginPlacesBusyException ex) {
			return refuse(OidcLoginError.IDP_BUSY,
					"other logins still wait for an IdP, so the answer for the OIDC provider " + providerId
							+ " got no place.");
		}
		catch (NoDiscoveryDocumentException | IdpErrorException ex) {
			return refuse(OidcLoginError.IDP_ERROR, ex.getMessage());
		}
		catch (InvalidIdTokenException ex) {
			return refuse(OidcLoginError.INVALID_ID_TOKEN, ex.getMessage());
		}
		UserAccount user;
		try {
			user = userOf(provider, providerId, person.identity(), person.roles());
		}
		catch (UserLockedException ex) {
			return refuse(OidcLoginError.USER_LOCKED,
					"the OpenCelium user of the login of the OIDC provider " + providerId + " is locked.");
		}
		catch (EmailTakenException ex) {
			return refuse(OidcLoginError.EMAIL_TAKEN,
					"another OpenCelium user has the verified email of the login of the OIDC provider " + providerId
							+ ".");
		}
		var authenticated = new AuthenticatedUser(user.id(), user.tenantId(), user.roles());
		return new OidcLoginOutcome.LoginCode(
				sessions.startForLoginCode(authenticated, login.get().loginVerifierHash()));
	}

	/**
	 * The person of the ID token that the IdP gives for the code. This part of the login has each request to the IdP: the
	 * read of the discovery document, the token request and the request of the public keys.
	 *
	 * @throws NoDiscoveryDocumentException when the IdP gives no discovery document
	 * @throws IdpErrorException            when the token request or the request of the public keys fails
	 * @throws InvalidIdTokenException      when the ID token does not pass its checks
	 */
	private Person personOf(OidcProvider provider, String providerId, OidcLoginRecord login, String code,
			String redirectUri) {
		OidcDiscoveryDocument document = discovery.discover(providerId, provider.issuerUrl());
		var request = new OidcTokenRequest(providerId, document, provider.clientId(), redirectUri,
				login.codeVerifier(), login.nonce());
		byte[] clientSecret = secrets.read(provider.clientSecret());
		try {
			if (!provider.hasRoleMapping()) {
				return new Person(idTokens.exchange(request, code, clientSecret), null);
			}
			CheckedIdToken checked = idTokens.exchange(request, code, clientSecret, provider.groupClaim());
			return new Person(checked.identity(), new MappedRoles(
					provider.roleMap().rolesOf(checked.groups(), String::equals), checked.groups().isEmpty()));
		}
		finally {
			Arrays.fill(clientSecret, (byte) 0);
		}
	}

	/**
	 * The OpenCelium user of the ID token. A provider with role mapping gives the roles of the groups of the person, so
	 * that the user feature sets them; a provider without it gives none, and the user keeps its roles.
	 */
	private UserAccount userOf(OidcProvider provider, String providerId, OidcIdentity identity, MappedRoles roles) {
		if (roles == null) {
			return provider.emailLink() ? users.findOrCreateByOidcLinkOrEmail(providerId, identity)
					: users.findOrCreateByOidcLink(providerId, identity);
		}
		return provider.emailLink() ? users.findOrCreateByOidcLinkOrEmail(providerId, identity, roles)
				: users.findOrCreateByOidcLink(providerId, identity, roles);
	}

	/** The refusal of the answer and the line of the log. The reason is a fixed text, or the message of an error. */
	private static OidcLoginOutcome refuse(OidcLoginError error, String reason) {
		log.info("The answer of an OIDC login is refused with the code " + error.code() + ": " + reason);
		return new OidcLoginOutcome.Refused(error);
	}

	/**
	 * The person of a checked ID token.
	 *
	 * @param roles the roles of the groups of the person, or {@code null} for an OIDC provider without role mapping
	 */
	private record Person(OidcIdentity identity, MappedRoles roles) {

	}

}
