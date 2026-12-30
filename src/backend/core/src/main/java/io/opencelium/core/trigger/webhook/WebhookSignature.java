package io.opencelium.core.trigger.webhook;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;

@JsonInclude(JsonInclude.Include.ALWAYS)
@Schema(name = "WebhookSignature", description = "How the other system sends the signature of a call. The signature is the"
		+ " HMAC-SHA256 of the body of the call, calculated with the signature key.")
record WebhookSignature(
		@Schema(description = "The name of the header with the signature, for example X-Hub-Signature-256. The header "
				+ AccessKeyPlace.HEADER_NAME + " is not permitted.", requiredMode = Schema.RequiredMode.REQUIRED)
		String header,
		@Schema(description = "The text before the signature in the header, for example sha256=. It has "
				+ SignatureFields.PREFIX_MAX_LENGTH + " characters or less, and no half of a surrogate pair. Null when the"
				+ " header has only the signature.", types = { "string", "null" })
		@Nullable String prefix,
		@Schema(description = "The form of the signature. The letters of hex can be upper case or lower case.",
				allowableValues = { "hex", "base64" }, requiredMode = Schema.RequiredMode.REQUIRED) String encoding) {

	static @Nullable WebhookSignature of(@Nullable SignatureForm signature) {
		return signature == null ? null
				: new WebhookSignature(signature.header(), signature.prefix(), signature.encoding().text());
	}

}
