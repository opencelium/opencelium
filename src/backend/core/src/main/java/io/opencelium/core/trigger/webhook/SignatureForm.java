package io.opencelium.core.trigger.webhook;

import java.util.List;
import java.util.Optional;

import org.jspecify.annotations.Nullable;

import io.opencelium.core.secrets.signature.CallSignatures;

/// `prefix` is null when the other system sends the signature without a prefix.
record SignatureForm(String header, @Nullable String prefix, SignatureEncoding encoding) {

	/// `values` are those of the header in 1 call. Empty when they cannot be a signature, also when the header occurs more
	/// than 1 time.
	Optional<byte[]> signatureIn(List<String> values) {
		String start = prefix == null ? "" : prefix;
		if (values.size() != 1 || !values.getFirst().startsWith(start)) {
			return Optional.empty();
		}
		return encoding.decode(values.getFirst().substring(start.length()))
			.filter(signature -> signature.length == CallSignatures.SIGNATURE_BYTES);
	}

}
