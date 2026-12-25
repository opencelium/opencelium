/**
 * The HTTP proxy of the requests of the connectors: the global proxy of a tenant, which the tenant setting
 * {@code proxy.servers} holds, the rules of the proxy fields, and the effective proxy of a connector.
 * <p>
 * <b>API for other features:</b> {@link io.opencelium.core.proxy.ProxyMode}, the mode of the proxy of a connector,
 * and {@link io.opencelium.core.proxy.EffectiveProxyService}, which gives the proxy that the requests of a connector
 * go through from its mode and its own proxy. The form of a proxy URL and of a no-proxy host is the reader
 * {@code ProxyAddress} of the module {@code execution}, which the rules of this feature and of the connector use. A run
 * gets the same proxy as {@link io.opencelium.core.proxy.ProxyForRun}, with the secret reference of the proxy password.
 * The name {@code proxy::runs} opens only this record.
 * <p>
 * The annotation names each other feature that this one can use; the build fails on a use of any other.
 */
@ApplicationModule(allowedDependencies = "settings")
package io.opencelium.core.proxy;

import org.springframework.modulith.ApplicationModule;
