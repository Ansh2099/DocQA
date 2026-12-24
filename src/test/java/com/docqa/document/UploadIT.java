package com.docqa.document;

import static org.assertj.core.api.Assertions.assertThat;

import com.docqa.IntegrationTest;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;

class UploadIT extends IntegrationTest {

	private static final byte[] HANDBOOK = bytes("New employees get 20 vacation days per year.");

	@Test
	void newFileReturnsUploadedImmediately() {
		HttpResult result = upload("handbook.txt", HANDBOOK);

		assertThat(result.status()).isEqualTo(202);
		assertThat(result.field("status")).isEqualTo("Uploaded");
		assertThat(result.json().get("attemptCount").asInt()).isZero();
		assertThat(result.field("filename")).isEqualTo("handbook.txt");
		assertThat(result.field("fileType")).isEqualTo("TEXT");
		assertThat(result.json().get("sizeBytes").asLong()).isEqualTo(HANDBOOK.length);
		assertThat(result.headers().getLocation()).hasToString("/documents/" + result.field("id"));
		assertThat(documentCount()).isEqualTo(1);
	}

	@Test
	void sameFileTwiceReturnsTheSameDocument() {
		HttpResult first = upload("handbook.txt", HANDBOOK);
		HttpResult second = upload("handbook.txt", HANDBOOK);

		assertThat(second.status()).isEqualTo(200);
		assertThat(second.field("id")).isEqualTo(first.field("id"));
		assertThat(documentCount()).isEqualTo(1);
	}

	@Test
	void renamedCopyIsADuplicateAndKeepsTheOriginalName() {
		HttpResult first = upload("handbook.txt", HANDBOOK);
		HttpResult renamed = upload("copy of handbook.txt", HANDBOOK);

		assertThat(renamed.status()).isEqualTo(200);
		assertThat(renamed.field("id")).isEqualTo(first.field("id"));
		assertThat(renamed.field("filename")).isEqualTo("handbook.txt");
		assertThat(documentCount()).isEqualTo(1);
	}

	@Test
	void editedFileIsANewDocument() {
		HttpResult first = upload("handbook.txt", HANDBOOK);
		HttpResult edited = upload("handbook.txt", bytes("New employees get 25 vacation days per year."));

		assertThat(edited.status()).isEqualTo(202);
		assertThat(edited.field("id")).isNotEqualTo(first.field("id"));
		assertThat(documentCount()).isEqualTo(2);
	}

	@Test
	void concurrentIdenticalUploadsCreateOneDocument() throws Exception {
		int callers = 16;
		byte[] content = bytes("Uploaded by sixteen callers at the same moment.");
		CountDownLatch start = new CountDownLatch(1);
		List<Future<HttpResult>> futures = new ArrayList<>();

		try (ExecutorService pool = Executors.newFixedThreadPool(callers)) {
			for (int i = 0; i < callers; i++) {
				String filename = "same-" + i + ".txt";
				futures.add(pool.submit(() -> {
					start.await();
					return upload(filename, content);
				}));
			}
			start.countDown();

			List<HttpResult> results = new ArrayList<>();
			for (Future<HttpResult> future : futures) {
				results.add(future.get());
			}

			assertThat(results).extracting(r -> r.field("id")).containsOnly(results.getFirst().field("id"));
			assertThat(results).filteredOn(r -> r.status() == 202).hasSize(1);
			assertThat(results).filteredOn(r -> r.status() == 200).hasSize(callers - 1);
		}
		assertThat(documentCount()).isEqualTo(1);
	}

	@Test
	void markdownAndPdfAreAccepted() {
		assertThat(upload("notes.MD", bytes("# Notes")).field("fileType")).isEqualTo("MARKDOWN");
		assertThat(upload("report.pdf", "%PDF-1.7\n%fake body".getBytes(StandardCharsets.US_ASCII)).field("fileType"))
				.isEqualTo("PDF");
	}

	@Test
	void emptyFileIsAcceptedSoThePipelineCanMarkItDead() {
		HttpResult result = upload("empty.txt", new byte[0]);

		assertThat(result.status()).isEqualTo(202);
		assertThat(result.json().get("sizeBytes").asLong()).isZero();
	}

	@Test
	void unsupportedExtensionIsRejected() {
		HttpResult result = upload("letter.docx", HANDBOOK);

		assertThat(result.status()).isEqualTo(415);
		assertThat(result.body()).isEqualTo("{\"error\":\"Unsupported file type.\"}");
		assertThat(documentCount()).isZero();
	}

	@Test
	void pdfExtensionWithoutPdfContentIsRejected() {
		HttpResult result = upload("fake.pdf", HANDBOOK);

		assertThat(result.status()).isEqualTo(415);
		assertThat(result.field("error")).isEqualTo("Unsupported file type.");
	}

	@Test
	void fileOverTenMegabytesIsRejected() {
		HttpResult result = upload("big.txt", new byte[10 * 1024 * 1024 + 1]);

		assertThat(result.status()).isEqualTo(413);
		assertThat(result.field("error")).isEqualTo("File too large.");
		assertThat(documentCount()).isZero();
	}

	@Test
	void fileOfExactlyTenMegabytesIsAccepted() {
		assertThat(upload("limit.txt", new byte[10 * 1024 * 1024]).status()).isEqualTo(202);
	}

	@Test
	void requestWithoutFilePartIsRejected() {
		HttpResult result = send(HttpMethod.POST, "/documents", API_KEY);

		assertThat(result.status()).isEqualTo(400);
		assertThat(result.field("error")).isEqualTo("File is required.");
	}

	@Test
	void getReturnsTheDocument() {
		String id = upload("handbook.txt", HANDBOOK).field("id");

		HttpResult result = send(HttpMethod.GET, "/documents/" + id, API_KEY);

		assertThat(result.status()).isEqualTo(200);
		assertThat(result.field("id")).isEqualTo(id);
		assertThat(result.field("status")).isEqualTo("Uploaded");
		assertThat(result.json().get("lastError").isNull()).isTrue();
		assertThat(result.json().has("contentHash")).isFalse();
	}

	@Test
	void unknownDocumentIsNotFound() {
		HttpResult result = send(HttpMethod.GET, "/documents/6f1c2a4e-0000-4000-8000-000000000000", API_KEY);

		assertThat(result.status()).isEqualTo(404);
		assertThat(result.body()).isEqualTo("{\"error\":\"Document not found.\"}");
	}

	@Test
	void malformedDocumentIdIsNotFound() {
		assertThat(send(HttpMethod.GET, "/documents/not-a-uuid", API_KEY).status()).isEqualTo(404);
	}

	@Test
	void unknownPathKeepsTheErrorShape() {
		HttpResult result = send(HttpMethod.GET, "/nothing-here", API_KEY);

		assertThat(result.status()).isEqualTo(404);
		assertThat(result.field("error")).isEqualTo("Not Found.");
	}
}
