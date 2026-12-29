package io.opencelium.execution.request;

import java.net.Socket;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;

import javax.net.ssl.SSLEngine;
import javax.net.ssl.X509ExtendedTrustManager;

/**
 * Extends this class, because the JDK wraps a plain {@code X509TrustManager} in a class with checks of its own, for
 * example of the host name.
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
