package io.opencelium.core.auth.totp;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;

import io.opencelium.core.auth.OpenEndpoint;
import io.opencelium.core.settings.SettingDefinition;
import io.opencelium.core.settings.SettingType;

/**
 * The installation setting of the TOTP block: the number of wrong codes of an OpenCelium user that starts the block,
 * from 1 to 10, 5 by default. An installation admin changes it through the settings API, and the end of a login with a
 * TOTP challenge reads it at each wrong code. Also the {@link RecoveryCodes} that the confirmation of the TOTP setup
 * uses to make the recovery codes, and the open endpoint of the end of a login.
 */
@Configuration(proxyBeanMethods = false)
class TotpConfig {

	/** The setting key of the limit of the wrong codes. */
	static final String MAX_WRONG_CODES = "totp.max-wrong-codes";

	@Bean
	SettingDefinition totpMaxWrongCodesSetting() {
		return new SettingDefinition(MAX_WRONG_CODES, SettingType.INTEGER, 5, 1, 10);
	}

	@Bean
	RecoveryCodes recoveryCodes() {
		return new RecoveryCodes();
	}

	/** The end of a login with TOTP on needs no session JWT: the session starts only after the code. */
	@Bean
	OpenEndpoint totpLoginEndpoint() {
		return new OpenEndpoint(HttpMethod.POST, TotpController.LOGIN_PATH);
	}

}
