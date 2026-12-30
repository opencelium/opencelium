package io.opencelium.execution.testsupport.fake;

import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

import io.opencelium.execution.node.NodeSecrets;
import io.opencelium.execution.request.RequestProxy;

/** The secrets of the executions of a node, with the number of the reads. */
public final class FakeNodeSecrets implements NodeSecrets {

	private Map<String, String> protectedValues;

	private final Supplier<Optional<RequestProxy>> proxy;

	private int protectedReads;

	private int proxyReads;

	/**
	 * @param protectedValues the text of each protected item of the connector that has a value, by item name
	 * @param proxy           gives the proxy of 1 request, a new object for each call
	 */
	public FakeNodeSecrets(Map<String, String> protectedValues, Supplier<Optional<RequestProxy>> proxy) {
		this.protectedValues = Map.copyOf(protectedValues);
		this.proxy = proxy;
	}

	/** The connector has no protected value, and no request has a proxy. */
	public static FakeNodeSecrets none() {
		return withProxy(Optional::empty);
	}

	/** The connector has no protected value. */
	public static FakeNodeSecrets withProxy(Supplier<Optional<RequestProxy>> proxy) {
		return new FakeNodeSecrets(Map.of(), proxy);
	}

	/** The connector has 1 protected value, and no request has a proxy. */
	public static FakeNodeSecrets withProtectedValue(String item, String value) {
		return new FakeNodeSecrets(Map.of(item, value), Optional::empty);
	}

	/** The later reads give this value, so a test sees if a request has a value of an earlier read. */
	public void changeTo(String item, String value) {
		protectedValues = Map.of(item, value);
	}

	@Override
	public Map<String, String> protectedValues() {
		protectedReads++;
		return protectedValues;
	}

	@Override
	public Optional<RequestProxy> proxy() {
		proxyReads++;
		return proxy.get();
	}

	/** @return the number of the reads of the protected values */
	public int protectedReads() {
		return protectedReads;
	}

	/** @return the number of the reads of the proxy */
	public int proxyReads() {
		return proxyReads;
	}

}
