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
		// The TTL index removes a record only some time after its end.
		if (!clock.instant().isBefore(login.get().expiresAt())) {
			return refuse(OidcLoginError.LOGIN_EXPIRED,
					"the login of the OIDC provider " + providerId + " ended before the answer.");
		}
		// The log does not show the error code: it is a value of the request.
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

	private UserAccount userOf(OidcProvider provider, String providerId, OidcIdentity identity, MappedRoles roles) {
		if (roles == null) {
			return provider.emailLink() ? users.findOrCreateByOidcLinkOrEmail(providerId, identity)
					: users.findOrCreateByOidcLink(providerId, identity);
		}
		return provider.emailLink() ? users.findOrCreateByOidcLinkOrEmail(providerId, identity, roles)
				: users.findOrCreateByOidcLink(providerId, identity, roles);
	}

	private static OidcLoginOutcome refuse(OidcLoginError error, String reason) {
		log.info("The answer of an OIDC login is refused with the code " + error.code() + ": " + reason);
		return new OidcLoginOutcome.Refused(error);
	}

	/** {@code roles} is {@code null} without role mapping: an OpenCelium user that exists then keeps its roles. */
	private record Person(OidcIdentity identity, MappedRoles roles) {

	}

}
