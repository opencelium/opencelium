package io.opencelium.core.proxy;

import org.springframework.modulith.NamedInterface;

import io.opencelium.common.secret.SecretReference;
import io.opencelium.common.transport.ProxyData;

/**
 * A proxy for the job message of a run. The 2 parts come from 1 read, so a proxy never gets the proxy password of another
 * proxy. The name {@code proxy::runs} opens only this record, so the feature that starts the runs cannot ask for a proxy
 * password as text.
 *
 * @param proxy    the proxy without its proxy password
 * @param password the secret reference of the proxy password; {@code null} for none
 */
@NamedInterface(name = "runs", propagate = false)
public record ProxyForRun(ProxyData proxy, SecretReference password) {

}
