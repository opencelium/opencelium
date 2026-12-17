/**
 * The HTTP proxy of the requests of the connectors: the global proxy of a tenant, which the tenant setting
 * {@code proxy.servers} holds, and the rules of the proxy fields.
 * <p>
 * <b>API for other features:</b> {@link io.opencelium.core.proxy.ProxyMode}, the mode of the proxy of a connector,
 * and {@link io.opencelium.core.proxy.ProxyUrl}, the form of a proxy URL for the global proxy and the connector proxy.
 * <p>
 * The annotation names each other feature that this one can use; the build fails on a use of any other.
 */
@ApplicationModule(allowedDependencies = "settings")
package io.opencelium.core.proxy;

import org.springframework.modulith.ApplicationModule;
