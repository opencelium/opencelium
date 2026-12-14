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

/**
 * Gives the invoker files of a multipart request to the invoker service. An upload is XML files or 1 ZIP file. A part
 * is a ZIP file when its file name ends with {@code .zip}, not case-sensitive: the media type and the content of the
 * part do not decide. Each other part with a file name is 1 invoker file, whatever the name of the part, and the files
 * are in the order of the request: the parts of the servlet container keep it, and the file map of Spring groups the
 * files by the name of their part. The invoker files of a ZIP file are its entries, in their order, with the path of the
 * entry as the file name ({@link ZipInvokerFiles}). A part is read into memory and never written to a disk by this
 * class.
 * <p>
 * The reader holds the limits of an upload and examines each of them before it returns, so that the invoker service
 * keeps nothing of an upload that breaks a limit. A request that is not multipart, a part that is not a file, no file,
 * more than {@value InvokerConfig#MAX_UPLOAD_FILES} files, XML files with a ZIP file, 2 ZIP files, a ZIP file that is
 * unreadable and a ZIP file that unpacks to too many bytes each refuse the upload. The servlet container refuses a
 * request above its size limit, a request with more parts than its part limit, and text parts above its form limit,
 * and the reader changes each of these 3 failures into its own refusal. The reader examines no rule of the invoker
 * format.
 */
@Component
public final class UploadReader {

	/**
	 * @param request a request of an upload
	 * @return the invoker files of the request, in the order of the request; never empty. The files of a ZIP file come
	 *         1 at a time while the caller reads them, so the caller reads the result once and keeps no file.
	 * @throws UploadRefusedException when the request breaks a limit of an upload or is not a multipart request
	 * @throws ServletException       when the container fails in a way that is no limit of an upload
	 * @throws IOException            when the container cannot read a part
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

	/**
	 * The container reads the parts at this call. It reports a limit of its multipart parser as an
	 * {@link IllegalStateException} with the failure of the parser as the cause. It reports text parts above its form
	 * limit as a plain {@link IllegalStateException} without a cause; a text part is no invoker file.
	 */
	private static Collection<Part> partsOf(HttpServletRequest request) throws IOException, ServletException {
		try {
			return request.getParts();
		}
		catch (IllegalStateException failure) {
			for (Throwable cause = failure.getCause(); cause != null; cause = cause.getCause()) {
				if (cause instanceof FileCountLimitExceededException) {
					throw new UploadRefusedException(InvokerError.INVOKER_FILE_COUNT);
				}
				if (cause instanceof SizeException) {
					throw new UploadRefusedException(InvokerError.UPLOAD_TOO_LARGE);
				}
			}
			if (failure.getClass() == IllegalStateException.class && failure.getCause() == null) {
				throw new UploadRefusedException(InvokerError.UPLOAD_FILE_MIX);
			}
			throw failure;
		}
	}

}
