package com.docqa.ask;

import static org.assertj.core.api.Assertions.assertThat;

import com.docqa.pipeline.PipelineIntegrationTest;
import com.docqa.pipeline.parse.PdfFixtures;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class AskIT extends PipelineIntegrationTest {

	private static final String VACATION = "New employees get twenty vacation days per year.";
	private static final String PARKING = "The office parking garage opens at seven every morning.";
	private static final String VACATION_QUESTION = "Do new employees get vacation days per year?";
	private static final String NOT_FOUND = "I couldn't find this in your documents.";

	@Test
	void knownQuestionCitesTheMatchingChunk() {
		UUID id = readyDocument("handbook.md", repeat(VACATION) + "\n\n" + repeat(PARKING));
		assertThat(chunkCount(id)).isEqualTo(2);

		HttpResult result = ask(VACATION_QUESTION, null);

		assertThat(result.status()).isEqualTo(200);
		JsonNode citation = result.json().get("citations").get(0);
		assertThat(result.json().get("citations")).hasSize(1);
		assertThat(citation.get("source").asInt()).isEqualTo(1);
		assertThat(citation.get("documentId").asString()).isEqualTo(id.toString());
		assertThat(citation.get("filename").asString()).isEqualTo("handbook.md");
		assertThat(citation.get("chunkIndex").asInt()).isZero();
		assertThat(citation.get("pageStart").isNull()).isTrue();
		assertThat(citation.get("similarity").asDouble()).isGreaterThan(0.55);
		assertThat(citation.get("excerpt").asString()).startsWith(VACATION);
		assertThat(result.field("answer")).isEqualTo(repeat(VACATION) + " [1]");
		assertThat(result.json().get("notReadyDocumentIds")).isEmpty();
	}

	@Test
	void citationNamesThePdfPages() {
		UUID id = readyDocument("handbook.pdf", PdfFixtures.pdf(PARKING, VACATION));

		JsonNode citation = ask(VACATION_QUESTION, null).json().get("citations").get(0);

		assertThat(citation.get("documentId").asString()).isEqualTo(id.toString());
		assertThat(citation.get("pageStart").asInt()).isEqualTo(1);
		assertThat(citation.get("pageEnd").asInt()).isEqualTo(2);
		assertThat(chat.userMessages().getFirst()).contains("[1] (handbook.pdf, pages 1-2)");
	}

	@Test
	void uncoveredQuestionIsNotFoundWithoutCallingTheChatModel() {
		readyDocument("handbook.md", repeat(VACATION));

		HttpResult result = ask("What is the capital of France?", null);

		assertThat(result.status()).isEqualTo(200);
		assertThat(result.field("answer")).isEqualTo(NOT_FOUND);
		assertThat(result.json().get("citations")).isEmpty();
		assertThat(chat.userMessages()).isEmpty();
	}

	@Test
	void modelGivingUpIsNotFound() {
		readyDocument("handbook.md", repeat(VACATION));
		chat.replyWith("NOT_FOUND");

		HttpResult result = ask(VACATION_QUESTION, null);

		assertThat(result.field("answer")).isEqualTo(NOT_FOUND);
		assertThat(result.json().get("citations")).isEmpty();
	}

	@Test
	void answerWithoutCitationsIsNotFound() {
		readyDocument("handbook.md", repeat(VACATION));
		chat.replyWith("Most companies give about 25 days.");

		assertThat(ask(VACATION_QUESTION, null).field("answer")).isEqualTo(NOT_FOUND);
	}

	@Test
	void questionIsEmbeddedWithTheQueryPrefix() {
		readyDocument("handbook.md", repeat(VACATION));

		ask(VACATION_QUESTION, null);

		assertThat(embeddings.calls().getLast()).containsExactly("search_query: " + VACATION_QUESTION);
	}

	@Test
	void documentFilterNeverCitesAnotherDocument() {
		readyDocument("a.md", repeat(VACATION));
		UUID b = readyDocument("b.md", repeat("New employees get thirty vacation days per year."));

		HttpResult result = ask(VACATION_QUESTION, List.of(b.toString()));

		assertThat(result.json().get("citations")).isNotEmpty()
				.allSatisfy(citation -> assertThat(citation.get("documentId").asString()).isEqualTo(b.toString()));
		assertThat(chat.userMessages().getFirst()).doesNotContain("twenty");
	}

	@Test
	void mixedScopeSearchesReadyDocumentsAndListsTheRest() {
		UUID ready = readyDocument("a.md", repeat(VACATION));
		UUID waiting = uploadText("b.md", "Still waiting to be processed.");

		HttpResult result = ask(VACATION_QUESTION, List.of(ready.toString(), waiting.toString()));

		assertThat(result.status()).isEqualTo(200);
		assertThat(result.json().get("citations").get(0).get("documentId").asString()).isEqualTo(ready.toString());
		assertThat(result.json().get("notReadyDocumentIds")).hasSize(1);
		assertThat(result.json().get("notReadyDocumentIds").get(0).asString()).isEqualTo(waiting.toString());
	}

	@Test
	void unknownDocumentIsNotFound() {
		readyDocument("a.md", repeat(VACATION));

		assertError(ask(VACATION_QUESTION, List.of(UUID.randomUUID().toString())), 404, "Document not found.");
	}

	@Test
	void malformedDocumentIdIsNotFound() {
		assertError(ask(VACATION_QUESTION, List.of("not-a-uuid")), 404, "Document not found.");
	}

	@Test
	void documentStillProcessingIsNotReady() {
		UUID waiting = uploadText("b.md", "Still waiting to be processed.");

		assertError(ask(VACATION_QUESTION, List.of(waiting.toString())), 409, "Document not ready yet.");
	}

	@Test
	void deadDocumentIsNotReady() {
		UUID dead = uploadBytes("empty.txt", new byte[0]);
		processNext();

		assertError(ask(VACATION_QUESTION, List.of(dead.toString())), 409, "Document not ready yet.");
	}

	@Test
	void noReadyDocumentsAtAllIsNotReady() {
		uploadText("b.md", "Still waiting to be processed.");

		assertError(ask(VACATION_QUESTION, null), 409, "Document not ready yet.");
		assertThat(embeddings.calls()).isEmpty();
	}

	@Test
	void blankQuestionIsRejected() {
		assertError(postJson("/ask", "{\"question\":\"   \"}"), 400, "Question is required.");
		assertError(postJson("/ask", "{}"), 400, "Question is required.");
	}

	@Test
	void tooLongQuestionIsRejected() {
		assertError(ask("x".repeat(2001), null), 400, "Question is too long.");
	}

	@Test
	void tooManyDocumentsAreRejected() {
		List<String> ids = IntStream.range(0, 51).mapToObj(i -> UUID.randomUUID().toString()).toList();

		assertError(ask(VACATION_QUESTION, ids), 400, "Too many documents.");
	}

	@Test
	void unreadableBodyIsRejected() {
		assertError(postJson("/ask", "{not json"), 400, "Invalid request body.");
		assertError(postJson("/ask", ""), 400, "Invalid request body.");
	}

	private UUID readyDocument(String filename, String text) {
		return readyDocument(filename, bytes(text));
	}

	private UUID readyDocument(String filename, byte[] content) {
		UUID id = uploadBytes(filename, content);
		processNext();
		assertThat(status(id).name()).isEqualTo("READY");
		return id;
	}

	private HttpResult ask(String question, List<String> documentIds) {
		String ids = documentIds == null ? "" : ",\"documentIds\":["
				+ documentIds.stream().map(id -> "\"" + id + "\"").collect(Collectors.joining(",")) + "]";
		return postJson("/ask", "{\"question\":\"" + question + "\"" + ids + "}");
	}

	private static void assertError(HttpResult result, int status, String message) {
		assertThat(result.status()).isEqualTo(status);
		assertThat(result.body()).isEqualTo("{\"error\":\"" + message + "\"}");
	}

	private static String repeat(String sentence) {
		return IntStream.range(0, 30).mapToObj(i -> sentence).collect(Collectors.joining(" "));
	}
}
