package io.opencelium.core.proxy;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

import org.springframework.stereotype.Service;

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.common.secret.SecretReference;
import io.opencelium.common.transport.ProxyData;
import io.opencelium.core.settings.SettingReader;
import io.opencelium.execution.request.ProxyAddress;
import io.opencelium.execution.request.RequestProxy;

/** Keeps nothing, so that a change of the global proxy applies to the next connector test and to the next run. */
@Service
public final class EffectiveProxyService {

	private final SettingReader settings;

	private final SecretProvider secrets;

	EffectiveProxyService(SettingReader settings, SecretProvider secrets) {
		this.settings = settings;
		this.secrets = secrets;
	}

	/**
	 * The request client zeroes the bytes of the proxy password. A caller that does not send the request must zero them
	 * itself.
	 */
	public Optional<RequestProxy> effectiveProxyOf(ProxyMode mode, String ownUrl, String ownUsername,
			Supplier<byte[]> ownPassword) {
		return switch (mode) {
			case NONE -> Optional.empty();
			case OWN -> Optional.of(proxyOf(ownUrl, ownUsername, ownPassword, List.of()));
			case INHERIT -> globalProxy();
		};
	}

	public Optional<ProxyForRun> readGlobalProxy() {
		return settings.items(ProxyConfig.KEY)
			.stream()
			.findFirst()
			.map(item -> proxyForRun((String) item.get(ProxySettingRule.URL), (String) item.get(ProxyConfig.USERNAME),
					(SecretReference) item.get(ProxyConfig.PASSWORD), noProxyHostsOf(item)));
	}

	/**
	 * The caller gives the global proxy: a read here could give 2 connectors of 1 run different proxies. The result
	 * goes into the job message, so it must never hold the proxy password as text.
	 */
	public Optional<ProxyForRun> effectiveProxyForRun(ProxyMode mode, String ownUrl, String ownUsername,
			SecretReference ownPassword, Supplier<Optional<ProxyForRun>> global) {
		return switch (mode) {
			case NONE -> Optional.empty();
			case OWN -> Optional.of(proxyForRun(ownUrl, ownUsername, ownPassword, List.of()));
			case INHERIT -> global.get();
		};
	}

	private Optional<RequestProxy> globalProxy() {
		List<Map<String, Object>> items = settings.items(ProxyConfig.KEY);
		if (items.isEmpty()) {
			return Optional.empty();
		}
		Map<String, Object> item = items.getFirst();
		SecretReference password = (SecretReference) item.get(ProxyConfig.PASSWORD);
		return Optional.of(proxyOf((String) item.get(ProxySettingRule.URL), (String) item.get(ProxyConfig.USERNAME),
				password == null ? null : () -> secrets.read(password), noProxyHostsOf(item)));
	}

	private static ProxyForRun proxyForRun(String url, String username, SecretReference password,
			List<String> noProxyHosts) {
		return new ProxyForRun(new ProxyData(url, username, null, noProxyHosts), username == null ? null : password);
	}

	private static List<String> noProxyHostsOf(Map<String, Object> item) {
		return item.get(ProxySettingRule.NO_PROXY_HOSTS) instanceof List<?> hosts
				? hosts.stream().map(String.class::cast).toList() : List.of();
	}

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
