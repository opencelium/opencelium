package io.opencelium.buildrules;

import org.springframework.data.mongodb.core.mapping.Document;

/// Breaks the rule for the secret fields: a document keeps a signature key as text.
@Document("samples")
record SignatureKeyTextDocument(String id, String signatureKey) {

}
