package io.opencelium.core.proxy;

import java.util.List;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import io.opencelium.core.settings.SettingDefinition;
import io.opencelium.core.settings.SettingList;
import io.opencelium.core.settings.SettingList.ItemField;
import io.opencelium.core.settings.SettingList.TextCount;
import io.opencelium.core.settings.SettingOwner;
import io.opencelium.core.settings.SettingType;

/**
 * The global proxy of a tenant, as the tenant setting {@code proxy.servers}: a list with at most 1 item and no item by
 * default. An item has its ID, the proxy URL, the optional proxy username, the proxy password that needs the proxy
 * username, and the hosts that core reaches without the proxy, none by default. The proxy password is the secret field
 * and belongs to the proxy URL: a change with a new proxy URL must give it again.
 */
@Configuration(proxyBeanMethods = false)
class ProxyConfig {

	static final String KEY = "proxy.servers";

	static final String ID = "id";

	static final String USERNAME = "username";

	static final String PASSWORD = "password";

	private static final int MAX_PROXIES = 1;

	private static final int MAX_NO_PROXY_HOSTS = 100;

	@Bean
	SettingDefinition proxyServersSetting() {
		SettingList proxy = new SettingList(List.of(new ItemField(ID, SettingType.TEXT, null, 1, 40),
				new ItemField(ProxySettingRule.URL, SettingType.TEXT, null, 1, 255),
				ItemField.optional(USERNAME, SettingType.TEXT, 1, 255),
				new ItemField(PASSWORD, SettingType.SECRET, null, 1, 255),
				new ItemField(ProxySettingRule.NO_PROXY_HOSTS, SettingType.TEXT, List.of(), 1, 255,
						new TextCount(0, MAX_NO_PROXY_HOSTS), null)),
				ID, PASSWORD, ProxySettingRule.URL)
			.withSecretNeeding(USERNAME);
		return new SettingDefinition(KEY, SettingType.LIST, List.of(), 0, MAX_PROXIES, proxy, new ProxySettingRule(),
				SettingOwner.TENANT);
	}

}
