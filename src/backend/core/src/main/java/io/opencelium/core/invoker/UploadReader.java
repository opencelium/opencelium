package io.opencelium.core.invoker;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.Part;
import org.springframework.stereotype.Component;

/**
 * Gives the invoker files of a multipart request to the invoker service. Each part with a file name is 1 invoker file,
 * whatever the name of the part. The files are in the order of the request: the parts of the servlet container keep it,
 * and the file map of Spring groups the files by the name of their part. A file is read into memory and never written
 * to a disk by this class. The reader examines no rule of the invoker format.
 */
@Component
final class UploadReader {

	/**
	 * @param request a multipart request
	 * @return the invoker files of the request, in the order of the request
	 * @throws ServletException when the container cannot read the parts, for example when the request is not multipart
	 * @throws IOException      when the container cannot read a part
	 */
	List<InvokerFile> read(HttpServletRequest request) throws IOException, ServletException {
		List<InvokerFile> files = new ArrayList<>();
		for (Part part : request.getParts()) {
			String fileName = part.getSubmittedFileName();
			if (fileName != null) {
				try (InputStream content = part.getInputStream()) {
					files.add(new InvokerFile(fileName, content.readAllBytes()));
				}
			}
		}
		return files;
	}

}
