package com.docqa.document;

import com.docqa.dto.DocumentResponse;
import java.net.URI;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/documents")
public class DocumentController {

	private final DocumentService documentService;

	public DocumentController(DocumentService documentService) {
		this.documentService = documentService;
	}

	@PostMapping
	public ResponseEntity<DocumentResponse> upload(@RequestPart("file") MultipartFile file) {
		UploadResult result = documentService.upload(file);
		if (result.created()) {
			return ResponseEntity.accepted()
					.location(URI.create("/documents/" + result.document().id()))
					.body(result.document());
		}
		return ResponseEntity.ok(result.document());
	}

	@GetMapping("/{id}")
	public DocumentResponse get(@PathVariable String id) {
		return documentService.get(id);
	}
}
