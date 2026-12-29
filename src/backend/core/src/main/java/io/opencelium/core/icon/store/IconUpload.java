package io.opencelium.core.icon.store;

import java.io.InputStream;

record IconUpload(String mediaType, long contentLength, InputStream body) {

}
