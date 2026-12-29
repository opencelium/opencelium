package io.opencelium.core.icon.store;

import java.io.InputStream;

/**
 * The body is not read yet: the service reads it only after it examined the access.
 *
 * @param mediaType     the header {@code Content-Type}, or {@code null} without the header
 * @param contentLength the header {@code Content-Length}, or a negative number without the header, for example for a
 *                      body in chunks
 */
record IconUpload(String mediaType, long contentLength, InputStream body) {

}
