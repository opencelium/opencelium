package io.opencelium.execution.secrets;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.cert.Certificate;
import java.security.cert.CertificateException;
import java.security.cert.CertificateFactory;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;

import org.jspecify.annotations.Nullable;

import static java.nio.charset.StandardCharsets.US_ASCII;

public final class TlsContext {

	/// Nothing but certificates: a private key in the text would be stored and shown as plaintext.
	private static final Pattern PEM_CERTIFICATE = Pattern
		.compile("\\s*(-----BEGIN CERTIFICATE-----[A-Za-z0-9+/=\\s]+-----END CERTIFICATE-----)\\s*");

	private TlsContext() {
	}

	/// The PEM text has 1 or more CA certificates, and the context trusts no other CA. Without a text, it trusts the CA
	/// certificates of Java. It does not examine the host name: each connection must turn that check on.
	public static SSLContext of(@Nullable String caCertificates) {
		try {
			TrustManagerFactory trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
			trust.init(caCertificates == null ? null : trustStoreOf(caCertificates));
			SSLContext context = SSLContext.getInstance("TLS");
			context.init(null, trust.getTrustManagers(), null);
			return context;
		}
		catch (GeneralSecurityException | IOException ex) {
			throw new IllegalStateException("Java cannot make a TLS context.", ex);
		}
	}

	/// Gives no certificate when the text has a damaged one, or anything else than certificates.
	public static List<Certificate> certificatesOf(String pem) {
		List<Certificate> certificates = new ArrayList<>();
		Matcher next = PEM_CERTIFICATE.matcher(pem);
		int end = 0;
		try {
			CertificateFactory factory = CertificateFactory.getInstance("X.509");
			while (next.region(end, pem.length()).lookingAt()) {
				certificates.add(factory.generateCertificate(new ByteArrayInputStream(next.group(1).getBytes(US_ASCII))));
				end = next.end();
			}
		}
		catch (CertificateException ex) {
			return List.of();
		}
		return end == pem.length() ? certificates : List.of();
	}

	private static KeyStore trustStoreOf(String caCertificates) throws GeneralSecurityException, IOException {
		KeyStore store = KeyStore.getInstance(KeyStore.getDefaultType());
		store.load(null, null);
		for (Certificate certificate : certificatesOf(caCertificates)) {
			store.setCertificateEntry("ca-" + store.size(), certificate);
		}
		return store;
	}

}
