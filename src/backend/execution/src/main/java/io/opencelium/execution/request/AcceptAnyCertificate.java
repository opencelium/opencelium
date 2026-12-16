package io.opencelium.execution.request;

import java.net.Socket;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;

import javax.net.ssl.SSLEngine;
import javax.net.ssl.X509ExtendedTrustManager;

/**
 * A trust manager that accepts the certificate chain of each server, and does not compare the certificate with the host
 * name. It belongs to the TLS context of 1 HTTP client that a request without the TLS certificate check makes, and it
 * is no default of the JVM, so no other client of the JVM is affected.
 * <p>
 * The class extends {@link X509ExtendedTrustManager}, because the JDK wraps a plain trust manager in a class that
 * compares the host name of the server with its certificate. It serves the client side of a connection only, so it
 * refuses each certificate of a client.
 */
final class AcceptAnyCertificate extends X509ExtendedTrustManager {

	private static final X509Certificate[] NO_ISSUERS = new X509Certificate[0];

	@Override
	public void checkServerTrusted(X509Certificate[] chain, String authType) {
	}

	@Override
	public void checkServerTrusted(X509Certificate[] chain, String authType, Socket socket) {
	}

	@Override
	public void checkServerTrusted(X509Certificate[] chain, String authType, SSLEngine engine) {
	}

	@Override
	public void checkClientTrusted(X509Certificate[] chain, String authType) throws CertificateException {
		throw noClientCertificate();
	}

	@Override
	public void checkClientTrusted(X509Certificate[] chain, String authType, Socket socket)
			throws CertificateException {
		throw noClientCertificate();
	}

	@Override
	public void checkClientTrusted(X509Certificate[] chain, String authType, SSLEngine engine)
			throws CertificateException {
		throw noClientCertificate();
	}

	@Override
	public X509Certificate[] getAcceptedIssuers() {
		return NO_ISSUERS.clone();
	}

	private static CertificateException noClientCertificate() {
		return new CertificateException("This trust manager checks the certificate of a server only.");
	}

}
