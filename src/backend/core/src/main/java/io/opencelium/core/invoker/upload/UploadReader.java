package io.opencelium.core.invoker.upload;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.Part;
import org.apache.tomcat.util.http.fileupload.impl.FileCountLimitExceededException;
import org.apache.tomcat.util.http.fileupload.impl.SizeException;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import io.opencelium.core.invoker.model.InvokerConfig;
import io.opencelium.core.invoker.shared.InvokerError;
import io.opencelium.core.invoker.shared.UploadRefusedException;

@Component
public final class UploadReader {

	/**
	 * The files of a ZIP file come 1 at a time: the caller must read the result 1 time and keep no file. Each limit of
	 * an upload is examined before the return, so that an upload above a limit keeps no invoker.
	 */
	public Iterable<InvokerFile> read(HttpServletRequest request) throws IOException, ServletException {
		if (!isMultipartForm(request)) {
			throw new UploadRefusedException(InvokerError.UPLOAD_NOT_MULTIPART);
		}
		Collection<Part> parts = partsOf(request);
		for (Part part : parts) {
			if (part.getSubmittedFileName() == null) {
				throw new UploadRefusedException(InvokerError.UPLOAD_FILE_MIX);
			}
		}
		if (parts.stream().anyMatch(part -> ZipInvokerFiles.isZipFileName(part.getSubmittedFileName()))) {
			if (parts.size() > 1) {
				throw new UploadRefusedException(InvokerError.UPLOAD_ZIP_MIX);
			}
			return new ZipInvokerFiles(contentOf(parts.iterator().next()));
		}
		if (parts.isEmpty() || parts.size() > InvokerConfig.MAX_UPLOAD_FILES) {
			throw new UploadRefusedException(InvokerError.INVOKER_FILE_COUNT);
		}
		List<InvokerFile> files = new ArrayList<>(parts.size());
		for (Part part : parts) {
			files.add(new InvokerFile(part.getSubmittedFileName(), contentOf(part)));
		}
		return files;
	}

	private static byte[] contentOf(Part part) throws IOException {
		try (InputStream content = part.getInputStream()) {
			return content.readAllBytes();
		}
	}

	private static boolean isMultipartForm(HttpServletRequest request) {
		return StringUtils.startsWithIgnoreCase(request.getContentType(), MediaType.MULTIPART_FORM_DATA_VALUE);
	}

	private static Collection<Part> partsOf(HttpServletRequest request) throws IOException, ServletException {
		try {
			// Not the file map of Spring: it groups the files by the name of their part, so the order of the request is
			// lost.
			return request.getParts();
		}
		catch (IllegalStateException failure) {
			// Tomcat gives the failure of its multipart parser as the cause.
			for (Throwable cause = failure.getCause(); cause != null; cause = cause.getCause()) {
				if (cause instanceof FileCountLimitExceededException) {
					throw new UploadRefusedException(InvokerError.INVOKER_FILE_COUNT);
				}
				if (cause instanceof SizeException) {
					throw new UploadRefusedException(InvokerError.UPLOAD_TOO_LARGE);
				}
			}
			// Tomcat gives no cause when the text parts are above its form limit, and a text part is no invoker file.
			if (failure.getClass() == IllegalStateException.class && failure.getCause() == null) {
				throw new UploadRefusedException(InvokerError.UPLOAD_FILE_MIX);
			}
			throw failure;
		}
	}

}
