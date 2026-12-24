package com.docqa.document;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.docqa.error.DocumentNotFoundException;
import com.docqa.error.UnsupportedFileTypeException;
import com.docqa.mapper.DocumentMapper;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockMultipartFile;

@ExtendWith(MockitoExtension.class)
class DocumentServiceTest {

	private static final byte[] CONTENT = "vacation policy".getBytes(StandardCharsets.UTF_8);

	@Mock
	private DocumentRepository repository;

	@Spy
	private FileTypeDetector fileTypeDetector = new FileTypeDetector();

	@Spy
	private DocumentMapper mapper = new DocumentMapper();

	@InjectMocks
	private DocumentService service;

	@Test
	void newContentIsInsertedAndReportedAsCreated() {
		UUID id = UUID.randomUUID();
		when(repository.insertIfAbsent(any())).thenReturn(Optional.of(id));
		when(repository.findById(id)).thenReturn(Optional.of(row(id, "handbook.txt")));

		UploadResult result = service.upload(new MockMultipartFile("file", "handbook.txt", "text/plain", CONTENT));

		assertThat(result.created()).isTrue();
		assertThat(result.document().id()).isEqualTo(id);
		verify(repository, never()).findByHash(any());
	}

	@Test
	void insertCarriesHashTypeSizeAndBaseFilename() {
		UUID id = UUID.randomUUID();
		when(repository.insertIfAbsent(any())).thenReturn(Optional.of(id));
		when(repository.findById(id)).thenReturn(Optional.of(row(id, "handbook.txt")));

		service.upload(new MockMultipartFile("file", "C:\\Users\\me\\handbook.txt", "text/plain", CONTENT));

		ArgumentCaptor<NewDocument> inserted = ArgumentCaptor.forClass(NewDocument.class);
		verify(repository).insertIfAbsent(inserted.capture());
		assertThat(inserted.getValue().filename()).isEqualTo("handbook.txt");
		assertThat(inserted.getValue().fileType()).isEqualTo(FileType.TEXT);
		assertThat(inserted.getValue().sizeBytes()).isEqualTo(CONTENT.length);
		assertThat(inserted.getValue().contentHash()).isEqualTo(ContentHasher.sha256Hex(CONTENT));
		assertThat(inserted.getValue().content()).isEqualTo(CONTENT);
	}

	@Test
	void existingContentReturnsTheExistingDocument() {
		UUID existingId = UUID.randomUUID();
		when(repository.insertIfAbsent(any())).thenReturn(Optional.empty());
		when(repository.findByHash(ContentHasher.sha256Hex(CONTENT))).thenReturn(Optional.of(row(existingId, "original.txt")));

		UploadResult result = service.upload(new MockMultipartFile("file", "renamed.txt", "text/plain", CONTENT));

		assertThat(result.created()).isFalse();
		assertThat(result.document().id()).isEqualTo(existingId);
		assertThat(result.document().filename()).isEqualTo("original.txt");
	}

	@Test
	void unsupportedTypeIsRejectedBeforeAnyDatabaseCall() {
		assertThatThrownBy(() -> service.upload(new MockMultipartFile("file", "letter.docx", null, CONTENT)))
				.isInstanceOf(UnsupportedFileTypeException.class);
		verifyNoInteractions(repository);
	}

	@Test
	void getReturnsTheDocument() {
		UUID id = UUID.randomUUID();
		when(repository.findById(id)).thenReturn(Optional.of(row(id, "handbook.txt")));

		assertThat(service.get(id.toString()).id()).isEqualTo(id);
	}

	@Test
	void getUnknownIdIsNotFound() {
		UUID id = UUID.randomUUID();
		when(repository.findById(id)).thenReturn(Optional.empty());

		assertThatThrownBy(() -> service.get(id.toString())).isInstanceOf(DocumentNotFoundException.class);
	}

	@Test
	void getMalformedIdIsNotFoundWithoutQuerying() {
		assertThatThrownBy(() -> service.get("not-a-uuid")).isInstanceOf(DocumentNotFoundException.class);
		verifyNoInteractions(repository);
	}

	private static DocumentRow row(UUID id, String filename) {
		Instant now = Instant.parse("2026-12-20T10:00:00Z");
		return new DocumentRow(id, filename, FileType.TEXT, CONTENT.length, DocumentStatus.UPLOADED, 0, null, null, 0, now, now);
	}
}
