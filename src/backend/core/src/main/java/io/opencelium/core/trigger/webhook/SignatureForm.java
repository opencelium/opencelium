package io.opencelium.core.trigger.webhook;

import org.jspecify.annotations.Nullable;

/// `prefix` is null when the other system sends the signature without a prefix.
record SignatureForm(String header, @Nullable String prefix, SignatureEncoding encoding) {

}
