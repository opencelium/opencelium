package io.opencelium.core.auth.session;

import java.io.BufferedReader;
import java.io.UnsupportedEncodingException;

import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;

/**
 * A request whose body a filter read already: the stream or the reader of the request gives the bytes that the filter
 * read, from the start.
 */
final class ReadBodyRequest extends HttpServletRequestWrapper {

	/**
	 * @param request the request whose stream the filter read
	 * @param body    the array with the bytes of the body at its start
	 * @param length  the number of bytes of the body in the array
	 */
	ReadBodyRequest(HttpServletRequest request, byte[] body, int length) {
		super(request);
	}

	@Override
	public ServletInputStream getInputStream() {
		throw new UnsupportedOperationException("not implemented yet");
	}

	@Override
	public BufferedReader getReader() throws UnsupportedEncodingException {
		throw new UnsupportedOperationException("not implemented yet");
	}

}
