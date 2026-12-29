package io.opencelium.core.proxy;

import org.springframework.modulith.NamedInterface;

import io.opencelium.common.secret.SecretReference;
import io.opencelium.common.transport.ProxyData;

/**
 * The name {@code proxy::runs} opens only this record, so that the feature that starts the runs cannot ask for a proxy
 * password as text. The 2 parts must come from 1 read, else a proxy gets the password of another one.
 */
@NamedInterface(name = "runs", propagate = false)
public record ProxyForRun(ProxyData proxy, SecretReference password) {

}
