package io.opencelium.core.variables.store;

import java.util.List;

import io.opencelium.common.secret.SecretReference;

/**
 * A global variable that a run can use, as the run needs it. It holds no value of the secret storage, only the secret
 * reference.
 *
 * @param name      the name
 * @param value     the value, a JSON value; {@code null} for a JSON {@code null} and for a secret global variable
 * @param secret    the secret reference of the value of a secret global variable; {@code null} for one that is not secret
 * @param addresses the addresses that a request can send the secret to, each as {@code scheme://host:port}; empty for a
 *                  global variable that is not secret
 */
public record GlobalVariableForRun(String name, Object value, SecretReference secret, List<String> addresses) {

}
