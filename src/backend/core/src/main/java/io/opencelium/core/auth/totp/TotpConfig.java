package io.opencelium.core.auth.totp;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;

import io.opencelium.core.auth.OpenEndpoint;
import io.opencelium.core.settings.SettingDefinition;
import io.opencelium.core.settings.SettingType;

@Configuration(proxyBeanMethods = false)
class TotpConfig {

	static final String MAX_WRONG_CODES = "totp.max-wrong-codes";

	@Bean
	SettingDefinition totpMaxWrongCodesSetting() {
		// The number of tries in StoredUserTotpService.takeTotpAttempt fits the maximum of 10: a larger maximum needs
		// more tries.
		return new SettingDefinition(MAX_WRONG_CODES, SettingType.INTEGER, 5, 1, 10);
	}

	@Bean
	RecoveryCodes recoveryCodes() {
		return new RecoveryCodes();
	}

	@Bean
	OpenEndpoint totpLoginEndpoint() {
		return new OpenEndpoint(HttpMethod.POST, TotpController.LOGIN_PATH);
	}

}
