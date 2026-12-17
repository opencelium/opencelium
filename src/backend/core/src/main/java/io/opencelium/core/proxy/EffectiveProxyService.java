package io.opencelium.core.proxy;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

import org.springframework.stereotype.Service;

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.common.secret.SecretReference;
import io.opencelium.core.settings.SettingReader;
import io.opencelium.execution.request.ProxyAddress;
import io.opencelium.execution.request.RequestProxy;

/**
 * Gives the proxy of the requests of a connector: the effective proxy. The most specific level wins. With
 * {@link ProxyMode#NONE}, the connector has no proxy. With {@link ProxyMode#OWN}, it has the proxy of the connector
 * without no-proxy hosts, because the no-proxy hosts belong to the global proxy. With {@link ProxyMode#INHERIT}, it
 * has the global proxy of the tenant with the no-proxy hosts of the global proxy, and no proxy when the tenant has no
 * global proxy.
 * <p>
 * The service reads the global proxy from the settings at each call and keeps nothing, so a change of the global proxy
 * applies to the next request without a restart. It reads a proxy password only at the moment of use: it gives the
 * bytes to the {@link RequestProxy}, and the request client that sends the request zeroes them. A caller that does not
 * pass the proxy to the request client zeroes {@link RequestProxy#password()} itself.
 */
@Service
public final class EffectiveProxyService {

	private final SettingReader settings;

	private final SecretProvider secrets;

	EffectiveProxyService(SettingReader settings, SecretProvider secrets) {
		this.settings = settings;
		this.secrets = secrets;
	}

	/**
	 * The effective proxy of a connector. The value of an own proxy is read only for {@link ProxyMode#OWN}, and the
	 * proxy password only for a proxy with a proxy username.
	 *
	 * @param mode        the proxy mode of the connector
	 * @param ownUrl      the proxy URL of the connector; used only for the mode {@code own}
	 * @param ownUsername the proxy username of the connector; {@code null} when the proxy has none; used only for the
	 *                    mode {@code own}
	 * @param ownPassword reads the proxy password of the connector as UTF-8 bytes at each call, or gives {@code null}
	 *                    when the connector has none; used only for the mode {@code own}
	 * @return the proxy that the request of the connector goes through, with its proxy password as bytes that the
	 *         caller or the request client zeroes; empty when the request goes without a proxy
	 * @throws IllegalStateException when a stored proxy URL does not have the form of a proxy URL; the message holds no
	 *                               part of the value
	 */
	public Optional<RequestProxy> effectiveProxyOf(ProxyMode mode, String ownUrl, String ownUsername,
			Supplier<byte[]> ownPassword) {
		return switch (mode) {
			case NONE -> Optional.empty();
			case OWN -> Optional.of(proxyOf(ownUrl, ownUsername, ownPassword, List.of()));
			case INHERIT -> globalProxy();
		};
	}

	/** The first item of the setting {@code proxy.servers}, which holds at most 1 item. */
	private Optional<RequestProxy> globalProxy() {
		List<Map<String, Object>> items = settings.items(ProxyConfig.KEY);
		if (items.isEmpty()) {
			return Optional.empty();
		}
		Map<String, Object> item = items.getFirst();
		SecretReference password = (SecretReference) item.get(ProxyConfig.PASSWORD);
		List<String> noProxyHosts = item.get(ProxySettingRule.NO_PROXY_HOSTS) instanceof List<?> hosts
				? hosts.stream().map(String.class::cast).toList() : List.of();
		return Optional.of(proxyOf((String) item.get(ProxySettingRule.URL), (String) item.get(ProxyConfig.USERNAME),
				password == null ? null : () -> secrets.read(password), noProxyHosts));
	}

	/**
	 * The proxy with its proxy password. The password is read only with a proxy username, and its bytes are zeroed when
	 * the proxy is not made.
	 */
	private static RequestProxy proxyOf(String url, String username, Supplier<byte[]> password,
			List<String> noProxyHosts) {
		ProxyAddress address = Optional.ofNullable(url)
			.flatMap(ProxyAddress::parse)
			.orElseThrow(() -> new IllegalStateException("A stored proxy has a proxy URL without the form of one."));
		byte[] bytes = username == null || password == null ? null : password.get();
		try {
			return new RequestProxy(address, username, bytes, noProxyHosts);
		}
		catch (RuntimeException notMade) {
			if (bytes != null) {
				Arrays.fill(bytes, (byte) 0);
			}
			throw notMade;
		}
	}

}
