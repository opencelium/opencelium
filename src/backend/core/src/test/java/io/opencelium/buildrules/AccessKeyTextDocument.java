package io.opencelium.buildrules;

import org.springframework.data.mongodb.core.mapping.Document;

/// Breaks the rule for the secret fields: a document keeps an access key as text.
@Document("samples")
record AccessKeyTextDocument(String id, String accessKey) {

}
