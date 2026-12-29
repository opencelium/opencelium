package io.opencelium.core.auth.oidc;

import java.time.Clock;
import java.time.Duration;
import java.util.List;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.client.ClientHttpRequestFactory;

import io.opencelium.core.auth.OpenEndpoint;
import io.opencelium.core.auth.shared.LoginPlaces;
import io.opencelium.core.config.OpenCeliumProperties;
import io.opencelium.core.settings.SettingDefinition;
import io.opencelium.core.settings.SettingReader;
import io.opencelium.core.settings.SettingType;
import io.opencelium.core.user.RoleMappingLinks;

@Configuration(proxyBeanMethods = false)
class OidcConfig {

	static final String REQUEST_FACTORY = "oidcRequestFactory";

	static final String LOGIN_PLACES = "oidcLoginPlaces";

	private static final Duration CALL_TIMEOUT = Duration.ofSeconds(10);

	@Bean(name = REQUEST_FACTORY, defaultCandidate = false)
	ClientHttpRequestFactory oidcRequestFactory() {
		return OidcRequestFactory.create(CALL_TIMEOUT);
	}

	@Bean
	OidcIdTokenCheck oidcIdTokenCheck(@Qualifier(REQUEST_FACTORY) ClientHttpRequestFactory requestFactory,
			Clock clock) {
		return new OidcIdTokenCheck(requestFactory, clock);
	}

	@Bean
	OidcDiscovery oidcDiscovery(@Qualifier(REQUEST_FACTORY) ClientHttpRequestFactory requestFactory) {
		return new OidcDiscovery(requestFactory);
	}

	@Bean
	OidcDiscoveryCache oidcDiscoveryCache(OidcDiscovery discovery, Clock clock) {
		return new OidcDiscoveryCache(discovery, clock);
	}

	@Bean(name = LOGIN_PLACES, defaultCandidate = false)
	LoginPlaces oidcLoginPlaces() {
		return new LoginPlaces();
	}

	@Bean
	OidcStartedLogins oidcStartedLogins(OidcLoginRepository logins, Clock clock) {
		return new OidcStartedLogins(logins, clock);
	}

	@Bean
	SettingDefinition oidcProvidersSetting(OpenCeliumProperties properties, OidcDiscovery discovery) {
		var rule = new OidcProvidersDiscoveryRule(new OidcProviders(properties.deploymentMode()), discovery);
		return new SettingDefinition(OidcProviders.KEY, SettingType.LIST, List.of(), 0, Integer.MAX_VALUE,
				OidcProviders.ITEMS, rule);
	}

	@Bean
	RoleMappingLinks oidcRoleMappingLinks(SettingReader settings) {
		return new OidcRoleMappingLinks(settings);
	}

	@Bean
	OpenEndpoint loginOptionsEndpoint() {
		return new OpenEndpoint(HttpMethod.GET, LoginOptionsController.PATH);
	}

	@Bean
	OpenEndpoint oidcLoginEndpoint() {
		return new OpenEndpoint(HttpMethod.GET, OidcLoginController.PATH);
	}

	@Bean
	OpenEndpoint oidcCallbackEndpoint() {
		return new OpenEndpoint(HttpMethod.GET, OidcLoginController.CALLBACK_PATH);
	}

}
