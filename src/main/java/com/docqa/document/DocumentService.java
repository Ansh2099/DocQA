package com.docqa.document;

import com.docqa.dto.DocumentResponse;
import com.docqa.error.DocumentNotFoundException;
import com.docqa.mapper.DocumentMapper;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

@Service
public class DocumentService {

	private final DocumentRepository repository;
	private final FileTypeDetector fileTypeDetector;
	private final DocumentMapper mapper;

	public DocumentService(DocumentRepository repository, FileTypeDetector fileTypeDetector, DocumentMapper mapper) {
		this.repository = repository;
		this.fileTypeDetector = fileTypeDetector;
		this.mapper = mapper;
	}

	public UploadResult upload(MultipartFile file) {
		byte[] content = readBytes(file);
		String filename = baseName(file.getOriginalFilename());
		FileType fileType = fileTypeDetector.detect(filename, content);
		String hash = ContentHasher.sha256Hex(content);

		Optional<UUID> insertedId = repository.insertIfAbsent(
				new NewDocument(filename, fileType, content.length, hash, content));
		if (insertedId.isPresent()) {
			return new UploadResult(mapper.toResponse(repository.findById(insertedId.get()).orElseThrow()), true);
		}
		return new UploadResult(mapper.toResponse(repository.findByHash(hash).orElseThrow()), false);
	}

	public DocumentResponse get(String id) {
		return repository.findById(parseId(id))
				.map(mapper::toResponse)
				.orElseThrow(DocumentNotFoundException::new);
	}

	private static UUID parseId(String id) {
		try {
			return UUID.fromString(id);
		}
		catch (IllegalArgumentException e) {
			throw new DocumentNotFoundException();
		}
	}

	private static byte[] readBytes(MultipartFile file) {
		try {
			return file.getBytes();
		}
		catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	private static String baseName(String originalFilename) {
		if (originalFilename == null) {
			return "";
		}
		int lastSeparator = Math.max(originalFilename.lastIndexOf('/'), originalFilename.lastIndexOf('\\'));
		return originalFilename.substring(lastSeparator + 1);
	}
}
