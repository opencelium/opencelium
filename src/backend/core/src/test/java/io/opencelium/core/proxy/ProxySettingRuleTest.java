package io.opencelium.core.proxy;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The rule of the global proxy for the items of a change of {@code proxy.servers}, as the settings service gives
 * them to the rule: the form of the proxy URL and of each no-proxy host. A proxy URL has only the scheme {@code http},
 * a host name or an IP address, and a port, which it can leave out for the port 80: no other scheme, no username or
 * password in the URL, no path, no query and no fragment. A no-proxy host is a host name, an IP address, or {@code *.}
 * and a host name. A change without an item removes the global proxy.
 * <p>
 * The bounds of the setting and of its fields, for example the 255 characters of a proxy URL, the 100 no-proxy hosts,
 * the 1 item and the proxy password only with a proxy username, are examined before the rule, and their tests send
 * a change through the settings API.
 */
class ProxySettingRuleTest {

	private static final String URL = "http://proxy.acme.com:3128";

	private final ProxySettingRule rule = new ProxySettingRule();

	@Test
	void problemOfAcceptsTheChangeWhenItHasNoGlobalProxy() {
		assertThat(rule.problemOf(List.of(), null)).isEmpty();
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { URL, "http://proxy.acme.com", "http://proxy:3128", "http://10.20.30.40:8080",
			"http://proxy.acme.com:1", "http://proxy.acme.com:65535" })
	void problemOfAcceptsTheProxyUrlWhenItHasTheSchemeHttpAHostAndAPortOrNoPort(String url) {
		assertThat(rule.problemOf(List.of(proxy(url)), null)).isEmpty();
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "https://proxy.acme.com:3128", "socks5://proxy.acme.com:1080", "ftp://proxy.acme.com:21",
			"proxy.acme.com:3128", "//proxy.acme.com:3128" })
	void problemOfRefusesTheProxyUrlWhenItsSchemeIsNotHttp(String url) {
		assertThat(rule.problemOf(List.of(proxy(url)), null)).isPresent();
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "http://:3128", "http://", "http://proxy_acme.com:3128", "http://proxy acme.com:3128",
			"http://-proxy.acme.com:3128", "http://999.20.30.40:3128" })
	void problemOfRefusesTheProxyUrlWhenItHasNoHostNameAndNoIpAddress(String url) {
		assertThat(rule.problemOf(List.of(proxy(url)), null)).isPresent();
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "http://proxy.acme.com:0", "http://proxy.acme.com:65536", "http://proxy.acme.com:port" })
	void problemOfRefusesTheProxyUrlWhenItsPortIsNotAPort(String url) {
		assertThat(rule.problemOf(List.of(proxy(url)), null)).isPresent();
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "http://oc-proxy@proxy.acme.com:3128", "http://proxy.acme.com:3128/proxy",
			"http://proxy.acme.com:3128?mode=fast", "http://proxy.acme.com:3128#top" })
	void problemOfRefusesTheProxyUrlWhenItHasMoreThanTheSchemeTheHostAndThePort(String url) {
		assertThat(rule.problemOf(List.of(proxy(url)), null)).isPresent();
	}

	@Test
	void problemOfAcceptsTheNoProxyHostsWhenEachIsAHostNameAnIpAddressOrAStarDotAndAHostName() {
		List<String> hosts = List.of("localhost", "api.acme.com", "10.0.0.7", "*.acme.com", "*.internal");

		assertThat(rule.problemOf(List.of(proxy(URL, hosts)), null)).isEmpty();
	}

	@Test
	void problemOfAcceptsTheGlobalProxyWhenItHasNoNoProxyHosts() {
		assertThat(rule.problemOf(List.of(proxy(URL, List.of())), null)).isEmpty();
		assertThat(rule.problemOf(List.of(proxy(URL)), null)).isEmpty();
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "*", "*.", "*acme.com", "acme.*", "api.*.acme.com", "**.acme.com", ".acme.com",
			"http://acme.com", "acme.com:443", "acme.com/api", "acme_com", "acme com", "999.0.0.7" })
	void problemOfRefusesTheNoProxyHostsWhenOneIsNotAHostNameAnIpAddressOrAStarDotAndAHostName(String host) {
		assertThat(rule.problemOf(List.of(proxy(URL, List.of("localhost", host, "*.acme.com"))), null)).isPresent();
	}

	/** The global proxy of a change with the proxy URL, without no-proxy hosts, a proxy username and a password. */
	private static Map<String, Object> proxy(String url) {
		Map<String, Object> proxy = new LinkedHashMap<>();
		proxy.put("id", "main");
		proxy.put("url", url);
		return proxy;
	}

	/** The global proxy of a change with the proxy URL and the no-proxy hosts. */
	private static Map<String, Object> proxy(String url, List<String> noProxyHosts) {
		Map<String, Object> proxy = proxy(url);
		proxy.put("no-proxy-hosts", noProxyHosts);
		return proxy;
	}

}
