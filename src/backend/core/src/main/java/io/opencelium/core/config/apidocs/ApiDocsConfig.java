package io.opencelium.core.config.apidocs;

import java.util.List;

import io.swagger.v3.core.converter.ModelConverters;
import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityScheme;
import io.swagger.v3.oas.models.servers.Server;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import io.opencelium.core.config.ApiDocs;
import io.opencelium.core.config.ApiProblem;

@Configuration(proxyBeanMethods = false)
@ConditionalOnBooleanProperty(ApiDocs.ENABLED)
class ApiDocsConfig {

	private static final String API_VERSION = "1";

	/** Without a server, springdoc would put the host of the request into the document. */
	private static final String SAME_ORIGIN = "/";

	@Bean
	OpenAPI openApi() {
		Components components = new Components()
			.addSecuritySchemes(ApiDocs.SESSION_JWT,
					bearer("The session JWT of a login. The login, the end of a login with TOTP and the exchange of a"
							+ " login code give it, and it is valid for a short time. A refresh gives a new one."))
			.addSecuritySchemes(ApiDocs.REFRESH_TOKEN,
					bearer("The refresh token of a session. Only the refresh and the logout take it."))
			.addSecuritySchemes(ApiDocs.LOGIN_CODE,
					bearer("The login code that an OIDC login gives to the login page of the frontend. Only the"
							+ " exchange of a login code takes it."));
		components.setSchemas(ModelConverters.getInstance().read(ApiProblem.class));
		return new OpenAPI()
			.info(new Info().title("OpenCelium core API")
				.version(API_VERSION)
				.description("The REST API of the core application of OpenCelium. Each endpoint names its token: a"
						+ " session JWT, a refresh token, a login code or none. An endpoint with a permission rule"
						+ " names the rule as the scope of its token. Each error has the problem-details form with"
						+ " an error code."))
			.servers(List.of(new Server().url(SAME_ORIGIN).description("The origin of this page.")))
			.components(components);
	}

	@Bean
	OpenApiCustomizer responseBodies() {
		return new ResponseBodies();
	}

	private static SecurityScheme bearer(String description) {
		return new SecurityScheme().type(SecurityScheme.Type.HTTP)
			.scheme("bearer")
			.bearerFormat("JWT")
			.description(description);
	}

}
