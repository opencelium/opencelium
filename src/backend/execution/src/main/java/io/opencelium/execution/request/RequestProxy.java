package io.opencelium.execution.request;

import java.util.List;

/**
 * The HTTP proxy of 1 request. The request goes through the proxy unless its host is a no-proxy host. With a proxy
 * username, the proxy gets the proxy username and the proxy password with the basic authentication of HTTP; the
 * external system never gets them. The request client zeroes the bytes of the proxy password after the send.
 *
 * @param address      the address of the proxy
 * @param username     the proxy username; {@code null} for a proxy without proxy authentication
 * @param password     the proxy password as UTF-8 bytes; {@code null} without a proxy username
 * @param noProxyHosts the hosts that the request reaches without the proxy, in the form of
 *                     {@link ProxyAddress#isNoProxyHost(String)}
 */
public record RequestProxy(ProxyAddress address, String username, byte[] password, List<String> noProxyHosts) {

}
