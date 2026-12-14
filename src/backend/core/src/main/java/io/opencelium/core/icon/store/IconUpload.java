package io.opencelium.core.icon.store;

import java.io.InputStream;

/**
 * The body of a request that sets an icon, as the service gets it before it reads 1 byte: the service reads the body
 * only after it examined the access.
 *
 * @param mediaType     the value of the header {@code Content-Type}, or {@code null} without the header
 * @param contentLength the value of the header {@code Content-Length}, or a negative number without the header, for
 *                      example for a body in chunks
 * @param body          the stream of the body
 */
record IconUpload(String mediaType, long contentLength, InputStream body) {

}
