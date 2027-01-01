package io.opencelium.execution.secrets;

import javax.net.ssl.SSLContext;

import org.jspecify.annotations.Nullable;

public final class TlsContext {

	private TlsContext() {
	}

	/// The PEM text has 1 or more CA certificates, and the context trusts no other CA. Without a text, it trusts the CA
	/// certificates of Java. It does not examine the host name: each connection must turn that check on.
	public static SSLContext of(@Nullable String caCertificates) {
		throw new UnsupportedOperationException();
	}

}
