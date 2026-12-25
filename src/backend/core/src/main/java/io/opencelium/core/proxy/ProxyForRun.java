package io.opencelium.core.proxy;

import io.opencelium.common.secret.SecretReference;
import io.opencelium.common.transport.ProxyData;

/**
 * A proxy for the job message of a run. The 2 parts come from 1 read, so a proxy never gets the proxy password of another
 * proxy.
 *
 * @param proxy    the proxy without its proxy password
 * @param password the secret reference of the proxy password; {@code null} for none
 */
public record ProxyForRun(ProxyData proxy, SecretReference password) {

}
